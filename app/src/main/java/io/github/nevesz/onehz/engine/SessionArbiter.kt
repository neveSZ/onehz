package io.github.nevesz.onehz.engine

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import io.github.nevesz.onehz.core.DisplayProfile
import io.github.nevesz.onehz.core.DisplayProfileResolver
import io.github.nevesz.onehz.core.DisplayRates
import io.github.nevesz.onehz.core.DisplayVendor
import io.github.nevesz.onehz.core.OneHzPreferences
import io.github.nevesz.onehz.core.RestoreVerifier
import io.github.nevesz.onehz.diagnostic.Diagnostics
import io.github.nevesz.onehz.shizuku.ShizukuGateway
import kotlin.math.roundToInt

/**
 * Applies the requested rate through the route that actually exists on the device.
 *
 * Samsung uses the One UI mode plus the System peak/min pair. HyperOS uses a single Secure
 * cap (`miui_refresh_rate`, or `user_refresh_rate` on HyperOS 1). Anything else is blocked
 * before a single write. There is no generic/AOSP fallback by design.
 */
object SessionArbiter {

    private enum class WriteOutcome { APPLIED, UNCHANGED, FAILED }

    private const val KEY_MODE = "refresh_rate_mode"
    private const val KEY_PEAK = "peak_refresh_rate"
    private const val KEY_MIN = "min_refresh_rate"
    private const val MODE_ADAPTIVE = 2
    private const val AUDIT_WINDOW_MS = 15_000L

    private var sessionOpen = false
    private var ecoKeysWritten = false

    private var profile: DisplayProfile? = null

    private var appliedMode: Int? = null
    private var appliedPeak: Float? = null
    private var appliedMin: Float? = null
    private var appliedCap: Int? = null
    private var lastAuditAt = 0L

    /** Drops the cache so the next apply rewrites everything after a real state change. */
    @Synchronized
    fun bumpEpoch() {
        appliedMode = null
        appliedPeak = null
        appliedMin = null
        appliedCap = null
    }

    @Synchronized
    fun apply(context: Context, request: TierRequest, screenOff: Boolean, ecoActive: Boolean) {
        if (ShizukuGateway.service == null) {
            Diagnostics.lastWrite.value = "failed: UserService unavailable"
            return
        }
        val activeProfile = profile ?: DisplayProfileResolver.detect(context).also { profile = it }
        if (!activeProfile.supported) {
            val reason = activeProfile.unsupportedReason ?: "unsupported device"
            Diagnostics.controlMethod.value = "blocked"
            Diagnostics.lastWrite.value = "blocked: $reason"
            Diagnostics.log("arbiter", "blocked: $reason")
            return
        }
        if (!sessionOpen) openSession(context, activeProfile)

        // Battery saver turned off: return Samsung's own rate-cap keys immediately.
        if (!ecoActive && ecoKeysWritten) {
            restoreEcoKeys(context)
            ecoKeysWritten = false
        }

        val outcome = when (activeProfile.vendor) {
            DisplayVendor.SAMSUNG -> applySamsung(context, request, screenOff, ecoActive)
            DisplayVendor.XIAOMI -> applyHyperOs(activeProfile, request)
            DisplayVendor.AOSP -> applyAosp(request)
            DisplayVendor.UNSUPPORTED -> WriteOutcome.FAILED
        }

        Diagnostics.requestedHz.value = request.hz
        Diagnostics.writeStatus.value = outcome.name.lowercase()
        if (outcome == WriteOutcome.APPLIED) Diagnostics.appliedHz.value = request.hz
        // RateObserver already pushes physical mode transitions via DisplayListener; avoid an
        // extra DisplayManager Binder IPC on every touch once an observed rate is known.
        val cachedObserved = Diagnostics.observedHz.value
        val observed = if (cachedObserved > 0) {
            cachedObserved
        } else {
            observedHz(context).also { if (it > 0) Diagnostics.observedHz.value = it }
        }
        val route = when (activeProfile.vendor) {
            DisplayVendor.SAMSUNG -> "secure/$KEY_MODE=2 + system peak/min"
            DisplayVendor.XIAOMI -> "secure/${activeProfile.hyperOsKey}"
            DisplayVendor.AOSP -> "system/$KEY_PEAK + system/$KEY_MIN"
            DisplayVendor.UNSUPPORTED -> "blocked"
        }
        Diagnostics.controlMethod.value = route
        val peakLabel = if (request.peakHz != null) " peak=${request.peakHz}" else ""
        val observedLabel = if (observed > 0) "$observed Hz" else "?"
        Diagnostics.lastWrite.value = when (outcome) {
            WriteOutcome.APPLIED ->
                "$route · ${request.hz} Hz applied$peakLabel · observed $observedLabel · ${request.source}"
            WriteOutcome.UNCHANGED ->
                "unchanged · ${request.hz} Hz$peakLabel already set · ${request.source}"
            WriteOutcome.FAILED ->
                "failed · ${request.hz} Hz$peakLabel not applied · ${request.source}"
        }
        if (outcome != WriteOutcome.UNCHANGED) {
            Diagnostics.log(
                "arbiter",
                "${outcome.name.lowercase()} ${request.source} -> ${request.hz} Hz$peakLabel · " +
                    "screen ${if (screenOff) "off/AOD" else "on"} · obs $observed · $route"
            )
        }
    }

