package io.github.nevesz.onehz.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import io.github.nevesz.onehz.core.MasterPause
import io.github.nevesz.onehz.core.MediaAudioSignals
import io.github.nevesz.onehz.core.ThermalGuard
import io.github.nevesz.onehz.core.OneHzPreferences
import io.github.nevesz.onehz.core.RateMode
import io.github.nevesz.onehz.core.RateStats
import io.github.nevesz.onehz.core.ActivationRulesLogic
import io.github.nevesz.onehz.core.AppUsage
import io.github.nevesz.onehz.core.ActivationSchedule
import io.github.nevesz.onehz.core.ActivationRulesStore
import io.github.nevesz.onehz.core.BatteryGuard
import io.github.nevesz.onehz.core.DisplayRates
import io.github.nevesz.onehz.core.VideoContentFloor
import java.util.Calendar
import io.github.nevesz.onehz.core.TierStep
import io.github.nevesz.onehz.core.VideoRetryPolicy
import io.github.nevesz.onehz.core.VideoSignals
import io.github.nevesz.onehz.core.profile.ProfileStore
import io.github.nevesz.onehz.core.profile.VideoSettings
import io.github.nevesz.onehz.diagnostic.Diagnostics
import io.github.nevesz.onehz.shizuku.ShizukuGateway

/**
 * Generic idle staircase: the first step applies on touch, then every hold elapses and the
 * next step is applied until the last one (the resting rate). A profile with a single step
 * behaves as a fixed rate and does not need raw touch monitoring at all.
 */
object OneHzEngine {

    private const val RECHECK_MS = 100L
    private const val MAX_RECHECKS = 20
    private const val WAKE_DEBOUNCE_MS = 1_200L
    private const val RESUME_WINDOW_MS = 5_000L
    private const val VIDEO_PROBE_MS = 1_800L
    private const val VIDEO_UNKNOWN_LIMIT = 2
    private const val VIDEO_NEGATIVE_RETRY_MS = 1_000L
    private const val AUDIO_TRIGGER_COOLDOWN_MS = 1_500L
    private const val AUDIO_STOP_DEBOUNCE_MS = 350L
    private val thread = HandlerThread("OneHzEngine").apply { start() }
    private val handler = Handler(thread.looper)

    @Volatile
    private var started = false
    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var isDown = false
    @Volatile
    private var lowRechecks = 0
    @Volatile
    private var lastUpAt = 0L
    @Volatile
    private var screenOff = false
    @Volatile
    private var ecoActive = false
    @Volatile
    private var lowBatteryActive = false
    @Volatile
    private var foregroundPackage: String? = null
    @Volatile
    private var hasAppAssignments = false
    @Volatile
    private var foregroundMonitoringActive = false
    private var lastForegroundMonitorAttempt = 0L
    @Volatile
    private var playbackMonitoringActive = false
    private var lastPlaybackMonitorAttempt = 0L
    @Volatile
    private var index = 0
    @Volatile
    private var steps: List<TierStep> = emptyList()
    @Volatile
    private var nextIndex = 0
    @Volatile
    private var timersPending = false
    @Volatile
    private var monitoringNeeded = false
    @Volatile
    private var lastWakeAt = 0L

    private var lastResumeAt = 0L

    @Volatile
    private var videoActive = false
    @Volatile
    private var videoPackage: String? = null
    @Volatile
    private var videoSource = VideoSignals.Source.NONE
    @Volatile
    private var videoFailures = 0
    @Volatile
    private var videoSettings = VideoSettings(enabled = false, minHz = 60)
    @Volatile
    private var mediaAudioActive = false
    private var lastAudioTriggerAt = 0L
    private var negativeRetryAttempts = 0
    private var audioManager: AudioManager? = null
    private var powerManager: PowerManager? = null
    private var batteryManager: BatteryManager? = null
    private var thermalStatus = 0
    private var thermalActive = false
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null

    @Volatile
    private var cachedBatteryLevel = -1
    @Volatile
    private var cachedCharging = false
    private var lastScheduledWindowRules: io.github.nevesz.onehz.core.ActivationRules? = null

    private var videoToken = 0

    private val audioStopProbe = Runnable {
        val ctx = appContext ?: return@Runnable
        if (!started || screenOff || !videoActive || mediaAudioActive || !videoEligible()) return@Runnable
        Diagnostics.log("video", "trigger audio-stop")
        requestVideoCheck(ctx, "audio-stop")
    }

