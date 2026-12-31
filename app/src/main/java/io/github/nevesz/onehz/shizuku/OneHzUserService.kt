package io.github.nevesz.onehz.shizuku

import android.media.AudioPlaybackConfiguration
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import io.github.nevesz.onehz.core.DozeState
import io.github.nevesz.onehz.core.PipSignals
import io.github.nevesz.onehz.core.PlaybackKey
import io.github.nevesz.onehz.core.PlaybackSignals
import io.github.nevesz.onehz.core.VideoConfig
import io.github.nevesz.onehz.core.VideoSignals
import java.io.BufferedReader
import java.io.FileDescriptor
import java.io.InputStreamReader
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.exitProcess

/**
 * Runs inside the Shizuku UserService (UID 2000 shell or UID 0 root).
 *
 * Touch monitoring is intentionally per-device: this firmware's `getevent` accepts a single
 * `[device]` argument, so every accepted touchscreen gets its own process/thread. Down/up are
 * derived from `ABS_MT_TRACKING_ID` (MT-B), with `BTN_TOUCH` only as a fallback for drivers
 * that do not expose tracking ids. MOVE events are not forwarded: the engine only needs the
 * edges, and every callback costs a Binder wakeup.
 */
class OneHzUserService : IOneHzService.Stub() {

    private val commandCount = AtomicInteger(0)