    private fun applySamsung(
        context: Context,
        request: TierRequest,
        screenOff: Boolean,
        ecoActive: Boolean
    ): WriteOutcome {
        val peak = (request.peakHz ?: request.hz).toFloat()
        var wrote = false
        var failed = false

        if (appliedMode != MODE_ADAPTIVE) {
            if (ShizukuGateway.writeMode(KEY_MODE, MODE_ADAPTIVE)) {
                appliedMode = MODE_ADAPTIVE
                wrote = true
            } else {
                failed = true
            }
        }
        if (appliedPeak != peak) {
            if (ShizukuGateway.writeSystemRate(KEY_PEAK, peak)) {
                appliedPeak = peak
                wrote = true
            } else {
                failed = true
            }
        }
        if (appliedMin != peak) {
            if (ShizukuGateway.writeSystemRate(KEY_MIN, peak)) {
                appliedMin = peak
                wrote = true
            } else {
                failed = true
            }
        }

        // Cold path: disable Samsung's own ECO rate limit, after the rate is already applied.
        if (!screenOff && ecoActive) writeEcoKeysOnce(context)
        return when {
            failed -> WriteOutcome.FAILED
            wrote -> WriteOutcome.APPLIED
            else -> WriteOutcome.UNCHANGED
        }
    }

    private fun applyHyperOs(
        activeProfile: DisplayProfile,
        request: TierRequest
    ): WriteOutcome {
        val key = activeProfile.hyperOsKey ?: return WriteOutcome.FAILED
        if (appliedCap == request.hz) return WriteOutcome.UNCHANGED
        if (!ShizukuGateway.writeSecureSetting(key, request.hz.toString())) {
            return WriteOutcome.FAILED
        }
        appliedCap = request.hz
        return WriteOutcome.APPLIED
    }

    private fun applyAosp(request: TierRequest): WriteOutcome {
        val peak = (request.peakHz ?: request.hz).toFloat()
        var wrote = false
        var failed = false
        if (appliedPeak != peak) {
            if (ShizukuGateway.writeSystemRate(KEY_PEAK, peak)) {
                appliedPeak = peak
                wrote = true
            } else {
                failed = true
            }
        }
        if (appliedMin != peak) {
            if (ShizukuGateway.writeSystemRate(KEY_MIN, peak)) {
                appliedMin = peak
                wrote = true
            } else {
                failed = true
            }
        }
        return when {
            failed -> WriteOutcome.FAILED
            wrote -> WriteOutcome.APPLIED
            else -> WriteOutcome.UNCHANGED
        }
    }