    private val audioCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
            // isMusicActive is global: another app playing keeps it true, so a video that
            // resumes without a foreground change produces no false->true transition. React
            // to both playback start and stop events so no periodic recheck timer is needed.
            // The callback delivers active players with their usage preserved even for a
            // normal app, so sonification or alarms on STREAM_MUSIC do not count as media.
            val usages = runCatching {
                configs.map { it.audioAttributes?.usage ?: MediaAudioSignals.USAGE_UNKNOWN }
            }.getOrDefault(emptyList())
            val active = MediaAudioSignals.hasActiveMedia(usages) ||
                (audioManager ?: (appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager))
                    ?.isMusicActive == true
            handler.post { handleAudioActivity(active, "audio-start") }
        }
    }

    /**
     * Shared media-playback transition handler for the local callback and the privileged
     * playback callback. Runs on the engine thread.
     */
    private fun handleAudioActivity(active: Boolean, reason: String) {
        val ctx = appContext ?: return
        mediaAudioActive = active
        if (!started || screenOff || !videoEligible()) return
        if (!active) {
            if (videoActive) {
                handler.removeCallbacks(audioStopProbe)
                handler.postDelayed(audioStopProbe, AUDIO_STOP_DEBOUNCE_MS)
            }
            return
        }
        handler.removeCallbacks(audioStopProbe)
        val now = SystemClock.elapsedRealtime()
        if (now - lastAudioTriggerAt < AUDIO_TRIGGER_COOLDOWN_MS) return
        lastAudioTriggerAt = now
        Diagnostics.log("video", "trigger $reason")
        requestVideoCheck(ctx, reason)
    }

    /**
     * Media playback change reported by the privileged service (client UID and active state
     * are not anonymized there). Only the foreground app's player triggers the video path.
     */
    fun onPlaybackSignal(uid: Int, usage: Int, contentType: Int, active: Boolean) = handler.post {
        if (!MediaAudioSignals.isMediaUsage(usage)) return@post
        val ctx = appContext ?: return@post
        val foregroundUid = foregroundPackage?.let { pkg ->
            runCatching { ctx.packageManager.getPackageUid(pkg, 0) }.getOrNull()
        }
        if (foregroundUid != null && uid != foregroundUid) return@post
        Diagnostics.log("playback", "signal active=$active uid=$uid usage=$usage type=$contentType")
        handleAudioActivity(active, "playback-start")
    }

    private val negativeRetry = Runnable {
        val ctx = appContext ?: return@Runnable
        if (!started || screenOff || !videoEligible() || videoActive) return@Runnable
        if (negativeRetryAttempts >= VideoRetryPolicy.MAX_ATTEMPTS) return@Runnable
        Diagnostics.log("video", "retry negative attempt=${negativeRetryAttempts + 1}")
        requestVideoCheck(ctx, "negative-retry")
    }

    private val stepRunnable: Runnable = Runnable {        if (!started) {
            timersPending = false
            return@Runnable
        }
        if (isDown) {
            if (lowRechecks < MAX_RECHECKS) {
                lowRechecks++
                Diagnostics.log("timer", "next tier deferred (finger on screen) $lowRechecks/$MAX_RECHECKS")
                handler.postDelayed(stepRunnable, RECHECK_MS)
                return@Runnable
            }
            Diagnostics.log("timer", "forced step down after $MAX_RECHECKS rechecks")
        }
        lowRechecks = 0
        if (nextIndex > steps.lastIndex) {
            timersPending = false
            return@Runnable
        }
        index = nextIndex
        Diagnostics.log("timer", "tier ${index + 1}/${steps.size}")
        applyCurrent("timer")
        if (index >= steps.lastIndex) {
            timersPending = false
        } else {
            scheduleNext(null)
        }
    }

    /** Ends a time-boxed master pause; re-applies the current policy or reschedules. */
    private val pauseResume: Runnable = Runnable {
        if (!started) return@Runnable
        val ctx = appContext ?: return@Runnable
        if (OneHzPreferences.isPaused(ctx)) {
            schedulePauseResume(ctx)
        } else {
            applyCurrent("pause-ended")
        }
    }

    private var batteryReceiver: BroadcastReceiver? = null

    /** Single one-shot callback for the next activation window boundary. */
    private val windowBoundary = Runnable {
        lastScheduledWindowRules = null
        if (started) applyCurrent("window")
    }

    /**
     * One check shortly after the finger lifts. It catches the common "tap play" flow even
     * when the app profile is fixed (no staircase timer would fire later) and also detects a
     * pause right after the interaction.
     */
    private val videoProbe: Runnable = Runnable {
        if (!started || screenOff) return@Runnable
        val ctx = appContext ?: return@Runnable
        if (!videoEligible()) return@Runnable
        requestVideoCheck(ctx, "probe")
    }

    /**
     * Fallback for platforms where the task-stack listener is unavailable. The app switch
     * happens after the touch-down sample, so the probe runs after the finger lifts.
     */
    private val foregroundProbe: Runnable = Runnable {
        if (!ForegroundRefreshPolicy.shouldProbe(
                started,
                screenOff,
                hasAppAssignments,
                videoEligible(),
                foregroundMonitoringActive
            )
        ) {
            return@Runnable
        }
        val pkg = ShizukuGateway.foregroundPackageFresh() ?: return@Runnable
        updateForeground(pkg, "probe")
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (started) return
        started = true
        lastResumeAt = 0L
        videoToken++
        negativeRetryAttempts = 0
        lastScheduledWindowRules = null
        hasAppAssignments = ProfileStore.configuredPackages(ctx).isNotEmpty()
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        powerManager = pm
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        batteryManager = bm
        ecoActive = pm?.isPowerSaveMode == true
        screenOff = pm?.isInteractive == false
        cachedCharging = bm?.isCharging == true
        cachedBatteryLevel = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 } ?: -1
        syncBatteryReceiver(ctx, ActivationRulesStore.get(ctx).lowBatteryEnabled)
        RateObserver.start(ctx, handler) { hz ->
            Diagnostics.observedHz.value = hz
            Diagnostics.log("display", "physical mode observed at $hz Hz")
        }
        refreshForegroundPackage()
        audioManager = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        audioManager?.let { manager ->
            runCatching { manager.registerAudioPlaybackCallback(audioCallback, handler) }
            mediaAudioActive = manager.isMusicActive
        }
        handler.post { applyCurrent("start") }
    }

    fun stop() {
        started = false
        handler.removeCallbacksAndMessages(null)
        isDown = false
        lowRechecks = 0
        timersPending = false
        nextIndex = 0
        index = 0
        steps = emptyList()
        lowBatteryActive = false
        monitoringNeeded = false
        lastWakeAt = 0L
        lastResumeAt = 0L
        hasAppAssignments = false
        foregroundMonitoringActive = false
        lastForegroundMonitorAttempt = 0L
        playbackMonitoringActive = false
        lastPlaybackMonitorAttempt = 0L
        videoActive = false
        videoPackage = null
        videoSource = VideoSignals.Source.NONE
        videoFailures = 0
        videoToken++
        lastScheduledWindowRules = null
        cachedBatteryLevel = -1
        cachedCharging = false
        powerManager = null
        batteryManager = null
        appContext?.let { syncBatteryReceiver(it, needed = false) }
        appContext?.let { AppUsage.flush(it) }
        appContext?.let { RateObserver.stop(it) }
        negativeRetryAttempts = 0
        mediaAudioActive = false
        lastAudioTriggerAt = 0L
        audioManager?.let { manager ->
            runCatching { manager.unregisterAudioPlaybackCallback(audioCallback) }
        }
        audioManager = null
        thermalListener?.let { listener ->
            runCatching { powerManager?.removeThermalStatusListener(listener) }
        }
        thermalListener = null
        thermalActive = false
        thermalStatus = 0
        Diagnostics.thermalStatus.value = 0
        SessionArbiter.release(appContext)
        ShizukuGateway.stopForegroundMonitoring()
        ShizukuGateway.stopPlaybackMonitoring()
        ShizukuGateway.stopTouchMonitoring()
        Diagnostics.foregroundPackage.value = null
        Diagnostics.foregroundSource.value = "off"
        Diagnostics.videoSource.value = VideoSignals.Source.NONE
        Diagnostics.videoDetail.value = "—"
        Diagnostics.idleReason.value = null
        Diagnostics.activeTierKey.value = "OFF"
        Diagnostics.activeLayer.value = null
        Diagnostics.activeProfileId.value = null
        Diagnostics.activeAppPackage.value = null
        Diagnostics.activeStep.value = 0
        Diagnostics.activeStepCount.value = 0
        Diagnostics.appliedHz.value = 0
        Diagnostics.observedHz.value = 0
    }

    /**
     * Aggregated touch state across every monitored touchscreen. The gateway already
     * de-duplicates per-device DOWN/UP edges, so this only fires when the whole set goes from
     * "no finger" to "touching" and back.
     */
    fun onTouchState(touching: Boolean) = handler.post {
        if (!started) return@post
        if (touching) handleTouchDown() else handleTouchUp()
    }

    private fun handleTouchDown() {
        if (screenOff) {
            // The broadcast can arrive after the first touch; trust the live state.
            val interactive =
                (appContext?.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive != false
            if (!interactive) return
            screenOff = false
            Diagnostics.log("touch", "screen flag corrected on DOWN")
        }
        // The touch-up probe below is the moment the app may have changed; a probe on DOWN
        // would duplicate it and add a full privileged check to the touch path.
        isDown = true
        lowRechecks = 0
        handler.removeCallbacks(stepRunnable)
        handler.removeCallbacks(foregroundProbe)
        timersPending = false
        index = 0
        Diagnostics.log("touch", "touch -> tier 1")
        applyCurrent("touch-down", resetTo = 0)
    }

    private fun handleTouchUp() {
        if (!started || screenOff) return
        if (!isDown) {
            Diagnostics.log("touch", "UP without DOWN (ignored)")
            return
        }
        lastUpAt = SystemClock.elapsedRealtime()
        isDown = false
        lowRechecks = 0
        handler.removeCallbacks(stepRunnable)
        timersPending = false
        index = 0
        scheduleNext(null)
        steps.getOrNull(0)?.holdMs?.let { Diagnostics.log("timer", "next tier in $it ms") }
        val ctx = appContext
        if (ctx != null && videoEligible()) {
            handler.removeCallbacks(videoProbe)
            handler.postDelayed(videoProbe, VIDEO_PROBE_MS)
        }
        if (ForegroundRefreshPolicy.shouldProbe(
                started,
                screenOff,
                hasAppAssignments,
                videoEligible(),
                foregroundMonitoringActive
            )
        ) {
            handler.removeCallbacks(foregroundProbe)
            handler.postDelayed(foregroundProbe, ForegroundRefreshPolicy.PROBE_DELAY_MS)
        }
    }

    /** Refreshes the foreground package without polling; called on resume. */
    fun refreshForegroundPackage() = handler.post { refreshForegroundNow() }

    private fun refreshForegroundNow() {
        val ctx = appContext ?: return
        if (started && !screenOff && videoEligible()) {
            requestVideoCheck(ctx, "resume")
        }
        if (!hasAppAssignments) return
        val pkg = ShizukuGateway.foregroundPackageFresh() ?: return
        updateForeground(pkg, "resume")
    }

    /** Re-anchors the pending staircase when the profile changes while idle. */
    fun onTimingsChanged() = handler.post {
        if (!started || screenOff || isDown) return@post
        if (!timersPending || lastUpAt == 0L) return@post
        val elapsed = (SystemClock.elapsedRealtime() - lastUpAt).coerceAtLeast(0L)
        val decision = PolicyResolver.resolve(appContext ?: return@post, screenOff, ecoActive, foregroundPackage, index)
        val profile = (decision as? PolicyDecision.Apply)?.policy?.profile ?: run {
            applyCurrent("timings")
            return@post
        }
        steps = profile.steps
        var accumulated = 0L
        var target = 0
        while (target < steps.lastIndex) {
            val hold = steps[target].holdMs ?: break
            if (elapsed < accumulated + hold) break
            accumulated += hold
            target++
        }
        index = target
        applyCurrent("timings")
        if (index >= steps.lastIndex) {
            timersPending = false
            return@post
        }
        val remaining = (accumulated + (steps[index].holdMs ?: 0L) - elapsed).coerceAtLeast(0L)
        scheduleNext(remaining)
        Diagnostics.log("timer", "rescheduled: tier ${index + 1} for another $remaining ms")
    }

    /**
     * SCREEN_OFF means "screen off / AOD"; SCREEN_ON and USER_PRESENT resume normal control.
     * Refresh-rate changes never reach this method.
     */
    fun setScreenOff(value: Boolean) = handler.post {
        if (value) appContext?.let { AppUsage.flush(it) }
        applyScreenState(value, fromBroadcast = true)
    }

    private fun applyScreenState(value: Boolean, fromBroadcast: Boolean) {
        val changed = value != screenOff
        screenOff = value
        if (!started) return
        if (changed) SessionArbiter.bumpEpoch()

        if (value) {
            if (changed) {
                Diagnostics.log("display", "SCREEN_OFF → AOD")
                clearVideoState("screen-off")
                handler.removeCallbacks(stepRunnable)
                handler.removeCallbacks(foregroundProbe)
                handler.removeCallbacks(negativeRetry)
                timersPending = false
                isDown = false
                lowRechecks = 0
                index = 0
                ShizukuGateway.stopTouchMonitoring()
            } else if (fromBroadcast) {
                Diagnostics.log("display", "repeated SCREEN_OFF; reapplying AOD")
            }
            applyCurrent("screen-off")
        } else {
            if (changed) {
                Diagnostics.log("display", "screen on")
                handler.removeCallbacks(stepRunnable)
                timersPending = false
                isDown = false
                lowRechecks = 0
                index = 0
            }
            wake(if (fromBroadcast) "screen-on" else "state")
        }
    }

    /**
     * Wake/unlock pulse: start the staircase at the first step so the lock screen and the
     * unlock animation are not rendered at the resting rate. Debounced because SCREEN_ON and
     * USER_PRESENT usually arrive together.
     */
    private fun wake(source: String) {
        if (screenOff || isDown) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastWakeAt < WAKE_DEBOUNCE_MS) return
        lastWakeAt = now
        lastUpAt = now
        lowRechecks = 0
        handler.removeCallbacks(stepRunnable)
        timersPending = false
        index = 0
        Diagnostics.log("wake", "$source -> tier 1")
        applyCurrent("wake:$source", resetTo = 0)
        if (ShizukuGateway.service != null && steps.size > 1) scheduleNext(null)
    }

    fun setForegroundPackage(packageName: String?) = handler.post {
        if (packageName.isNullOrBlank()) return@post
        updateForeground(packageName, "listener")
    }

    fun setPowerSaveMode(active: Boolean) = handler.post {
        val changed = active != ecoActive
        ecoActive = active
        if (started && !screenOff) {
            if (changed) SessionArbiter.bumpEpoch()
            handler.removeCallbacks(stepRunnable)
            timersPending = false
            index = 0
            applyCurrent("eco")
        }
    }

    fun setCharging(charging: Boolean) = handler.post {
        if (charging == cachedCharging) return@post
        cachedCharging = charging
        val ctx = appContext ?: return@post
        if (started && ActivationRulesStore.get(ctx).chargingEnabled) {
            applyCurrent("charging")
        }
    }

    private fun syncBatteryReceiver(ctx: Context, needed: Boolean) {
        if (needed && batteryReceiver == null) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (!started) return
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    val percent = if (level >= 0) (level * 100) / scale else -1
                    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    val charging = plugged != 0 ||
                        status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
                    // Drop temperature/voltage/current ticks that do not change level or charging.
                    if (percent == cachedBatteryLevel && charging == cachedCharging) return
                    cachedBatteryLevel = percent
                    cachedCharging = charging
                    handler.post {
                        if (!started) return@post
                        val rules = ActivationRulesStore.get(ctx)
                        if (rules.lowBatteryEnabled || rules.chargingEnabled) {
                            applyCurrent("battery")
                        }
                    }
                }
            }
            val sticky = runCatching {
                ctx.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()
            batteryReceiver = receiver
            sticky?.let { intent ->
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                if (level >= 0) cachedBatteryLevel = (level * 100) / scale
                val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                cachedCharging = plugged != 0 ||
                    status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            }
        } else if (!needed && batteryReceiver != null) {
            val existing = batteryReceiver
            batteryReceiver = null
            existing?.let { runCatching { ctx.unregisterReceiver(it) } }
        }
    }

    fun reapply() = handler.post {
        appContext?.let { hasAppAssignments = ProfileStore.configuredPackages(it).isNotEmpty() }
        lastForegroundMonitorAttempt = 0L
        if (started) applyCurrent("manual")
    }

    /** Stops control for [durationMs] and releases the system values; resumes on its own. */
    fun pauseFor(durationMs: Long) = handler.post {
        val ctx = appContext ?: return@post
        OneHzPreferences.setMasterPausedUntil(ctx, System.currentTimeMillis() + durationMs)
        applyCurrent("pause")
    }

    /** Ends a pause immediately. */
    fun resumeNow() = handler.post {
        val ctx = appContext ?: return@post
        OneHzPreferences.setMasterPausedUntil(ctx, 0L)
        applyCurrent("resume-now")
    }

    private fun schedulePauseResume(context: Context) {
        handler.removeCallbacks(pauseResume)
        val remaining = MasterPause.remainingMs(
            OneHzPreferences.masterPausedUntil(context),
            System.currentTimeMillis()
        )
        handler.postDelayed(pauseResume, remaining.coerceAtLeast(1_000L))
    }

    /** Video rules or the forced app list changed: probe again instead of waiting for a touch. */
    fun onVideoConfigChanged() = handler.post {
        val ctx = appContext ?: return@post
        if (!started) return@post
        negativeRetryAttempts = 0
        handler.removeCallbacks(negativeRetry)
        if (!screenOff && videoEligible()) requestVideoCheck(ctx, "video-config")
        applyCurrent("video-config")
    }

    /** The privileged service was recreated: force a monitor check and a fresh apply. */
    fun onServiceAvailable() = handler.post {
        monitoringNeeded = false
        foregroundMonitoringActive = false
        lastForegroundMonitorAttempt = 0L
        videoFailures = 0
        if (started) applyCurrent("service-ready")
    }

    /** Re-reads screen/power-save state after a broadcast may have been missed. */
    fun refreshSystemState() = handler.post { refreshSystemStateNow() }

    private fun refreshSystemStateNow() {
        val ctx = appContext ?: return
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val newOff = pm?.isInteractive == false
        ecoActive = pm?.isPowerSaveMode == true
        if (!started) return
        if (newOff != screenOff) {
            applyScreenState(newOff, fromBroadcast = false)
        } else if (timersPending) {
            SessionArbiter.audit()
        } else {
            wake("resume")
        }
    }

    /**
     * Activity resume: reconcile the system state and refresh the foreground/video once per
     * window. Screen transitions keep using the dedicated calls above, which are immediate.
     */
    fun onActivityResume() = handler.post {
        val now = SystemClock.elapsedRealtime()
        if (now - lastResumeAt < RESUME_WINDOW_MS) return@post
        lastResumeAt = now
        refreshSystemStateNow()
        refreshForegroundNow()
    }

    /** Forces the first step for two seconds. */
    fun testMax() = handler.post {
        if (!started) return@post
        applyCurrent("test-first", resetTo = 0)
        handler.postDelayed({ reapply() }, 2_000L)
    }

    /** Forces the resting step (last one) for three seconds. */
    fun testLow() = handler.post {
        if (!started) return@post
        applyCurrent("test-last", resetTo = steps.lastIndex.coerceAtLeast(0))
        handler.postDelayed({ reapply() }, 3_000L)
    }

    /** Walks the whole staircase, independent of touch detection. */
    fun testCycle() = handler.post {
        if (!started) return@post
        val count = steps.size.coerceAtLeast(1)
        timersPending = false
        applyCurrent("test-cycle-first", resetTo = 0)
        if (count > 1) {
            handler.postDelayed({
                if (!started) return@postDelayed
                applyCurrent("test-cycle-middle", resetTo = 1)
            }, 1_000L)
        }
        if (count > 2) {
            handler.postDelayed({
                if (!started) return@postDelayed
                applyCurrent("test-cycle-last", resetTo = count - 1)
            }, 6_000L)
        }
    }

    private fun scheduleNext(delayOverride: Long?) {
        val hold = steps.getOrNull(index)?.holdMs
        if (hold == null) {
            timersPending = false
            return
        }
        nextIndex = index + 1
        timersPending = true
        handler.removeCallbacks(stepRunnable)
        handler.postDelayed(stepRunnable, delayOverride ?: hold)
    }

    private fun applyCurrent(reason: String, resetTo: Int? = null) {
        val ctx = appContext ?: return
        if (!OneHzPreferences.isEnabled(ctx)) {
            goIdle(null)
            return
        }
        handler.removeCallbacks(pauseResume)
        Diagnostics.log("engine", "apply reason=$reason")
        val refreshSystem = reason == "start" || reason == "manual" || reason == "service-ready"
        if (refreshSystem) {
            val pm = powerManager ?: (ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            powerManager = pm
            ecoActive = pm?.isPowerSaveMode == true
        }
        val rules = ActivationRulesStore.get(ctx)
        syncBatteryReceiver(ctx, started && rules.lowBatteryEnabled)
        syncThermalListener(ctx, started && rules.thermalEnabled)
        thermalActive = if (rules.thermalEnabled) {
            ThermalGuard.update(thermalStatus, rules.thermalMinStatus, thermalActive)
        } else {
            false
        }
        if (started) {
            if (!rules.windowEnabled || rules.windowProfileId == null) {
                if (lastScheduledWindowRules != null) {
                    handler.removeCallbacks(windowBoundary)
                    lastScheduledWindowRules = null
                }
            } else if (lastScheduledWindowRules != rules || reason == "window" || refreshSystem) {
                handler.removeCallbacks(windowBoundary)
                ActivationSchedule.nextBoundaryMs(rules, System.currentTimeMillis())?.let { delay ->
                    handler.postDelayed(windowBoundary, delay)
                }
                lastScheduledWindowRules = rules
            }
        }

        val batteryLevel = if (rules.lowBatteryEnabled) {
            if (cachedBatteryLevel in 0..100 && !refreshSystem) {
                cachedBatteryLevel
            } else {
                val bm = batteryManager ?: (ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager)
                batteryManager = bm
                (bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1).also {
                    if (it in 0..100) cachedBatteryLevel = it
                }
            }
        } else {
            -1
        }
        val charging = if (rules.chargingEnabled) {
            if (!refreshSystem) {
                cachedCharging
            } else {
                val bm = batteryManager ?: (ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager)
                batteryManager = bm
                (bm?.isCharging == true).also { cachedCharging = it }
            }
        } else {
            false
        }
        lowBatteryActive = if (rules.lowBatteryEnabled && batteryLevel in 0..100) {
            BatteryGuard.update(
                batteryLevel,
                rules.lowBatteryPercent,
                lowBatteryActive
            )
        } else {
            false
        }
        val minuteOfDay = if (rules.windowEnabled && rules.windowProfileId != null) {
            Calendar.getInstance().let {
                it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE)
            }
        } else {
            0
        }
        val activation = ActivationRulesLogic.evaluate(
            rules = rules,
            batteryLevel = batteryLevel,
            charging = charging,
            minuteOfDay = minuteOfDay,
            lowBatteryActive = lowBatteryActive,
            thermalActive = thermalActive
        )

        when (val decision = PolicyResolver.resolve(
            ctx,
            screenOff,
            ecoActive,
            foregroundPackage,
            index,
            activation?.profileId,
            activation?.layer
        )) {
            is PolicyDecision.Idle -> {
                goIdle(decision.reason)
                if (decision.reason == IdleReason.PAUSED) schedulePauseResume(ctx)
            }
            is PolicyDecision.Apply -> {
                val policy = decision.policy
                videoSettings = policy.video
                if (videoActive && (!videoSettings.enabled || screenOff)) {
                    clearVideoState("profile-video-off")
                }
                val previousIndex = index
                steps = policy.profile.steps
                // A new situation while idle starts at the resting step. During a touch
                // sequence the current position is kept; a touch always starts at the first step.
                val target = when {
                    screenOff -> 0
                    resetTo != null -> resetTo
                    isDown || timersPending -> index
                    else -> Int.MAX_VALUE
                }
                index = policy.profile.clampedIndex(target)

                // Video is a floor on top of the selected/app profile. Check it when actually
                // entering the resting step (never on unrelated battery/window/video-verdict ticks).
                val atRest = index >= policy.profile.lastIndex
                val enteredRest = atRest && (
                    reason == "timer" ||
                        reason == "start" ||
                        reason.startsWith("foreground:") ||
                        (previousIndex < policy.profile.lastIndex && !reason.startsWith("video:"))
                    )
                if (!screenOff && !videoActive && enteredRest && videoSettings.enabled) {
                    requestVideoCheck(ctx, "rest")
                }

                val baseHz = policy.profile.hzAt(index) ?: run {
                    goIdle(IdleReason.PROFILE_EMPTY)
                    return
                }
                val videoApplied = videoActive && !screenOff && videoSettings.enabled
                val matchContent = videoApplied && videoSettings.matchContent
                val effectiveFloor = if (matchContent) {
                    VideoContentFloor.choose(videoSettings.minHz, DisplayRates.main(ctx))
                } else {
                    videoSettings.minHz
                }
                val hz = if (videoApplied) {
                    VideoSignals.floorHz(baseHz, effectiveFloor)
                } else {
                    baseHz
                }
                val peakHz = if (matchContent) policy.profile.steps.first().hz else null
                if (screenOff) timersPending = false

                Diagnostics.idleReason.value = null
                Diagnostics.activeLayer.value = policy.layer
                Diagnostics.activeProfileId.value = policy.profileId
                Diagnostics.activeAppPackage.value = policy.appPackage
                Diagnostics.activeStep.value = index + 1
                Diagnostics.activeStepCount.value = policy.profile.steps.size
                Diagnostics.activeTierKey.value = when {
                    screenOff -> "AOD"
                    index == 0 -> "MAX"
                    index == policy.profile.steps.lastIndex -> "LOW"
                    else -> "MID"
                }
                val layer = when {
                    !videoApplied -> policy.layer
                    matchContent -> "${policy.layer}·video-match"
                    else -> "${policy.layer}·video"
                }
                Diagnostics.activeTier.value = if (screenOff) {
                    "AOD (${hz} Hz)"
                } else {
                    "tier ${index + 1}/${policy.profile.steps.size} · $layer · ${hz} Hz"
                }
                syncTouchMonitoring(
                    ForegroundRefreshPolicy.shouldMonitorTouch(
                        screenOff = screenOff,
                        hasAssignments = hasAppAssignments,
                        stepCount = policy.profile.steps.size,
                        videoEnabled = videoSettings.enabled
                    )
                )
                syncForegroundMonitoring(
                    ForegroundRefreshPolicy.shouldMonitorForeground(
                        started = started,
                        screenOff = screenOff,
                        hasAssignments = hasAppAssignments,
                        videoEnabled = videoSettings.enabled
                    )
                )
                syncPlaybackMonitoring(started && !screenOff && videoSettings.enabled)
                SessionArbiter.apply(
                    ctx,
                    TierRequest(hz, index, policy.profile.steps.size, layer, peakHz),
                    screenOff,
                    ecoActive
                )
                RateStats.note(
                    ctx,
                    hz,
                    policy.profileId,
                    if (screenOff) RateMode.AOD else RateMode.ON
                )
            }
        }
    }

    private fun goIdle(reason: IdleReason?) {
        appContext?.let {
            RateStats.note(it, 0, null, RateMode.OFF)
            RateStats.saveNow(it)
        }
        steps = emptyList()
        index = 0
        nextIndex = 0
        timersPending = false
        videoSettings = VideoSettings(enabled = false, minHz = 60)
        handler.removeCallbacks(stepRunnable)
        handler.removeCallbacks(foregroundProbe)
        appContext?.let { syncThermalListener(it, false) }
        clearVideoState("idle")
        SessionArbiter.release(appContext)
        Diagnostics.idleReason.value = reason
        Diagnostics.activeLayer.value = null
        Diagnostics.activeProfileId.value = null
        Diagnostics.activeAppPackage.value = null
        Diagnostics.activeStep.value = 0
        Diagnostics.activeStepCount.value = 0
        Diagnostics.appliedHz.value = 0
        Diagnostics.observedHz.value = 0
        Diagnostics.activeTierKey.value = "OFF"
        Diagnostics.activeTier.value = when (reason) {
            IdleReason.PAUSED -> "paused"
            IdleReason.AOD_DISABLED -> "no control: AOD disabled"
            IdleReason.PROFILE_DISABLED -> "no control: no active profile"
            IdleReason.PROFILE_EMPTY -> "no control: no tiers configured"
            IdleReason.APP_IGNORED -> "no control: app ignored"
            null -> "OneHZ disabled"
        }
        if (reason == IdleReason.APP_IGNORED && hasAppAssignments) {
            // Keep watching so leaving the ignored app can restore control.
            syncTouchMonitoring(!screenOff)
            syncForegroundMonitoring(
                ForegroundRefreshPolicy.shouldMonitorForeground(
                    started = started,
                    screenOff = screenOff,
                    hasAssignments = hasAppAssignments,
                    videoEnabled = videoSettings.enabled
                )
            )
            syncPlaybackMonitoring(false)
        } else {
            syncTouchMonitoring(false)
            syncForegroundMonitoring(needed = false)
            syncPlaybackMonitoring(false)
        }
    }

    private fun syncTouchMonitoring(needed: Boolean) {
        if (needed == monitoringNeeded) return
        monitoringNeeded = needed
        if (needed) {
            ShizukuGateway.ensureInputMonitoring()
        } else {
            ShizukuGateway.stopTouchMonitoring()
        }
        Diagnostics.log("touch", if (needed) "monitor required" else "monitor released")
    }

    /**
     * Prefers the event-driven task-stack listener. The touch probe remains the fallback
     * when the platform rejects the hidden listener, so on-device behavior never regresses.
     */
    private fun syncForegroundMonitoring(needed: Boolean) {
        if (needed && !foregroundMonitoringActive) {
            val now = SystemClock.elapsedRealtime()
            if (lastForegroundMonitorAttempt != 0L &&
                now - lastForegroundMonitorAttempt < ForegroundRefreshPolicy.MONITOR_RETRY_MS
            ) {
                return
            }
            lastForegroundMonitorAttempt = now
            foregroundMonitoringActive = ShizukuGateway.startForegroundMonitoring()
        } else if (!needed && foregroundMonitoringActive) {
            foregroundMonitoringActive = false
            ShizukuGateway.stopForegroundMonitoring()
        }
        Diagnostics.foregroundSource.value = when {
            foregroundMonitoringActive -> "listener"
            hasAppAssignments -> "probe"
            else -> "off"
        }
    }

    /**
     * Privileged playback listener used by the video path. The local AudioPlaybackCallback
     * remains the fallback; a rejected listener is retried no sooner than the monitor retry.
     */
    private fun syncPlaybackMonitoring(needed: Boolean) {
        if (needed && !playbackMonitoringActive) {
            val now = SystemClock.elapsedRealtime()
            if (lastPlaybackMonitorAttempt != 0L &&
                now - lastPlaybackMonitorAttempt < ForegroundRefreshPolicy.MONITOR_RETRY_MS
            ) {
                return
            }
            lastPlaybackMonitorAttempt = now
            playbackMonitoringActive = ShizukuGateway.startPlaybackMonitoring()
        } else if (!needed && playbackMonitoringActive) {
            playbackMonitoringActive = false
            ShizukuGateway.stopPlaybackMonitoring()
        }
    }

    /**
     * Registers the platform thermal status listener only while the thermal rule is enabled.
     * The callback is event-driven; there is no polling and no wake lock.
     */
    private fun syncThermalListener(ctx: Context, needed: Boolean) {
        val pm = powerManager
            ?: (ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager).also {
                powerManager = it
            }
        if (needed && thermalListener == null && pm != null) {
            thermalStatus = pm.currentThermalStatus
            Diagnostics.thermalStatus.value = thermalStatus
            val listener = PowerManager.OnThermalStatusChangedListener { status ->
                handler.post { handleThermalStatus(status) }
            }
            val registered = runCatching {
                pm.addThermalStatusListener(listener)
            }.isSuccess
            if (registered) {
                thermalListener = listener
                Diagnostics.log("thermal", "listener active (status=$thermalStatus)")
            } else {
                thermalActive = false
                Diagnostics.log("thermal", "listener unavailable")
            }
        } else if (!needed && thermalListener != null) {
            val listener = thermalListener
            thermalListener = null
            listener?.let { runCatching { pm?.removeThermalStatusListener(it) } }
            thermalActive = false
        }
    }

    private fun handleThermalStatus(status: Int) {
        val ctx = appContext ?: return
        if (!started) return
        val rules = ActivationRulesStore.get(ctx)
        if (!rules.thermalEnabled) return
        val wasActive = thermalActive
        thermalStatus = status
        Diagnostics.thermalStatus.value = status
        thermalActive = ThermalGuard.update(status, rules.thermalMinStatus, wasActive)
        Diagnostics.log("thermal", "status=$status active=$thermalActive threshold=${rules.thermalMinStatus}")
        if (thermalActive != wasActive) {
            applyCurrent("thermal")
        }
    }

    private fun updateForeground(packageName: String, source: String) {
        val changed = packageName != foregroundPackage
        foregroundPackage = packageName
        Diagnostics.foregroundPackage.value = packageName
        if (started && !screenOff) appContext?.let { AppUsage.noteForeground(it, packageName) }
        if (!changed) return
        negativeRetryAttempts = 0
        handler.removeCallbacks(negativeRetry)
        if (videoActive && packageName != videoPackage) {
            clearVideoState("foreground:$source")
        }
        SessionArbiter.bumpEpoch()
        Diagnostics.log("engine", "foreground $source -> $packageName")
        if (!started || screenOff) return
        if (timersPending) onTimingsChanged() else applyCurrent("foreground:$source")
    }

    // --------------------------------------------------------------------- video

    private fun videoEligible(): Boolean = videoSettings.enabled

    private fun clearVideoState(reason: String) {
        val was = videoActive
        videoToken++
        videoActive = false
        videoPackage = null
        videoSource = VideoSignals.Source.NONE
        videoFailures = 0
        negativeRetryAttempts = 0
        Diagnostics.videoSource.value = VideoSignals.Source.NONE
        Diagnostics.videoDetail.value = reason
        handler.removeCallbacks(audioStopProbe)
        handler.removeCallbacks(videoProbe)
        handler.removeCallbacks(negativeRetry)
        if (was) Diagnostics.log("video", "stopped ($reason)")
    }

    /**
     * Hands the privileged check to [VideoDetector]. The verdict is posted back to the engine
     * thread; the token and the expected foreground discard results that are no longer
     * current.
     */
    private fun requestVideoCheck(ctx: Context, reason: String) {
        if (!started || screenOff) return
        if (!videoEligible()) {
            if (videoActive) clearVideoState("feature-off")
            return
        }
        val token = ++videoToken
        val config = videoSettings.rules.toVideoConfig(
            OneHzPreferences.forcedVideoPackages(ctx)
        )
        val expected = foregroundPackage
        val expectedLabel = expected ?: "-"
        Diagnostics.log("video", "request reason=$reason token=$token expected=$expectedLabel")
        VideoDetector.request(
            VideoDetector.Request(config, reason, token, expected) { verdict, request ->
                handler.post { applyVideoVerdict(verdict, request) }
            }
        )
    }

    private fun applyVideoVerdict(verdict: VideoSignals.Verdict, request: VideoDetector.Request) {
        if (!started || screenOff) {
            val reason = if (screenOff) "screen-off" else "stopped"
            Diagnostics.log("video", "discard reason=$reason token=${request.token}")
            return
        }
        if (request.token != videoToken) {
            Diagnostics.log("video", "discard reason=token token=${request.token}")
            return
        }
        if (request.expectedPackage != null && foregroundPackage != request.expectedPackage) {
            // The user changed apps while the probe was running; a newer request covers it.
            Diagnostics.log("video", "discard reason=foreground token=${request.token}")
            return
        }

        if (verdict.source == VideoSignals.Source.UNKNOWN) {
            videoFailures++
            Diagnostics.log(
                "video",
                "check unavailable (${request.reason}) $videoFailures/$VIDEO_UNKNOWN_LIMIT"
            )
            if (videoActive && videoFailures >= VIDEO_UNKNOWN_LIMIT) {
                clearVideoState("unknown")
                SessionArbiter.bumpEpoch()
                applyCurrent("video:unknown")
            }
            return
        }
        videoFailures = 0

        val pkg = verdict.packageName
        if (!pkg.isNullOrBlank() && pkg != foregroundPackage) {
            foregroundPackage = pkg
            Diagnostics.foregroundPackage.value = pkg
        }
        val active = verdict.source == VideoSignals.Source.PLAYING ||
            verdict.source == VideoSignals.Source.PIP
        if (active) {
            negativeRetryAttempts = 0
            handler.removeCallbacks(negativeRetry)
        } else if (VideoRetryPolicy.shouldSchedule(mediaAudioActive, negativeRetryAttempts)) {
            negativeRetryAttempts++
            handler.postDelayed(negativeRetry, VIDEO_NEGATIVE_RETRY_MS)
        }
        val wasActive = videoActive
        val changed = active != wasActive ||
            (active && (pkg != videoPackage || verdict.source != videoSource))

        videoActive = active
        videoPackage = if (active) pkg else null
        videoSource = if (active) verdict.source else VideoSignals.Source.NONE
        Diagnostics.videoSource.value = videoSource
        Diagnostics.videoDetail.value = buildString {
            if (!pkg.isNullOrBlank()) append(pkg)
            verdict.detail?.let {
                if (isNotEmpty()) append(" · ")
                append(it)
            }
        }.ifBlank { "-" }
        if (active) {
            if (changed) {
                Diagnostics.log(
                    "video",
                    "active (${verdict.source.name.lowercase()}) in $pkg (${request.reason})"
                )
            }
        } else if (wasActive) {
            Diagnostics.log("video", "inactive (${request.reason}) in ${pkg ?: "?"}")
        }
        if (changed) {
            SessionArbiter.bumpEpoch()
            applyCurrent("video:${request.reason}")
        }
    }
}
