package io.github.nevesz.onehz.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import io.github.nevesz.onehz.BuildConfig
import io.github.nevesz.onehz.core.AospRoute
import io.github.nevesz.onehz.core.DisplayProfileResolver
import io.github.nevesz.onehz.core.DisplayRates
import io.github.nevesz.onehz.core.PipSignals
import io.github.nevesz.onehz.core.VideoConfig
import io.github.nevesz.onehz.core.VideoSignals
import io.github.nevesz.onehz.diagnostic.Diagnostics
import io.github.nevesz.onehz.diagnostic.InputMonitorState
import io.github.nevesz.onehz.engine.OneHzEngine
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import rikka.shizuku.Shizuku

enum class ShizukuState { NOT_RUNNING, PERMISSION_REQUIRED, READY, SERVICE_UNAVAILABLE }

/**
 * Single entry point to Shizuku. The privileged UserService is the only place that performs
 * elevated operations; if Shizuku is lost the app fails closed.
 */
object ShizukuGateway {

    const val PERMISSION_REQUEST_CODE = 42_002
    private const val TAG = "Shizuku"
    private const val SERVICE_TAG = "onehz_privileged_service"
    private const val PROCESS_SUFFIX = "onehz_core"
    private const val API_REVISION = 20
    private const val TOUCH_ACTION_DOWN = 0
    private const val TOUCH_ACTION_UP = 1
    private const val TOUCH_ACTION_STOPPED = 2
    private const val REDISCOVERY_FIRST_MS = 5_000L
    private const val REDISCOVERY_SECOND_MS = 15_000L
    private const val REDISCOVERY_REST_MS = 30_000L
    private const val BIND_COOLDOWN_MS = 5_000L

    val state = MutableStateFlow(ShizukuState.NOT_RUNNING)

    /**
     * Incremented whenever the privileged display-route probe changes the cached vendor,
     * rates or eligibility. UI reads this to recompute [io.github.nevesz.onehz.core.DisplayGate]
     * instead of keeping a stale result from before Shizuku connected.
     */
    val displayRouteVersion = MutableStateFlow(0)

    @Volatile
    var service: IOneHzService? = null
        private set

    /** True while the privileged service is reporting task-stack changes. */
    @Volatile
    var foregroundMonitorActive = false
        private set