    /** One shared thread for command deadlines and monitor restarts. */
    private val watchdog = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "OneHzWatchdog").apply { isDaemon = true }
    }

    @Volatile
    private var clientBinder: IBinder? = null

    private val writtenSettings = ConcurrentHashMap<SettingsKey, String>()
    private val cleaned = AtomicBoolean(false)
    private val settingsClient = DirectSettingsClient()

    private val monitors = ConcurrentHashMap<String, Monitor>()
    private val restarts = ConcurrentHashMap<String, Int>()

    @Volatile
    private var requestedPaths: Set<String> = emptySet()

    @Volatile
    private var touchCallback: ITouchCallback? = null

    @Volatile
    private var stoppingAll = false

    private val clientDeath = IBinder.DeathRecipient {
        // The app process is gone: release everything and end this process. Keeping it alive
        // leaves orphaned UserServices behind on every app update/restart.
        shutdownAndExit()
    }

    init {
        // Guard against orphaned instances if the app process dies or upgrades before calling
        // registerClient().
        watchdog.schedule(
            {
                if (clientBinder == null) {
                    Log.w(TAG, "no client registered within startup window; exiting")
                    shutdownAndExit()
                }
            },
            ORPHAN_STARTUP_TIMEOUT_MS,
            TimeUnit.MILLISECONDS
        )
    }

    override fun listInputDevices(): String =
        exec("/system/bin/getevent", "-lp", maxBytes = 65_536).output

    /**
     * Only the lines that map an input device to a display are returned. `dumpsys input` is
     * large; filtering in the shell keeps the Binder payload small.
     */
    override fun dumpInputState(): String = exec(
        "/system/bin/sh",
        "-c",
        "dumpsys input | grep -E '^  Device [0-9]+:|Viewport INTERNAL'",
        maxBytes = 32_768,
        timeoutMs = 5_000
    ).output

    private val foregroundThread = HandlerThread("OneHzForeground").apply { start() }
    private val foregroundHandler = Handler(foregroundThread.looper)

    @Volatile
    private var cachedActivityDump: String? = null

    @Volatile
    private var cachedActivityAt = 0L

    @Volatile
    private var lastActivityDumpOk = true

    /**
     * One activity dump serves both the foreground package and the pinned/PiP task. The
     * output is parsed in-process, which avoids the two extra shell/grep processes the
     * previous implementation paid for every probe.
     */
    private fun activityDump(force: Boolean = false): String {
        val now = SystemClock.elapsedRealtime()
        if (!force) {
            cachedActivityDump?.let { cached ->
                if (now - cachedActivityAt < FOREGROUND_CACHE_MS) return cached
            }
        }
        val result = exec(
            "/system/bin/dumpsys",
            "activity",
            "activities",
            maxBytes = 1_048_576,
            timeoutMs = 2_500
        )
        lastActivityDumpOk = result.success && !result.truncated
        cachedActivityDump = result.output
        cachedActivityAt = now
        return result.output
    }

    @Volatile
    private var foregroundCallback: IForegroundCallback? = null

    @Volatile
    private var taskStackListener: Any? = null

    @Volatile
    private var appOpsCallbackProxy: Any? = null

    @Volatile
    private var appOpsService: Any? = null

    @Volatile
    private var appOpsForegroundActive = false

    @Volatile
    private var lastForegroundNotified: String? = null

    @Volatile
    private var foregroundFromTaskManager = false

    private val taskResolver = TaskManagerForegroundResolver()

    private val foregroundDeath = IBinder.DeathRecipient {
        stopForegroundMonitoring()
    }

    @Volatile
    private var playbackCallback: IPlaybackCallback? = null

    @Volatile
    private var playbackDispatcher: Any? = null

    @Volatile
    private var playbackAudioService: Any? = null

    private val playbackThread = HandlerThread("OneHzPlayback").apply { start() }
    private val playbackHandler = Handler(playbackThread.looper)
    private val playbackDeath = IBinder.DeathRecipient {
        stopPlaybackMonitoring()
    }
    private val activePlaybackKeys = HashSet<PlaybackKey>()

    override fun startPlaybackMonitoring(callback: IPlaybackCallback?): Boolean {
        if (callback == null) return false
        stopPlaybackMonitoring()
        playbackCallback = callback
        runCatching { callback.asBinder().linkToDeath(playbackDeath, 0) }
        val registered = runCatching { registerPlaybackCallback() }
            .onFailure { Log.w(TAG, "playback listener unavailable: ${it.message}") }
            .getOrDefault(false)
        if (!registered) {
            playbackCallback = null
            return false
        }
        return true
    }

    override fun stopPlaybackMonitoring() {
        playbackCallback?.let { callback ->
            runCatching { callback.asBinder().unlinkToDeath(playbackDeath, 0) }
        }
        playbackCallback = null
        val dispatcher = playbackDispatcher
        playbackDispatcher = null
        val audio = playbackAudioService
        playbackAudioService = null
        if (dispatcher != null && audio != null) {
            runCatching {
                val iface = Class.forName("android.media.IPlaybackConfigDispatcher")
                audio.javaClass.getMethod("unregisterPlaybackCallback", iface)
                    .invoke(audio, dispatcher)
            }
        }
        playbackHandler.post { activePlaybackKeys.clear() }
    }

    private fun registerPlaybackCallback(): Boolean {
        val getService = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
        val binder = getService.invoke(null, "audio") as? IBinder ?: return false
        val audio = Class.forName("android.media.IAudioService\$Stub")
            .getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)
        val iface = Class.forName("android.media.IPlaybackConfigDispatcher")
        val callbackBinder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code == PLAYBACK_CONFIG_TRANSACTION) {
                    data.enforceInterface("android.media.IPlaybackConfigDispatcher")
                    val configs = runCatching {
                        data.createTypedArrayList(AudioPlaybackConfiguration.CREATOR)
                    }.getOrNull()
                    val flush = data.readInt() != 0
                    handlePlaybackConfigs(configs, flush)
                    return true
                }
                return super.onTransact(code, data, reply, flags)
            }
        }
        val dispatcher = Proxy.newProxyInstance(
            iface.classLoader,
            arrayOf(iface)
        ) { _, method, _ ->
            when (method.name) {
                "asBinder" -> callbackBinder
                "hashCode" -> System.identityHashCode(callbackBinder)
                "equals" -> false
                "toString" -> "OneHzPlaybackDispatcher"
                else -> null
            }
        }
        audio.javaClass.getMethod("registerPlaybackCallback", iface).invoke(audio, dispatcher)
        playbackDispatcher = dispatcher
        playbackAudioService = audio
        val initial = runCatching {
            audio.javaClass.getMethod("getActivePlaybackConfigurations").invoke(audio) as? List<*>
        }.getOrNull()
        handlePlaybackConfigs(initial, flush = true)
        return true
    }

    private fun handlePlaybackConfigs(configs: List<*>?, flush: Boolean) {
        playbackHandler.post {
            val keys = configs.orEmpty().mapNotNull { config ->
                config?.let(::activePlaybackKey)
            }.toSet()
            val diff = PlaybackSignals.diff(activePlaybackKeys, keys)
            activePlaybackKeys.clear()
            activePlaybackKeys.addAll(keys)
            val callback = playbackCallback ?: return@post
            diff.started.forEach { key ->
                runCatching { callback.onPlaybackSignal(key.uid, key.usage, key.contentType, true) }
            }
            diff.stopped.forEach { key ->
                runCatching { callback.onPlaybackSignal(key.uid, key.usage, key.contentType, false) }
            }
        }
    }

    private fun activePlaybackKey(config: Any): PlaybackKey? {
        val active = runCatching {
            config.javaClass.getMethod("isActive").invoke(config) as? Boolean
        }.getOrNull() ?: return null
        if (!active) return null
        val uid = runCatching {
            config.javaClass.getMethod("getClientUid").invoke(config) as? Int
        }.getOrNull() ?: return null
        if (uid < 0) return null
        val attrs = runCatching {
            config.javaClass.getMethod("getAudioAttributes").invoke(config)
        }.getOrNull() ?: return null
        val usage = runCatching {
            attrs.javaClass.getMethod("getUsage").invoke(attrs) as? Int
        }.getOrNull() ?: return null
        val type = runCatching {
            attrs.javaClass.getMethod("getContentType").invoke(attrs) as? Int
        }.getOrNull() ?: 0
        return PlaybackKey(uid, usage, type)
    }

    override fun foregroundPackage(): String = queryForeground(force = false)

    override fun foregroundPackageFresh(): String = queryForeground(force = true)

    private fun queryForeground(force: Boolean): String {
        val structured = taskResolver.topPackage()
        if (!structured.isNullOrBlank()) {
            foregroundFromTaskManager = true
            return structured
        }
        foregroundFromTaskManager = false
        return parseForeground(activityDump(force)) ?: ""
    }

    /**
     * Registers an [android.app.ITaskStackListener] through the hidden task-manager service.
     * The shell UID has MANAGE_ACTIVITY_TASKS, but hidden-API access and the callback ABI can
     * vary by platform; returning false lets the app fall back to the touch probe.
     */
    override fun startForegroundMonitoring(callback: IForegroundCallback?): Boolean {
        if (callback == null) return false
        stopForegroundMonitoring()
        foregroundCallback = callback
        runCatching { callback.asBinder().linkToDeath(foregroundDeath, 0) }
        val taskListener = runCatching { registerTaskStackListener() }
            .onFailure { Log.w(TAG, "foreground listener unavailable: ${it.message}") }
            .getOrDefault(false)
        val appOps = runCatching { registerAppOpsForegroundWatcher() }
            .onFailure { Log.w(TAG, "foreground appops watcher unavailable: ${it.message}") }
            .getOrDefault(false)
        appOpsForegroundActive = appOps
        if (!taskListener && !appOps) {
            foregroundCallback = null
            return false
        }
        scheduleForegroundQuery(immediate = true)
        return taskListener
    }

    override fun stopForegroundMonitoring() {
        foregroundCallback?.let { callback ->
            runCatching { callback.asBinder().unlinkToDeath(foregroundDeath, 0) }
        }
        foregroundCallback = null
        lastForegroundNotified = null
        foregroundHandler.removeCallbacks(foregroundQuery)
        stopAppOpsForegroundWatcher()
        unregisterTaskStackListener()
    }

    private fun registerAppOpsForegroundWatcher(): Boolean {
        if (appOpsCallbackProxy != null) return true
        val getService = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
        val binder = getService.invoke(null, "appops") as? IBinder ?: return false
        val service = Class.forName("com.android.internal.app.IAppOpsService\$Stub")
            .getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)
        val method = service.javaClass.methods.firstOrNull {
            it.name == "startWatchingModeWithFlags"
        } ?: return false
        val callbackType = method.parameterTypes.last()
        val callbackBinder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (appOpsForegroundActive) scheduleForegroundQuery(immediate = false)
                return true
            }
        }
        val proxy = Proxy.newProxyInstance(
            callbackType.classLoader,
            arrayOf(callbackType)
        ) { _, called, _ ->
            when (called.name) {
                "asBinder" -> callbackBinder
                "hashCode" -> System.identityHashCode(callbackBinder)
                "equals" -> false
                "toString" -> "OneHzAppOpsForeground"
                else -> null
            }
        }
        val op = runCatching {
            Class.forName("android.app.AppOpsManager")
                .getMethod("strOpToOp", String::class.java)
                .invoke(null, "android:get_usage_stats") as? Int
        }.getOrNull() ?: 43
        method.invoke(service, op, null, 1, proxy)
        appOpsCallbackProxy = proxy
        appOpsService = service
        return true
    }

    private fun stopAppOpsForegroundWatcher() {
        appOpsForegroundActive = false
        val proxy = appOpsCallbackProxy
        val service = appOpsService
        appOpsCallbackProxy = null
        appOpsService = null
        if (proxy == null || service == null) return
        runCatching {
            service.javaClass.methods.firstOrNull {
                it.name == "stopWatchingMode" && it.parameterCount == 1
            }?.invoke(service, proxy)
        }
    }

    private fun registerTaskStackListener(): Boolean {
        if (taskStackListener != null) return true
        val listenerInterface = Class.forName("android.app.ITaskStackListener")
        val callbackBinder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                // ITaskStackListener.onTaskStackChanged() is the first oneway method.
                if (code == TASK_STACK_CHANGED_TRANSACTION) {
                    scheduleForegroundQuery(immediate = false)
                    return true
                }
                return super.onTransact(code, data, reply, flags)
            }
        }
        val listener = Proxy.newProxyInstance(
            listenerInterface.classLoader,
            arrayOf(listenerInterface)
        ) { _, method, args ->
            when (method.name) {
                "asBinder" -> callbackBinder
                "hashCode" -> System.identityHashCode(callbackBinder)
                "equals" -> callbackBinder === args?.firstOrNull()
                "toString" -> "OneHzTaskStackListener"
                else -> null
            }
        }
        val taskManager = Class.forName("android.app.ActivityTaskManager")
            .getMethod("getService")
            .invoke(null) ?: return false
        Class.forName("android.app.IActivityTaskManager")
            .getMethod("registerTaskStackListener", listenerInterface)
            .invoke(taskManager, listener)
        taskStackListener = listener
        return true
    }

    private fun unregisterTaskStackListener() {
        val listener = taskStackListener ?: return
        taskStackListener = null
        runCatching {
            val listenerInterface = Class.forName("android.app.ITaskStackListener")
            val taskManager = Class.forName("android.app.ActivityTaskManager")
                .getMethod("getService")
                .invoke(null) ?: return@runCatching
            Class.forName("android.app.IActivityTaskManager")
                .getMethod("unregisterTaskStackListener", listenerInterface)
                .invoke(taskManager, listener)
        }
    }

    private val foregroundQuery = Runnable {
        val callback = foregroundCallback ?: return@Runnable
        val pkg = queryForeground(force = true)
        if (pkg.isBlank() || pkg == lastForegroundNotified) return@Runnable
        lastForegroundNotified = pkg
        runCatching { callback.onForegroundPackage(pkg) }
    }

    private fun scheduleForegroundQuery(immediate: Boolean) {
        if (foregroundCallback == null) return
        foregroundHandler.removeCallbacks(foregroundQuery)
        foregroundHandler.postDelayed(
            foregroundQuery,
            if (immediate) 0L else FOREGROUND_DEBOUNCE_MS
        )
    }

    @Volatile
    private var cachedVideoAt = 0L

    @Volatile
    private var cachedVideoPackage: String? = null

    @Volatile
    private var cachedVideoResult: String? = null

    @Volatile
    private var cachedVideoConfig: String? = null

    @Volatile
    private var cachedVideoPip: String? = null

    /**
     * Video detection for the app currently in the foreground, without an app whitelist.
     *
     * The user config selects which signals are consulted. The default rules are:
     * 1. a MediaSession that exists but is paused is authoritative: no video;
     * 2. the foreground app must hold a video codec (Codec2 ResourceManager);
     * 3. with a playing session the codec is enough; without a session, a started
     *    USAGE_MEDIA player confirms that the video is not paused.
     *
     * Packages in the forced list skip every probe and are always reported as playing.
     */
    override fun videoPlaybackWithConfig(config: String?): String {
        val cfg = VideoConfig.decode(config)
        val structured = taskResolver.snapshot()
        val pkg: String
        val pipPackage: String?
        if (structured != null) {
            foregroundFromTaskManager = true
            pkg = structured.topPackage.orEmpty()
            pipPackage = structured.pipPackage
        } else {
            foregroundFromTaskManager = false
            val activity = activityDump()
            if (!lastActivityDumpOk) {
                return cacheVideo(
                    "",
                    null,
                    cfg,
                    VideoSignals.Verdict(VideoSignals.Source.UNKNOWN, null, "probe-error")
                )
            }
            pkg = parseForeground(activity) ?: ""
            pipPackage = PipSignals.packageName(activity)
        }

        if (pkg.isBlank()) {
            return cacheVideo(
                pkg,
                pipPackage,
                cfg,
                pipVerdict(pipPackage)
                    ?: VideoSignals.Verdict(VideoSignals.Source.NONE, null, "no-foreground")
            )
        }
        if (pkg in cfg.forcedPackages) {
            return cacheVideo(
                pkg,
                pipPackage,
                cfg,
                VideoSignals.Verdict(VideoSignals.Source.PLAYING, pkg, "forced")
            )
        }
        if (!cfg.hasPositiveSignal) {
            return cacheVideo(
                pkg,
                pipPackage,
                cfg,
                pipVerdict(pipPackage)
                    ?: VideoSignals.Verdict(VideoSignals.Source.NONE, pkg, "no-signal")
            )
        }

        val encodedCfg = cfg.encode()
        val now = SystemClock.elapsedRealtime()
        cachedVideoResult?.let { cached ->
            if (cachedVideoPackage == pkg &&
                cachedVideoPip == pipPackage &&
                cachedVideoConfig == encodedCfg
            ) {
                // A positive verdict is stable enough to reuse; a negative one must expire
                // quickly so the touch-up probe can catch a video that just started.
                val positive = cached.startsWith("playing") || cached.startsWith("pip")
                val ttl = if (positive) VIDEO_CACHE_MS else VIDEO_CACHE_NEGATIVE_MS
                if (now - cachedVideoAt < ttl) return cached
            }
        }

        // The session dump is needed by more than one branch; keep one call per probe.
        var probeFailed = false
        fun readDump(vararg command: String, maxBytes: Int = 1_048_576): String {
            val result = exec(*command, maxBytes = maxBytes, timeoutMs = 2_500)
            if (!result.success || result.truncated) probeFailed = true
            return result.output
        }
        fun unknown(packageName: String?): String = cacheVideo(
            packageName.orEmpty(),
            pipPackage,
            cfg,
            VideoSignals.Verdict(VideoSignals.Source.UNKNOWN, packageName, "probe-error")
        )

        var sessionsDump: String? = null
        fun sessions(): String {
            sessionsDump?.let { return it }
            val dump = readDump("/system/bin/dumpsys", "media_session")
            sessionsDump = dump
            return dump
        }

        // A PiP window owned by another app is the video signal. Read its own session so a
        // paused window releases the floor; a playing one falls through to the PiP verdict.
        if (pipPackage != null && pipPackage != pkg && cfg.useMediaSession &&
            cfg.pausedSessionBlocks
        ) {
            val pipSession = VideoSignals.sessionState(sessions(), pipPackage)
            if (probeFailed) return unknown(pkg)
            if (pipSession != null && !VideoSignals.isActive(pipSession)) {
                return cacheVideo(
                    pkg,
                    pipPackage,
                    cfg,
                    VideoSignals.Verdict(VideoSignals.Source.NONE, pipPackage, "pip:$pipSession")
                )
            }
        }

        val sessions = if (cfg.useMediaSession) sessions() else ""
        if (probeFailed) return unknown(pkg)
        val session = if (cfg.useMediaSession) VideoSignals.sessionState(sessions, pkg) else null

        // A session that exists but is not playing is authoritative when the rule is on. A
        // paused PiP window falls under the same rule: a paused player is not consuming
        // frames, and resuming it in the window is a touch that probes again.
        if (cfg.useMediaSession && cfg.pausedSessionBlocks &&
            session != null && !VideoSignals.isActive(session)
        ) {
            return cacheVideo(
                pkg,
                pipPackage,
                cfg,
                VideoSignals.Verdict(VideoSignals.Source.NONE, pkg, "session:$session")
            )
        }

        val codecs = if (cfg.requireVideoCodec) {
            VideoSignals.videoCodecPids(
                readDump("/system/bin/dumpsys", "media.resource_manager")
            )
        } else {
            emptyMap()
        }
        if (probeFailed) return unknown(pkg)

        // Resolve only the candidate PIDs instead of spawning `ps -A` (~60 ms) for the whole system.
        val matchingPids = mutableSetOf<Int>()
        var psFallbackDump: String? = null
        fun resolveMatchingPids(candidates: Set<Int>): Set<Int> {
            if (candidates.isEmpty()) return emptySet()
            val direct = readMatchingPidsFromProc(candidates, pkg)
            if (direct != null) {
                matchingPids.addAll(direct)
                return direct
            }
            val ps = psFallbackDump ?: readDump("/system/bin/ps", "-A", "-o", "PID,NAME").also {
                psFallbackDump = it
            }
            val fromPs = VideoSignals.processPids(ps, pkg)
            matchingPids.addAll(fromPs)
            return fromPs.intersect(candidates)
        }

        val hasForegroundCodec = if (cfg.requireVideoCodec) {
            if (codecs.isEmpty()) {
                false
            } else {
                resolveMatchingPids(codecs.keys).isNotEmpty()
            }
        } else {
            true
        }
        if (probeFailed) return unknown(pkg)

        // Audio only confirms playback when there is no playing session to confirm it, and only
        // when the codec gate (if enabled) already passed.
        val sessionPlaying = cfg.useMediaSession && session != null && VideoSignals.isActive(session)
        val audioStarted = if (cfg.requireStartedAudio && !sessionPlaying && hasForegroundCodec) {
            val startedPids = VideoSignals.mediaAudioStartedPids(
                readDump("/system/bin/dumpsys", "audio")
            )
            if (probeFailed) {
                false
            } else {
                resolveMatchingPids(startedPids).isNotEmpty()
            }
        } else {
            false
        }
        if (probeFailed) return unknown(pkg)

        val decision = VideoSignals.decide(cfg, pkg, session, matchingPids, codecs, audioStarted)
        val effective = if (decision.source == VideoSignals.Source.PLAYING) {
            decision
        } else {
            pipVerdict(pipPackage) ?: decision
        }
        return cacheVideo(pkg, pipPackage, cfg, effective)
    }

    /**
     * Reads `/proc/<pid>/cmdline` directly for the handful of candidate PIDs (typically 0-3).
     * Returns null if procfs is unreadable so the caller can fall back to `ps -A`.
     */
    private fun readMatchingPidsFromProc(candidates: Set<Int>, packageName: String): Set<Int>? {
        val matched = mutableSetOf<Int>()
        var readableCount = 0
        for (pid in candidates) {
            val file = java.io.File("/proc/$pid/cmdline")
            val raw = try {
                if (!file.exists()) continue
                file.readBytes()
            } catch (_: SecurityException) {
                return null
            } catch (_: Throwable) {
                continue
            }
            readableCount++
            if (raw.isEmpty()) continue
            val nul = raw.indexOf(0)
            val len = if (nul >= 0) nul else raw.size
            val name = String(raw, 0, len, Charsets.UTF_8).trim()
            if (name.isNotEmpty() && VideoSignals.matchesPackage(name, packageName)) {
                matched += pid
            }
        }
        if (readableCount == 0 && candidates.isNotEmpty()) {
            // Confirm procfs itself is readable (PIDs may simply have exited).
            if (!java.io.File("/proc/self/cmdline").canRead()) return null
        }
        return matched
    }

    /** A pinned/PiP task comes from the same snapshot as the foreground lookup. */
    private fun pipVerdict(pipPackage: String?): VideoSignals.Verdict? =
        pipPackage?.takeIf { it.isNotBlank() }?.let { pip ->
            VideoSignals.Verdict(VideoSignals.Source.PIP, pip, "pip")
        }

    /** Kept for an app process started by a previous version: defaults apply. */
    override fun videoPlayback(): String = videoPlaybackWithConfig(null)

    private fun cacheVideo(
        pkg: String,
        pipPackage: String?,
        config: VideoConfig,
        verdict: VideoSignals.Verdict
    ): String {
        val encoded = verdict.encode()
        cachedVideoPackage = pkg
        cachedVideoPip = pipPackage
        cachedVideoResult = encoded
        cachedVideoConfig = config.encode()
        cachedVideoAt = SystemClock.elapsedRealtime()
        return encoded
    }

    override fun setDozeWhitelist(packageName: String?, enabled: Boolean): Boolean {
        if (packageName == null || !PACKAGE_NAME.matches(packageName)) return false
        val sign = if (enabled) "+" else "-"
        // `dumpsys deviceidle sys-whitelist` reports success without changing anything on
        // some builds, and dumpsys exits 0 even for unknown commands. Use the shell command
        // first and confirm the result by reading the list back.
        val commands = listOf(
            arrayOf("/system/bin/cmd", "deviceidle", "whitelist", "$sign$packageName"),
            arrayOf("/system/bin/dumpsys", "deviceidle", "whitelist", "$sign$packageName"),
        )
        for (command in commands) {
            if (!exec(*command).success) continue
            if (whitelistContains(packageName) == enabled) return true
        }
        return false
    }

    override fun isDozeWhitelisted(packageName: String?): Boolean {
        if (packageName == null || !PACKAGE_NAME.matches(packageName)) return false
        return whitelistContains(packageName)
    }

    private fun whitelistContains(packageName: String): Boolean {
        val output = exec("/system/bin/dumpsys", "deviceidle", "whitelist", maxBytes = 65_536).output
        return output.lineSequence().any { line ->
            line.trim().split(',').getOrNull(1) == packageName
        }
    }

    override fun dozeWhitelist(): String =
        exec("/system/bin/dumpsys", "deviceidle", "whitelist", maxBytes = 65_536).output

    /**
     * `force-idle` without an argument selects deep idle, which is the portable form across
     * Android 12+. `light` is only sent when the user asks for it.
     */
    override fun forceIdle(deep: Boolean): Boolean {
        val args = if (deep) {
            arrayOf("deviceidle", "force-idle")
        } else {
            arrayOf("deviceidle", "force-idle", "light")
        }
        // `cmd` starts the system command directly and is the faster path on Android 12+.
        // Keep `dumpsys` as a fallback for builds where `cmd deviceidle` is unavailable.
        if (exec("/system/bin/cmd", *args).success) return true
        return exec("/system/bin/dumpsys", *args).success
    }

    override fun unforceIdle(): Boolean {
        // Same order as forceIdle. The controller still verifies the real idle state before
        // clearing its persisted flag, so a false positive here is not trusted.
        val unforced = exec("/system/bin/cmd", "deviceidle", "unforce").success ||
            exec("/system/bin/dumpsys", "deviceidle", "unforce").success
        if (!unforced) return false
        // `unforce` only clears the forced flag. On One UI the state can stay IDLE while
        // the screen is off, so a guard change would not actually leave idle. The
        // documented motion command brings the device back to INACTIVE without waking it.
        if (!exec("/system/bin/cmd", "deviceidle", "motion").success) {
            exec("/system/bin/dumpsys", "deviceidle", "motion")
        }
        return true
    }

    override fun idleState(): String {
        // The state lines are at the end of a ~23 KB dump on One UI; a smaller cap
        // truncates them and makes the verification read an empty state.
        val dump = exec("/system/bin/dumpsys", "deviceidle", maxBytes = 65_536, timeoutMs = 3_000).output
        return DozeState.encode(dump)
    }

    override fun pipPackage(): String {
        val structured = taskResolver.snapshot()
        if (structured != null) {
            return structured.pipPackage.orEmpty()
        }
        return activityDump()
    }

    private fun parseForeground(text: String): String? {
        if (text.isBlank()) return null
        for (pattern in FOREGROUND_PATTERNS) {
            val pkg = pattern.find(text)?.groupValues?.get(1) ?: continue
            if (pkg == "com.android.systemui" || pkg == "android") continue
            if (PACKAGE_NAME.matches(pkg)) return pkg
        }
        return null
    }

    override fun startTouchMonitoring(devicePaths: Array<out String>?, callback: ITouchCallback?) {
        if (devicePaths == null || callback == null) return
        touchCallback = callback
        stoppingAll = false

        @Suppress("SENSELESS_COMPARISON")
        val safe = devicePaths.asSequence()
            .filter { it != null && DEVICE_PATH.matches(it) }
            .distinct()
            .take(MAX_MONITORS)
            .toList()

        requestedPaths = safe.toSet()

        safe.forEach { path ->
            restarts.remove(path)
            if (monitors.containsKey(path)) return@forEach
            val monitor = Monitor(path)
            if (monitors.putIfAbsent(path, monitor) == null) spawn(monitor)
        }

        // A device that no longer passes the filter must stop feeding the engine.
        monitors.keys.filter { it !in requestedPaths }.forEach { stopMonitor(it, notify = true) }
    }

    override fun stopTouchMonitoring() {
        requestedPaths = emptySet()
        stoppingAll = true
        monitors.keys.toList().forEach { stopMonitor(it, notify = true) }
        touchCallback = null
    }

    private fun spawn(monitor: Monitor) {
        monitor.stopping = false
        monitor.thread = Thread({
            try {
                if (!runBinaryEvdev(monitor)) {
                    runGeteventFallback(monitor)
                }
            } catch (_: Throwable) {
                // Best effort: restarted below while the device is still requested.
            } finally {
                monitor.process?.destroySafely()
                monitor.process = null
                monitor.closeWakePipe()
                if (monitor.down) {
                    monitor.down = false
                    monitor.parser.reset()
                    monitor.binaryParser.reset()
                    monitor.pointers = 0
                    emit(monitor, down = false)
                }
                monitors.remove(monitor.path, monitor)
                if (!monitor.stopping && !stoppingAll && requestedPaths.contains(monitor.path)) {
                    runCatching { touchCallback?.onTouch(monitor.path, ACTION_STOPPED, 0) }
                    scheduleRestart(monitor.path)
                }
            }
        }, "OneHzInput-${monitor.path.substringAfterLast('/')}").apply {
            isDaemon = false
            start()
        }
    }

    /**
     * Reads `/dev/input/eventX` directly via `Os.poll` + `Os.read` with zero child processes and
     * zero per-event allocations. Returns false only if opening the device failed so the caller
     * can transparently fall back to `getevent -lt`.
     */
    private fun runBinaryEvdev(monitor: Monitor): Boolean {
        val eventFd = try {
            Os.open(monitor.path, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK, 0)
        } catch (t: Throwable) {
            Log.w(TAG, "direct evdev open failed for ${monitor.path}: ${t.message}")
            return false
        }
        val pipeFds = try {
            Os.pipe()
        } catch (t: Throwable) {
            runCatching { Os.close(eventFd) }
            return false
        }
        val wakeReadFd = pipeFds[0]
        val wakeWriteFd = pipeFds[1]
        monitor.setWakePipe(wakeReadFd, wakeWriteFd)
        monitor.usingEvdev = true

        val eventSize = monitor.binaryParser.eventSize
        val buffer = ByteArray(eventSize * EVDEV_BATCH_EVENTS)
        val pollFds = arrayOf(
            StructPollfd().apply {
                fd = eventFd
                events = OsConstants.POLLIN.toShort()
            },
            StructPollfd().apply {
                fd = wakeReadFd
                events = OsConstants.POLLIN.toShort()
            }
        )
        try {
            var carry = 0
            while (!monitor.stopping && requestedPaths.contains(monitor.path)) {
                val ready = try {
                    Os.poll(pollFds, -1)
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EINTR) continue
                    break
                }
                if (ready <= 0) continue
                if (pollFds[1].revents.toInt() != 0) break
                val revents = pollFds[0].revents.toInt()
                if ((revents and (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL)) != 0) {
                    break
                }
                if ((revents and OsConstants.POLLIN) == 0) continue

                while (!monitor.stopping && requestedPaths.contains(monitor.path)) {
                    val read = try {
                        Os.read(eventFd, buffer, carry, buffer.size - carry)
                    } catch (e: ErrnoException) {
                        if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) break
                        throw e
                    }
                    if (read <= 0) break
                    val total = carry + read
                    val usable = total - (total % eventSize)
                    if (usable > 0) {
                        try {
                            monitor.binaryParser.feedBuffer(buffer, usable) { down, pointers ->
                                monitor.pointers = pointers
                                monitor.down = down
                                emit(monitor, down)
                            }
                            monitor.pointers = monitor.binaryParser.activePointers
                        } catch (_: RemoteException) {
                            stopTouchMonitoring()
                            return true
                        }
                    }
                    carry = total - usable
                    if (carry > 0) {
                        System.arraycopy(buffer, usable, buffer, 0, carry)
                    }
                }
            }
        } finally {
            runCatching { Os.close(eventFd) }
            monitor.closeWakePipe()
        }
        return true
    }

    /** Fallback when direct `/dev/input/eventX` open is denied: invokes `getevent` directly without `sh`. */
    private fun runGeteventFallback(monitor: Monitor) {
        monitor.usingEvdev = false
        val process = ProcessBuilder(
            "/system/bin/getevent",
            "-lt",
            monitor.path
        ).redirectErrorStream(true).start()
        monitor.process = process
        BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
            while (!monitor.stopping && requestedPaths.contains(monitor.path)) {
                val line = reader.readLine() ?: break
                handleInputLine(line.trimEnd(), monitor)
            }
        }
    }

    private fun stopMonitor(path: String, notify: Boolean) {
        val monitor = monitors.remove(path) ?: return
        monitor.stopping = true
        monitor.signalWake()
        val process = monitor.process
        monitor.process = null
        process?.destroySafely()

        val thread = monitor.thread
        monitor.thread = null
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(THREAD_JOIN_MS) }
        }

        if (monitor.down) {
            monitor.down = false
            monitor.parser.reset()
            monitor.binaryParser.reset()
            monitor.pointers = 0
            if (notify) emit(monitor, down = false)
        }
    }

    private fun scheduleRestart(path: String) {
        val attempt = restarts[path] ?: 0
        restarts[path] = attempt + 1
        val delay = when (attempt) {
            0 -> 2_000L
            1 -> 5_000L
            2 -> 10_000L
            else -> 30_000L
        }
        watchdog.schedule(
            {
                if (!stoppingAll && requestedPaths.contains(path) &&
                    !monitors.containsKey(path)
                ) {
                    val monitor = Monitor(path)
                    if (monitors.putIfAbsent(path, monitor) == null) spawn(monitor)
                }
            },
            delay,
            TimeUnit.MILLISECONDS
        )
    }

    private fun handleInputLine(line: String, monitor: Monitor) {
        try {
            val transition = monitor.parser.feed(line)
            monitor.pointers = monitor.parser.activePointers
            if (transition != 0) {
                val down = transition > 0
                monitor.down = down
                emit(monitor, down)
            }
        } catch (_: RemoteException) {
            stopTouchMonitoring()
        }
    }

    private fun emit(monitor: Monitor, down: Boolean) {
        val callback = touchCallback ?: return
        runCatching {
            callback.onTouch(
                monitor.path,
                if (down) ACTION_DOWN else ACTION_UP,
                monitors.values.sumOf { it.pointers }
            )
        }
    }

    private fun rememberSetting(namespace: String, key: String) {
        val id = SettingsKey(namespace, key)
        if (writtenSettings.containsKey(id)) return
        val raw = settingGet(namespace, key)
        writtenSettings.putIfAbsent(id, RememberedSetting.stored(raw))
    }

    private fun restoreOwnWrites(): Boolean {
        if (writtenSettings.isEmpty()) return true
        if (!cleaned.compareAndSet(false, true)) return false
        var restored = true
        for ((id, value) in writtenSettings) {
            val ok = if (RememberedSetting.deleteOnRestore(value)) {
                settingDelete(id.namespace, id.key)
            } else {
                settingPut(id.namespace, id.key, value)
            }
            if (!ok) restored = false
        }
        writtenSettings.clear()
        cleaned.set(false)
        return restored
    }

    override fun isReady(): Boolean = !cleaned.get()

    override fun restoreCapturedSettings(): Boolean = restoreOwnWrites()

    override fun writeSecureMode(key: String?, value: Int): Boolean {
        if (key == null || key !in SECURE_KEYS || value !in 0..2) return false
        rememberSetting("secure", key)
        return writeMode(key, value)
    }

    override fun readSecureMode(key: String?): Int =
        if (key != null && key in SECURE_KEYS) readMode(key) else -1

    override fun readRefreshRateSetting(key: String?): String {
        if (key == null || key !in RATE_KEYS) return ""
        val raw = settingGet("system", key)
        return if (raw == "null") "" else raw
    }

    override fun writeRefreshRateSetting(key: String?, value: String?): Boolean {
        if (key == null || key !in RATE_KEYS || value == null) return false
        val safe = value.toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f }?.toString() ?: return false
        rememberSetting("system", key)
        return settingPut("system", key, safe)
    }

    override fun deleteRefreshRateSetting(key: String?): Boolean {
        if (key == null || key !in RATE_KEYS) return false
        rememberSetting("system", key)
        return settingDelete("system", key)
    }

    /**
     * HyperOS exposes its user-facing rate limit in Settings.Secure. The values are integers;
     * the two keys below are the only ones accepted, so this cannot become a generic secure
     * settings writer.
     */
    override fun readSecureSetting(key: String?): String {
        if (key == null || key !in SECURE_RATE_KEYS) return ""
        val raw = settingGet("secure", key)
        return if (raw == "null") "" else raw
    }

    override fun writeSecureSetting(key: String?, value: String?): Boolean {
        if (key == null || key !in SECURE_RATE_KEYS || value == null) return false
        val safe = value.toIntOrNull()?.takeIf { it in 1..240 }?.toString() ?: return false
        rememberSetting("secure", key)
        return settingPut("secure", key, safe)
    }

    override fun deleteSecureSetting(key: String?): Boolean {
        if (key == null || key !in SECURE_RATE_KEYS) return false
        rememberSetting("secure", key)
        return settingDelete("secure", key)
    }

    override fun writeGlobalString(key: String?, value: String?): Boolean {
        if (key == null || value == null || key !in GLOBAL_KEYS) return false
        rememberSetting("global", key)
        return settingPut("global", key, value)
    }

    override fun readGlobalString(key: String?): String {
        if (key == null || key !in GLOBAL_KEYS) return ""
        val raw = settingGet("global", key)
        return if (raw == "null") "" else raw
    }

    /**
     * Samsung's AOD service reads this debug key when the AOD starts and uses it as the raw
     * platform brightness (0..255), overriding its own auto brightness. The value is validated
     * here so the app can never write an arbitrary setting through this method.
     */
    override fun writeAodBrightness(value: Int): Boolean {
        if (value !in 0..255) return false
        rememberSetting("system", AOD_BRIGHTNESS_KEY)
        return settingPut("system", AOD_BRIGHTNESS_KEY, value.toString())
    }

    override fun clearAodBrightness(): Boolean {
        rememberSetting("system", AOD_BRIGHTNESS_KEY)
        return settingDelete("system", AOD_BRIGHTNESS_KEY)
    }

    override fun readAodBrightness(): Int =
        settingGet("system", AOD_BRIGHTNESS_KEY).toIntOrNull() ?: -1

    /** Filtered dump used only to verify that the AOSP refresh-rate route is present. */
    override fun displayCapabilities(): String = exec(
        "/system/bin/sh",
        "-c",
        "dumpsys display | grep -E 'mSupportedRefreshRates|mSupportedModesByDisplay|" +
            "mDefaultModeByDisplay|mDefaultPeakRefreshRate|mDefaultRefreshRate'",
        maxBytes = 65_536,
        timeoutMs = 2_500
    ).output

    /** On-demand read-back so the hot path can trust the exit code. */
    override fun verifySettings(): String {
        val mode = readMode(MODE_KEY)
        val peak = settingGet("system", "peak_refresh_rate")
        val min = settingGet("system", "min_refresh_rate")
        return "mode=$mode · peak=$peak · min=$min"
    }

    override fun serviceStats(): String {
        val source = when {
            foregroundCallback == null -> "off"
            foregroundFromTaskManager -> "task-manager"
            else -> "dump-fallback"
        }
        val settingsMode = if (settingsClient.isActive) {
            "binder(${settingsClient.directCount})"
        } else {
            "cmd"
        }
        val touchMode = when {
            monitors.isEmpty() -> "off"
            monitors.values.all { it.usingEvdev } -> "evdev"
            else -> "getevent"
        }
        val appOps = when {
            !appOpsForegroundActive -> "off"
            else -> "watcher"
        }
        return "commands=${commandCount.get()} · settings=$settingsMode · touch=$touchMode(${monitors.size}) · foreground=$source · appops=$appOps"
    }

    override fun registerClient(client: IBinder?) {
        if (client == null || client === clientBinder) return
        unregisterClient()
        runCatching { client.linkToDeath(clientDeath, 0) }
        clientBinder = client
    }

    private fun unregisterClient() {
        clientBinder?.let { runCatching { it.unlinkToDeath(clientDeath, 0) } }
        clientBinder = null
    }

    override fun destroy() {
        shutdownAndExit()
    }

    private fun shutdownAndExit() {
        try {
            stopPlaybackMonitoring()
        } catch (_: Throwable) {
        }
        try {
            stopForegroundMonitoring()
        } catch (_: Throwable) {
        }
        try {
            stopTouchMonitoring()
        } catch (_: Throwable) {
        }
        try {
            restoreOwnWrites()
        } catch (_: Throwable) {
        }
        try {
            settingsClient.release()
        } catch (_: Throwable) {
        }
        exitProcess(0)
    }

    /**
     * Runs a privileged command with a real deadline and a bounded read.
     * The watchdog kills the child even if the read is blocked, which the old
     * readText()+waitFor() order could not guarantee.
     */
    private fun exec(vararg command: String, maxBytes: Int = 8_192, timeoutMs: Long = 3_000): CommandResult {
        var process: Process? = null
        var timeoutTask: java.util.concurrent.ScheduledFuture<*>? = null
        val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
        val startedAt = SystemClock.elapsedRealtime()
        return try {
            commandCount.incrementAndGet()
            val started = ProcessBuilder(*command).redirectErrorStream(true).start()
            process = started
            timeoutTask = watchdog.schedule(
                {
                    if (started.isAlive) {
                        timedOut.set(true)
                        started.destroyForcibly()
                    }
                },
                timeoutMs,
                TimeUnit.MILLISECONDS
            )

            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(4_096)
            var total = 0
            started.inputStream.use { stream ->
                while (total < maxBytes) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    total += read
                }
            }
            val truncated = total >= maxBytes && started.isAlive
            if (truncated) started.destroyForcibly()
            val done = started.waitFor(2, TimeUnit.SECONDS)
            val success = done && !timedOut.get() && started.exitValue() == 0
            val result = CommandResult(
                success = success,
                output = output.toString(Charsets.UTF_8.name()),
                elapsedMs = SystemClock.elapsedRealtime() - startedAt,
                timedOut = timedOut.get(),
                truncated = truncated
            )
            if (!success || truncated) {
                Log.w(
                    TAG,
                    "command failed binary=${command.firstOrNull()} " +
                        "success=$success timeout=${result.timedOut} truncated=$truncated " +
                        "bytes=$total in=${result.elapsedMs}ms"
                )
            }
            result
        } catch (t: Throwable) {
            Log.w(TAG, "command exception binary=${command.firstOrNull()}: ${t.message}")
            CommandResult(
                success = false,
                output = "",
                elapsedMs = SystemClock.elapsedRealtime() - startedAt,
                timedOut = timedOut.get()
            )
        } finally {
            timeoutTask?.cancel(false)
            process?.destroySafely()
        }
    }

    private fun settingGet(namespace: String, key: String): String {
        return when (val direct = settingsClient.get(namespace, key)) {
            is DirectSettingsClient.CallResult.Ok -> direct.value?.trim().orEmpty()
            DirectSettingsClient.CallResult.Unavailable ->
                exec("/system/bin/cmd", "settings", "get", namespace, key).output.trim()
        }
    }

    private fun settingPut(namespace: String, key: String, value: String): Boolean {
        return when (settingsClient.put(namespace, key, value)) {
            is DirectSettingsClient.CallResult.Ok -> true
            DirectSettingsClient.CallResult.Unavailable -> {
                val result = exec("/system/bin/cmd", "settings", "put", namespace, key, value)
                if (!result.success) {
                    Log.w(TAG, "settings put failed table=$namespace key=$key output=${result.output.take(200)}")
                }
                result.success
            }
        }
    }

    private fun settingDelete(namespace: String, key: String): Boolean {
        return when (settingsClient.delete(namespace, key)) {
            is DirectSettingsClient.CallResult.Ok -> true
            DirectSettingsClient.CallResult.Unavailable ->
                exec("/system/bin/cmd", "settings", "delete", namespace, key).success
        }
    }

    private fun readMode(key: String): Int =
        settingGet("secure", key).toIntOrNull() ?: -1

    private fun writeMode(key: String, value: Int): Boolean =
        settingPut("secure", key, value.toString())

    private fun Process.destroySafely() {
        runCatching { outputStream?.close() }
        runCatching { inputStream?.close() }
        runCatching { destroy() }
        runCatching { if (!waitFor(500, TimeUnit.MILLISECONDS)) destroyForcibly() }
    }

    private data class SettingsKey(val namespace: String, val key: String)

    private class Monitor(val path: String) {
        private val pipeLock = Any()
        private var wakeReadFd: FileDescriptor? = null
        private var wakeWriteFd: FileDescriptor? = null

        @Volatile var process: Process? = null
        @Volatile var thread: Thread? = null
        @Volatile var stopping = false
        @Volatile var down = false
        @Volatile var pointers = 0
        @Volatile var usingEvdev = false
        val parser = MtTouchParser()
        val binaryParser = BinaryEvdevParser(EVDEV_EVENT_SIZE)

        fun setWakePipe(readFd: FileDescriptor, writeFd: FileDescriptor) {
            synchronized(pipeLock) {
                wakeReadFd = readFd
                wakeWriteFd = writeFd
            }
        }

        fun signalWake() {
            synchronized(pipeLock) {
                val fd = wakeWriteFd ?: return
                runCatching { Os.write(fd, byteArrayOf(1), 0, 1) }
            }
        }

        fun closeWakePipe() {
            synchronized(pipeLock) {
                wakeReadFd?.let { runCatching { Os.close(it) } }
                wakeWriteFd?.let { runCatching { Os.close(it) } }
                wakeReadFd = null
                wakeWriteFd = null
            }
        }
    }

    private data class CommandResult(
        val success: Boolean,
        val output: String,
        val elapsedMs: Long = 0L,
        val timedOut: Boolean = false,
        val truncated: Boolean = false
    )

    private companion object {
        const val TAG = "OneHzForeground"
        const val MODE_KEY = "refresh_rate_mode"
        const val AOD_BRIGHTNESS_KEY = "debug_aod_brightness"

        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val ACTION_STOPPED = 2
        const val MAX_MONITORS = 4
        const val THREAD_JOIN_MS = 250L
        const val EVDEV_BATCH_EVENTS = 64
        const val ORPHAN_STARTUP_TIMEOUT_MS = 30_000L

        const val FOREGROUND_CACHE_MS = 250L
        const val FOREGROUND_DEBOUNCE_MS = 80L
        const val VIDEO_CACHE_MS = 800L
        const val VIDEO_CACHE_NEGATIVE_MS = 800L
        const val TASK_STACK_CHANGED_TRANSACTION = 1
        const val PLAYBACK_CONFIG_TRANSACTION = 1

        val EVDEV_EVENT_SIZE: Int = runCatching {
            BinaryEvdevParser.eventSizeForArch(Os.uname().machine)
        }.getOrDefault(BinaryEvdevParser.EVENT_SIZE_64)

        val DEVICE_PATH = Regex("/dev/input/event[0-9]+")
        val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
        val FOREGROUND_PATTERNS = listOf(
            Regex("""(?:mResumedActivity|topResumedActivity)[^\n]*?([A-Za-z][A-Za-z0-9_]*\.[A-Za-z0-9_.]+)/"""),
            Regex("""mCurrentFocus[^\n]*?([A-Za-z][A-Za-z0-9_]*\.[A-Za-z0-9_.]+)/"""),
            Regex("""mFocusedApp[^\n]*?([A-Za-z][A-Za-z0-9_]*\.[A-Za-z0-9_.]+)/""")
        )
        val SECURE_KEYS = setOf("refresh_rate_mode", "refresh_rate_mode_cover")
        val RATE_KEYS = setOf("min_refresh_rate", "peak_refresh_rate")
        val SECURE_RATE_KEYS = setOf("miui_refresh_rate", "user_refresh_rate")
        val GLOBAL_KEYS = setOf(
            "pms_settings_refresh_rate_enabled",
            "pms_settings_refresh_rate_cover_enabled",
            "psm_refresh_rate_tag",
            "psm_refresh_rate_cover_tag",
            "restricted_device_performance"
        )
    }
}