    /** Samsung global settings that cap the refresh rate while battery saver is active. */
    private val SAMSUNG_ECO_KEYS = listOf(
        "pms_settings_refresh_rate_enabled",
        "pms_settings_refresh_rate_cover_enabled",
        "psm_refresh_rate_tag",
        "psm_refresh_rate_cover_tag"
    )

    /** Called when the privileged service reconnects: the remote state is unknown. */
    @Synchronized
    fun invalidate() {
        sessionOpen = false
        ecoKeysWritten = false
        lastAuditAt = 0L
        bumpEpoch()
    }

    @Synchronized
    fun release(context: Context?) {
        if (!sessionOpen) return
        if (ShizukuGateway.service == null) {
            // Cannot restore now; keep the pending values for the next connection.
            sessionOpen = false
            ecoKeysWritten = false
            lastAuditAt = 0L
            bumpEpoch()
            return
        }
        val activeProfile = context?.let { DisplayProfileResolver.detect(it) } ?: profile
        val restored = when (activeProfile?.vendor) {
            DisplayVendor.XIAOMI ->
                ShizukuGateway.restoreCapturedSettings() ||
                    context?.let { restoreRateBackup(it, activeProfile) } == true
            DisplayVendor.SAMSUNG -> restoreSamsungDefaults()
            DisplayVendor.AOSP ->
                ShizukuGateway.restoreCapturedSettings() ||
                    context?.let { restoreAospBackup(it) } == true
            else -> false
        }
        val ecoRestored = if (context != null && activeProfile?.supportsSamsungEcoKeys == true) {
            restoreEcoKeys(context)
        } else {
            true
        }
        sessionOpen = false
        ecoKeysWritten = false
        lastAuditAt = 0L
        bumpEpoch()
        if (!restored || !ecoRestored) {
            Diagnostics.log(
                "arbiter",
                "session closed with restore pending; rateRestored=$restored ecoRestored=$ecoRestored"
            )
            return
        }
        context?.let {
            OneHzPreferences.clearSessionPending(it)
            OneHzPreferences.setRateBackup(it, emptyMap())
        }
        Diagnostics.log(
            "arbiter",
            "session closed; ${activeProfile?.label ?: "display"} default restored and verified"
        )
    }

    /**
     * Restores values left behind by a previous session that ended without a clean release
     * (process death, app update). Called on every fresh service connection.
     */
    @Synchronized
    fun restorePending(context: Context) {
        val hasPending = OneHzPreferences.hasPendingSession(context)
        val hasEcoBackup = OneHzPreferences.ecoGlobalBackup(context).isNotEmpty()
        val hasRateBackup = OneHzPreferences.hasRateBackup(context)
        if (!hasPending && !hasEcoBackup && !hasRateBackup) return
        if (ShizukuGateway.service == null) return

        val activeProfile = DisplayProfileResolver.detect(context)
        profile = activeProfile
        if (!activeProfile.supported) {
            Diagnostics.log(
                "arbiter",
                "pending restore kept: ${activeProfile.unsupportedReason ?: "unsupported device"}"
            )
            return
        }
        val restored = when (activeProfile.vendor) {
            DisplayVendor.XIAOMI ->
                ShizukuGateway.restoreCapturedSettings() || restoreRateBackup(context, activeProfile)
            DisplayVendor.SAMSUNG -> restoreSamsungDefaults()
            DisplayVendor.AOSP ->
                ShizukuGateway.restoreCapturedSettings() || restoreAospBackup(context)
            DisplayVendor.UNSUPPORTED -> false
        }
        val ecoRestored = if (activeProfile.supportsSamsungEcoKeys) {
            restoreEcoKeys(context)
        } else {
            true
        }
        if (!restored || !ecoRestored) {
            Diagnostics.log(
                "arbiter",
                "previous restore incomplete; rateRestored=$restored ecoRestored=$ecoRestored"
            )
            return
        }
        OneHzPreferences.clearSessionPending(context)
        OneHzPreferences.setRateBackup(context, emptyMap())
        bumpEpoch()
        Diagnostics.log("arbiter", "previous session restored and verified (${activeProfile.label})")
    }