    /** True while the privileged service is reporting media playback changes. */
    @Volatile
    var playbackMonitorActive = false
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "OneHzShizuku").apply { isDaemon = true } }
    private var initialized = false
    private var destroyed = false
    private var binding = false
    private var lastBindAttempt = 0L
    private var rebindAttempt = 0
    private var rebindPending = false
    private val clientBinder = android.os.Binder()

    /** Devices that passed [TouchDeviceSelector] and are being monitored. */
    @Volatile
    private var cachedDevices: List<TouchDevice> = emptyList()

    /** Paths currently reporting at least one finger down; refreshed from Binder threads. */
    private val downDevices: MutableSet<String> =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())

    @Volatile
    private var monitoringRequested = false

    private var rediscoveryPending = false

    @Volatile
    private var rediscoveryAttempt = 0

    private var onReady: (() -> Unit)? = null
    private var onUnavailable: (() -> Unit)? = null

    private val touchCallback = object : ITouchCallback.Stub() {
        override fun onTouch(devicePath: String?, action: Int, activePointers: Int) {
            val path = devicePath ?: return
            if (action == TOUCH_ACTION_STOPPED) {
                // The remote getevent died (device removed/renamed). Re-discover instead of
                // trusting the cached path forever.
                if (monitoringRequested) {
                    cachedDevices = emptyList()
                    Diagnostics.log("touch", "monitor stopped ($path); rediscovering")
                    scheduleRediscovery()
                }
                return
            }
            Diagnostics.lastTouchAt.value = timeNow()
            val (wasTouching, touching) = synchronized(downDevices) {
                val before = downDevices.isNotEmpty()
                if (action == TOUCH_ACTION_DOWN) downDevices.add(path) else downDevices.remove(path)
                before to downDevices.isNotEmpty()
            }
            if (touching != wasTouching) {
                Diagnostics.log(
                    "touch",
                    if (touching) "DOWN ($path · $activePointers pointer(s))" else "UP ($path)"
                )
                OneHzEngine.onTouchState(touching)
            }
        }
    }

    private val foregroundCallback = object : IForegroundCallback.Stub() {
        override fun onForegroundPackage(packageName: String?) {
            if (packageName.isNullOrBlank()) return
            OneHzEngine.setForegroundPackage(packageName)
        }
    }

    private val playbackCallback = object : IPlaybackCallback.Stub() {
        override fun onPlaybackSignal(uid: Int, usage: Int, contentType: Int, active: Boolean) {
            OneHzEngine.onPlaybackSignal(uid, usage, contentType, active)
        }
    }

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, OneHzUserService::class.java.name)
        )
            .tag(SERVICE_TAG)
            .daemon(false)
            .processNameSuffix(PROCESS_SUFFIX)
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE * 100 + API_REVISION)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (destroyed) {
                runCatching { Shizuku.unbindUserService(userServiceArgs, this, true) }
                return
            }
            service = IOneHzService.Stub.asInterface(binder)
            foregroundMonitorActive = false
            playbackMonitorActive = false
            binding = false
            rebindAttempt = 0
            rebindPending = false
            publishState(ShizukuState.READY)
            executor.execute {
                // Keeps the death recipient alive even when no touch monitor is running, so
                // this UserService exits with the app instead of leaking a process.
                runCatching { service?.registerClient(clientBinder) }
                val capabilities = runCatching { service?.displayCapabilities() }.getOrDefault("")
                AospRoute.evaluate(capabilities)
                DisplayProfileResolver.invalidate()
                DisplayRates.invalidate()
                displayRouteVersion.value += 1
                Diagnostics.log(TAG, "display route: ${AospRoute.detail}")
                Diagnostics.log(
                    TAG,
                    "UserService connected (version ${BuildConfig.VERSION_CODE * 100 + API_REVISION})"
                )
                onReady?.invoke()
                OneHzEngine.onServiceAvailable()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) = lost("disconnected")
        override fun onBindingDied(name: ComponentName?) = lost("binding died")
        override fun onNullBinding(name: ComponentName?) = lost("null binding")
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener {
        Diagnostics.log(TAG, "binder received")
        refresh()
    }

    private val binderDead = Shizuku.OnBinderDeadListener {
        service = null
        foregroundMonitorActive = false
        playbackMonitorActive = false
        AospRoute.reset()
        DisplayProfileResolver.invalidate()
        DisplayRates.invalidate()
        displayRouteVersion.value += 1
        publishState(ShizukuState.NOT_RUNNING)
        Diagnostics.log(TAG, "binder died")
        onUnavailable?.invoke()
        scheduleRebind()
    }

    private val permissionResult = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code != PERMISSION_REQUEST_CODE) return@OnRequestPermissionResultListener
        val granted = result == PackageManager.PERMISSION_GRANTED
        Diagnostics.log(TAG, "Shizuku permission: $granted")
        if (granted) refresh() else publishState(ShizukuState.PERMISSION_REQUIRED)
    }

    fun init(
        context: Context,
        onReady: () -> Unit,
        onUnavailable: () -> Unit
    ) {
        if (initialized) return
        initialized = true
        this.onReady = onReady
        this.onUnavailable = onUnavailable
        context.applicationContext
        runCatching {
            Shizuku.addBinderReceivedListener(binderReceived)
            Shizuku.addBinderDeadListener(binderDead)
            Shizuku.addRequestPermissionResultListener(permissionResult)
        }
        refresh()
    }

    fun refresh() {
        executor.execute {
            val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
            if (!running) {
                service = null
                foregroundMonitorActive = false
                playbackMonitorActive = false
                publishState(ShizukuState.NOT_RUNNING)
                onUnavailable?.invoke()
                scheduleRebind()
                return@execute
            }
            val granted = runCatching {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            if (!granted) {
                publishState(ShizukuState.PERMISSION_REQUIRED)
                return@execute
            }
            bind()
        }
    }

    fun requestPermission() {
        runCatching { Shizuku.requestPermission(PERMISSION_REQUEST_CODE) }
    }

    /** Opportunistic readiness check; never starts a timer or polls. */
    fun checkReadinessAsync() {
        executor.execute {
            val active = service ?: return@execute
            val ready = runCatching { active.isReady() }.getOrDefault(false)
            if (!ready) lost("service not ready")
        }
    }

    /** One binder call per interaction; no polling. */
    fun foregroundPackage(): String? =
        runCatching { service?.foregroundPackage() }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Bypasses the UserService TTL cache for policy decisions. */
    fun foregroundPackageFresh(): String? =
        runCatching { service?.foregroundPackageFresh() }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: foregroundPackage()

    /**
     * Asks the UserService to report task-stack changes. Returns false when the platform
     * blocks the hidden listener; the engine then uses the touch probe.
     */
    fun startForegroundMonitoring(): Boolean {
        val active = service ?: return false
        val started = runCatching {
            active.startForegroundMonitoring(foregroundCallback)
        }.getOrDefault(false)
        foregroundMonitorActive = started
        Diagnostics.foregroundSource.value = if (started) "listener" else "probe"
        Diagnostics.log(
            TAG,
            if (started) "foreground listener active" else "foreground listener unavailable"
        )
        return started
    }

    fun stopForegroundMonitoring() {
        if (!foregroundMonitorActive) return
        foregroundMonitorActive = false
        runCatching { service?.stopForegroundMonitoring() }
        Diagnostics.foregroundSource.value = "off"
    }

    /** Asks the UserService to report media playback changes for the video path. */
    fun startPlaybackMonitoring(): Boolean {
        val active = service ?: return false
        val started = runCatching {
            active.startPlaybackMonitoring(playbackCallback)
        }.getOrDefault(false)
        playbackMonitorActive = started
        Diagnostics.log(
            TAG,
            if (started) "playback listener active" else "playback listener unavailable"
        )
        return started
    }

    fun stopPlaybackMonitoring() {
        if (!playbackMonitorActive) return
        playbackMonitorActive = false
        runCatching { service?.stopPlaybackMonitoring() }
    }

    fun setDozeWhitelisted(packageName: String, enabled: Boolean): Boolean =
        runCatching { service?.setDozeWhitelist(packageName, enabled) == true }.getOrDefault(false)

    fun isDozeWhitelisted(packageName: String): Boolean =
        runCatching { service?.isDozeWhitelisted(packageName) == true }.getOrDefault(false)

    fun dozeWhitelist(): String =
        runCatching { service?.dozeWhitelist() }.getOrNull().orEmpty()

    fun forceIdle(deep: Boolean): Boolean =
        runCatching { service?.forceIdle(deep) == true }.getOrDefault(false)

    fun unforceIdle(): Boolean =
        runCatching { service?.unforceIdle() == true }.getOrDefault(false)

    fun idleState(): String =
        runCatching { service?.idleState() }.getOrNull().orEmpty()

    /** Package in a pinned/PiP task, or null when no PiP window exists. */
    fun pipPackage(): String? = runCatching {
        PipSignals.packageName(service?.pipPackage())
    }.getOrNull()

    fun readSystemRate(key: String): String? =
        runCatching { service?.readRefreshRateSetting(key) }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Logs privileged write failures instead of swallowing them. */
    private fun writeGuard(operation: String, block: () -> Boolean): Boolean =
        runCatching(block)
            .onFailure {
                Log.w(TAG, "$operation failed: ${it.javaClass.simpleName}: ${it.message}")
            }
            .getOrDefault(false)

    fun writeSystemRate(key: String, value: Float): Boolean =
        writeGuard("writeRefreshRateSetting($key)") {
            service?.writeRefreshRateSetting(key, value.toString()) == true
        }

    fun deleteSystemRate(key: String): Boolean =
        writeGuard("deleteRefreshRateSetting($key)") {
            service?.deleteRefreshRateSetting(key) == true
        }

    fun readSecureSetting(key: String): String? =
        runCatching { service?.readSecureSetting(key) }.getOrNull()?.takeIf { it.isNotBlank() }

    fun writeSecureSetting(key: String, value: String): Boolean =
        writeGuard("writeSecureSetting($key)") {
            service?.writeSecureSetting(key, value) == true
        }

    fun deleteSecureSetting(key: String): Boolean =
        writeGuard("deleteSecureSetting($key)") {
            service?.deleteSecureSetting(key) == true
        }

    fun writeMode(key: String, mode: Int): Boolean =
        writeGuard("writeSecureMode($key)") {
            service?.writeSecureMode(key, mode) == true
        }

    fun readGlobalString(key: String): String =
        runCatching { service?.readGlobalString(key) }.getOrNull().orEmpty()

    fun writeGlobalString(key: String, value: String): Boolean =
        writeGuard("writeGlobalString($key)") {
            service?.writeGlobalString(key, value) == true
        }

    fun readMode(key: String): Int =
        runCatching { service?.readSecureMode(key) }.getOrNull() ?: -1

    fun verifySettings(): String =
        runCatching { service?.verifySettings() }.getOrNull() ?: "service unavailable"

    fun restoreCapturedSettings(): Boolean =
        writeGuard("restoreCapturedSettings") {
            service?.restoreCapturedSettings() == true
        }

    fun serviceStats(): String =
        runCatching { service?.serviceStats() }.getOrNull() ?: "—"

    /** One binder call that resolves the foreground and applies the user's video rules. */
    fun videoPlayback(config: VideoConfig = VideoConfig.DEFAULT): VideoSignals.Verdict {
        // A service kept alive from a previous app version does not know the new call;
        // falling back to the default rules keeps video mode working during the upgrade.
        val configured = runCatching {
            service?.videoPlaybackWithConfig(config.encode())
        }.getOrNull()
        if (configured != null) return VideoSignals.Verdict.decode(configured)
        return VideoSignals.Verdict.decode(runCatching { service?.videoPlayback() }.getOrNull())
    }

    fun writeAodBrightness(value: Int): Boolean =
        writeGuard("writeAodBrightness") {
            service?.writeAodBrightness(value) == true
        }

    fun clearAodBrightness(): Boolean =
        writeGuard("clearAodBrightness") {
            service?.clearAodBrightness() == true
        }

    fun readAodBrightness(): Int =
        runCatching { service?.readAodBrightness() }.getOrNull() ?: -1

    /** Stops every raw input monitor so the device can idle during AOD. */
    fun stopTouchMonitoring() {
        monitoringRequested = false
        synchronized(downDevices) { downDevices.clear() }
        executor.execute {
            runCatching { service?.stopTouchMonitoring() }
            Diagnostics.inputState.value = InputMonitorState.STOPPED
            Diagnostics.log(TAG, "touch monitor stopped")
        }
    }

    /** Drops the cached device list and re-runs discovery + monitoring. */
    fun restartInputMonitoring() {
        monitoringRequested = true
        executor.execute {
            cachedDevices = emptyList()
            synchronized(downDevices) { downDevices.clear() }
            rediscoveryAttempt = 0
            val s = service ?: run {
                Diagnostics.inputState.value = InputMonitorState.NO_SERVICE
                return@execute
            }
            runCatching { s.stopTouchMonitoring() }
            startInputMonitoring()
        }
    }

    /** Starts monitoring only; safe to call on every resume (the service ignores duplicates). */
    fun ensureInputMonitoring() {
        monitoringRequested = true
        executor.execute { startInputMonitoring() }
    }

    private fun bind() {
        val now = SystemClock.elapsedRealtime()
        if (destroyed || binding || service != null || now - lastBindAttempt < BIND_COOLDOWN_MS) return
        lastBindAttempt = now
        binding = true
        publishState(ShizukuState.SERVICE_UNAVAILABLE)
        runCatching { Shizuku.bindUserService(userServiceArgs, connection) }
            .onFailure {
                binding = false
                Diagnostics.log(TAG, "bind falhou: ${it.message}")
                scheduleRebind()
            }
    }

    private fun lost(reason: String) {
        service = null
        foregroundMonitorActive = false
        playbackMonitorActive = false
        binding = false
        AospRoute.reset()
        DisplayProfileResolver.invalidate()
        DisplayRates.invalidate()
        displayRouteVersion.value += 1
        publishState(ShizukuState.SERVICE_UNAVAILABLE)
        Diagnostics.log(TAG, "UserService $reason")
        onUnavailable?.invoke()
        scheduleRebind()
    }

    private fun scheduleRebind() {
        if (destroyed || rebindPending) return
        rebindPending = true
        val delay = when (rebindAttempt) {
            0 -> 5_000L
            1 -> 15_000L
            2 -> 30_000L
            else -> 60_000L
        }
        rebindAttempt++
        mainHandler.postDelayed({
            rebindPending = false
            refresh()
        }, delay)
    }

    private fun startInputMonitoring() {
        val s = service ?: run {
            Diagnostics.inputState.value = InputMonitorState.NO_SERVICE
            return
        }

        // Reuse the accepted devices; getevent -lp only runs again after a failure or reset.
        if (cachedDevices.isNotEmpty() && startMonitoring(s, cachedDevices)) return
        cachedDevices = emptyList()

        val listing = runCatching { s.listInputDevices() }.getOrElse {
            Diagnostics.inputState.value = InputMonitorState.LIST_FAILED
            Diagnostics.log(TAG, "listInputDevices failed: ${it.message}")
            scheduleRediscovery()
            return
        }.orEmpty()

        if (listing.isBlank()) {
            Diagnostics.inputState.value = InputMonitorState.EMPTY_LIST
            Diagnostics.log(TAG, "empty device list")
            scheduleRediscovery()
            return
        }

        // Optional enrichment: displayId per device. Discovery still works without it.
        val dump = runCatching { s.dumpInputState() }.getOrDefault("")
        val displayByName = TouchDeviceSelector.parseDisplayIds(dump)

        val candidates = TouchDeviceSelector.parse(listing, displayByName)
        Diagnostics.log(TAG, "candidates: " + TouchDeviceSelector.describe(candidates))
        Diagnostics.inputCandidates.value = candidates.map { candidate ->
            "${if (candidate.accepted) "OK" else "REJ"} ${candidate.device.path} · " +
                "${candidate.device.name} · ${candidate.reason}"
        }

        val selected = candidates.filter { it.accepted }.map { it.device }
        if (selected.isEmpty()) {
            Diagnostics.inputState.value = InputMonitorState.NO_TOUCHSCREEN
            Diagnostics.log(TAG, "no touchscreen accepted; fail-closed")
            scheduleRediscovery()
            return
        }

        cachedDevices = selected
        startMonitoring(s, selected)
    }

    private fun startMonitoring(s: IOneHzService, devices: List<TouchDevice>): Boolean =
        runCatching {
            s.startTouchMonitoring(devices.map { it.path }.toTypedArray(), touchCallback)
        }
            .onSuccess {
                Diagnostics.inputDevice.value = devices.joinToString("\n") { it.label }
                Diagnostics.inputState.value = InputMonitorState.ACTIVE
                rediscoveryAttempt = 0
                Diagnostics.log(
                    TAG,
                    "monitoring " + devices.joinToString { "${it.path} (${it.name})" }
                )
            }
            .onFailure {
                Diagnostics.inputState.value = InputMonitorState.START_FAILED
                Diagnostics.log(TAG, "startTouchMonitoring failed: ${it.message}")
                scheduleRediscovery()
            }
            .isSuccess

    /**
     * Discovery failed or returned nothing: retry with backoff while monitoring is still
     * wanted. A screen-off stop clears [monitoringRequested], so retries never keep the device
     * awake during AOD.
     */
    private fun scheduleRediscovery() {
        synchronized(this) {
            if (destroyed || rediscoveryPending || !monitoringRequested) return
            rediscoveryPending = true
        }
        val delay = when (rediscoveryAttempt) {
            0 -> REDISCOVERY_FIRST_MS
            1 -> REDISCOVERY_SECOND_MS
            else -> REDISCOVERY_REST_MS
        }
        rediscoveryAttempt++
        mainHandler.postDelayed({
            synchronized(this) { rediscoveryPending = false }
            if (!destroyed && monitoringRequested) executor.execute { startInputMonitoring() }
        }, delay)
    }

    private val timeFormat = ThreadLocal.withInitial {
        java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.getDefault())
    }

    private fun timeNow(): String = timeFormat.get()!!.format(java.util.Date())

    private fun publishState(newState: ShizukuState) {
        if (state.value != newState) {
            state.value = newState
            Diagnostics.shizukuState.value = when (newState) {
                ShizukuState.NOT_RUNNING -> "Shizuku not running"
                ShizukuState.PERMISSION_REQUIRED -> "Shizuku permission required"
                ShizukuState.READY -> "Ready"
                ShizukuState.SERVICE_UNAVAILABLE -> "Privileged service unavailable"
            }
            Diagnostics.log(TAG, "state=${newState.name}")
        }
    }

    fun destroy() {
        destroyed = true
        monitoringRequested = false
        stopForegroundMonitoring()
        stopPlaybackMonitoring()
        synchronized(downDevices) { downDevices.clear() }
        cachedDevices = emptyList()
        service?.let { runCatching { it.destroy() } }
        runCatching { Shizuku.unbindUserService(userServiceArgs, connection, true) }
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceived)
            Shizuku.removeBinderDeadListener(binderDead)
            Shizuku.removeRequestPermissionResultListener(permissionResult)
        }
        service = null
    }
}