    /**
     * Cheap self-healing check: if something else changed the active route, drop the cache so
     * the next apply rewrites it. Costs a few reads and only runs on resume.
     */
    @Synchronized
    fun audit() {
        if (!sessionOpen || ShizukuGateway.service == null) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastAuditAt < AUDIT_WINDOW_MS) return
        lastAuditAt = now
        val activeProfile = profile ?: return
        if (!activeProfile.supported) return
        val mismatch = when (activeProfile.vendor) {
            DisplayVendor.XIAOMI -> {
                val key = activeProfile.hyperOsKey ?: return
                val cap = ShizukuGateway.readSecureSetting(key)?.toIntOrNull()
                appliedCap != null && cap != appliedCap
            }

            DisplayVendor.SAMSUNG -> {
                val mode = ShizukuGateway.readMode(KEY_MODE)
                val peak = ShizukuGateway.readSystemRate(KEY_PEAK)?.toFloatOrNull()
                val min = ShizukuGateway.readSystemRate(KEY_MIN)?.toFloatOrNull()
                (appliedMode != null && mode != appliedMode) ||
                    (appliedPeak != null && peak != appliedPeak) ||
                    (appliedMin != null && min != appliedMin)
            }

            DisplayVendor.AOSP -> {
                val peak = ShizukuGateway.readSystemRate(KEY_PEAK)?.toFloatOrNull()
                val min = ShizukuGateway.readSystemRate(KEY_MIN)?.toFloatOrNull()
                (appliedPeak != null && peak != appliedPeak) ||
                    (appliedMin != null && min != appliedMin)
            }

            DisplayVendor.UNSUPPORTED -> false
        }
        if (mismatch) {
            Diagnostics.externalChange.value = true
            Diagnostics.log("arbiter", "external settings detected; reapplying")
            bumpEpoch()
        }
    }

    private fun openSession(context: Context, activeProfile: DisplayProfile) {
        sessionOpen = true
        bumpEpoch()
        if (activeProfile.vendor == DisplayVendor.XIAOMI) {
            val key = activeProfile.hyperOsKey
            if (key != null) {
                val current = ShizukuGateway.readSecureSetting(key) ?: ""
                OneHzPreferences.setRateBackup(context, mapOf(key to current))
            }
        } else if (activeProfile.vendor == DisplayVendor.AOSP) {
            val backup = mutableMapOf<String, String>()
            for (key in listOf(KEY_PEAK, KEY_MIN)) {
                backup["system/$key"] = ShizukuGateway.readSystemRate(key).orEmpty()
            }
            OneHzPreferences.setRateBackup(context, backup)
        }
        OneHzPreferences.markSessionPending(context)
        Diagnostics.log("arbiter", "session opened (${activeProfile.label})")
    }

    /**
     * Returns the Samsung display to the stock adaptive range instead of replaying captured
     * values, which could be our own AOD state and would pin the screen at a low rate.
     */
    private fun restoreSamsungDefaults(): Boolean {
        val modeOk = ShizukuGateway.writeMode(KEY_MODE, MODE_ADAPTIVE) &&
            ShizukuGateway.readMode(KEY_MODE) == MODE_ADAPTIVE
        val peakOk = ShizukuGateway.deleteSystemRate(KEY_PEAK) &&
            ShizukuGateway.readSystemRate(KEY_PEAK).isNullOrEmpty()
        val minOk = ShizukuGateway.deleteSystemRate(KEY_MIN) &&
            ShizukuGateway.readSystemRate(KEY_MIN).isNullOrEmpty()
        return modeOk && peakOk && minOk
    }

    /**
     * HyperOS restore: put back the exact values captured when the session opened. If the
     * session predates the snapshot (or the key was absent), return to the panel ceiling so a
     * low cap can never be left behind.
     */
    private fun restoreRateBackup(context: Context, activeProfile: DisplayProfile): Boolean {
        val key = activeProfile.hyperOsKey ?: return false
        val backup = OneHzPreferences.rateBackup(context)
        if (backup.isNotEmpty()) {
            var restored = true
            for ((backupKey, value) in backup) {
                val written = if (value.isEmpty()) {
                    ShizukuGateway.deleteSecureSetting(backupKey)
                } else {
                    ShizukuGateway.writeSecureSetting(backupKey, value)
                }
                val observed = ShizukuGateway.readSecureSetting(backupKey)
                if (!written || !RestoreVerifier.matches(value, observed)) restored = false
            }
            if (restored) {
                Diagnostics.log("arbiter", "HyperOS rate snapshot restored and verified")
            } else {
                Diagnostics.log("arbiter", "HyperOS rate restore pending")
            }
            return restored
        }
        val ceiling = DisplayRates.main(context).maxOrNull() ?: 120
        val written = ShizukuGateway.writeSecureSetting(key, ceiling.toString())
        val observed = ShizukuGateway.readSecureSetting(key)
        val restored = written && RestoreVerifier.matches(ceiling.toString(), observed)
        if (restored) {
            Diagnostics.log("arbiter", "HyperOS rate returned to panel ceiling $ceiling Hz")
        } else {
            Diagnostics.log("arbiter", "HyperOS rate ceiling restore pending")
        }
        return restored
    }

    private fun restoreAospBackup(context: Context): Boolean {
        val backup = OneHzPreferences.rateBackup(context)
        var restored = true
        val keys = if (backup.isEmpty()) listOf(KEY_PEAK, KEY_MIN) else backup.keys.toList()
        for (storedKey in keys) {
            val key = storedKey.removePrefix("system/")
            if (key !in setOf(KEY_PEAK, KEY_MIN)) continue
            val expected = backup[storedKey].orEmpty()
            val written = if (expected.isEmpty()) {
                ShizukuGateway.deleteSystemRate(key)
            } else {
                val value = expected.toFloatOrNull()
                value != null && ShizukuGateway.writeSystemRate(key, value)
            }
            val observed = ShizukuGateway.readSystemRate(key).orEmpty()
            if (!written || !RestoreVerifier.matches(expected, observed)) restored = false
        }
        if (restored) {
            Diagnostics.log("arbiter", "AOSP peak/min restored and verified")
        } else {
            Diagnostics.log("arbiter", "AOSP peak/min restore pending")
        }
        return restored
    }

    private fun writeEcoKeysOnce(context: Context) {
        if (ecoKeysWritten) return
        if (OneHzPreferences.ecoGlobalBackup(context).isEmpty()) {
            val backup = mutableMapOf<String, String>()
            for (key in SAMSUNG_ECO_KEYS) {
                val current = ShizukuGateway.readGlobalString(key)
                if (current.isNotEmpty() && current != "0") backup[key] = current
            }
            // Persist the snapshot before changing anything so a crash cannot lose it.
            OneHzPreferences.setEcoGlobalBackup(context, backup)
            for (key in backup.keys) {
                ShizukuGateway.writeGlobalString(key, "0")
            }
        }
        ecoKeysWritten = true
    }

    /**
     * Restores the Samsung keys changed by [writeEcoKeysOnce]. Keep the backup when any write
     * fails so the next connection can retry instead of leaving the system modified.
     */
    private fun restoreEcoKeys(context: Context): Boolean {
        val backup = OneHzPreferences.ecoGlobalBackup(context)
        if (backup.isEmpty()) return true
        var restored = true
        for ((key, value) in backup) {
            val written = ShizukuGateway.writeGlobalString(key, value)
            val observed = ShizukuGateway.readGlobalString(key)
            if (!written || !RestoreVerifier.matches(value, observed)) restored = false
        }
        if (restored) {
            OneHzPreferences.setEcoGlobalBackup(context, emptyMap())
            Diagnostics.log("arbiter", "Samsung ECO settings restored and verified")
        } else {
            Diagnostics.log("arbiter", "Samsung ECO settings restore pending")
        }
        return restored
    }

    private fun observedHz(context: Context): Int = try {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        dm.getDisplay(Display.DEFAULT_DISPLAY).refreshRate.roundToInt()
    } catch (t: Throwable) {
        -1
    }
}
