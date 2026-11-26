package io.github.nevesz.onehz.core.backup

import android.content.Context
import android.net.Uri
import io.github.nevesz.onehz.BuildConfig
import io.github.nevesz.onehz.core.ActivationRules
import io.github.nevesz.onehz.core.ActivationRulesStore
import io.github.nevesz.onehz.core.OneHzPreferences
import io.github.nevesz.onehz.core.SleepPreferences
import io.github.nevesz.onehz.core.profile.DeviceProfile
import io.github.nevesz.onehz.core.profile.ProfileCodec
import io.github.nevesz.onehz.core.profile.ProfileDefaults
import io.github.nevesz.onehz.core.profile.ProfileKind
import io.github.nevesz.onehz.core.profile.ProfileState
import io.github.nevesz.onehz.core.profile.ProfileStore
import java.io.ByteArrayOutputStream

data class ImportResult(
    val success: Boolean,
    val profiles: Int = 0,
    val assignments: Int = 0,
    val adapted: Int = 0,
    val missingAssignments: Int = 0,
    val sleepIncluded: Boolean = false,
    val error: String? = null
)

/**
 * Manual configuration backup. Files are plain JSON and are written through SAF, so the
 * app does not need storage permissions and never touches the network.
 */
object BackupManager {

    const val MAX_BYTES = 256 * 1024

    fun export(context: Context, uri: Uri, panelRates: List<Int>): Boolean {
        val state = ProfileStore.state(context, panelRates)
        val sleepWindow = SleepPreferences.window(context)
        // The Doze whitelist is system state managed through Shizuku; it is not exported.
        val data = BackupData(
            state = state,
            enabled = OneHzPreferences.isEnabled(context),
            aodMasterEnabled = OneHzPreferences.aodMasterEnabled(context),
            aodRateEnabled = OneHzPreferences.aodRateEnabled(context),
            aodBrightnessEnabled = OneHzPreferences.aodBrightnessEnabled(context),
            aodBrightnessPct = OneHzPreferences.aodBrightnessPct(context),
            aodBrightnessMinPct = OneHzPreferences.aodBrightnessMinPct(context),
            aodBrightnessMaxPct = OneHzPreferences.aodBrightnessMaxPct(context),
            aodScheduleEnabled = OneHzPreferences.aodScheduleEnabled(context),
            aodScheduleStartMinute = OneHzPreferences.aodScheduleStart(context),
            aodScheduleEndMinute = OneHzPreferences.aodScheduleEnd(context),
            aodSchedulePct = OneHzPreferences.aodSchedulePct(context),
            forcedVideoPackages = OneHzPreferences.forcedVideoPackages(context),
            rules = ActivationRulesStore.get(context),
            sleep = SleepBackup(
                enabled = SleepPreferences.enabled(context),
                deep = SleepPreferences.deep(context),
                dozeWhileCharging = SleepPreferences.dozeWhileCharging(context),
                dozeWithMusic = SleepPreferences.dozeWithMusic(context),
                windowEnabled = SleepPreferences.windowEnabled(context),
                windowStartMinute = sleepWindow.startMinute,
                windowEndMinute = sleepWindow.endMinute
            ),
            appVersion = BuildConfig.VERSION_NAME,
            deviceRates = ProfileStore.rates(context)
        )
        val json = BackupCodec.encode(data)
        return runCatching {
            context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                output.write(json.toByteArray(Charsets.UTF_8))
                output.flush()
                true
            } ?: false
        }.getOrDefault(false)
    }

    fun import(context: Context, uri: Uri, panelRates: List<Int>): ImportResult {
        val raw = readLimited(context, uri)
            ?: return ImportResult(false, error = "file-too-large-or-unreadable")
        val data = BackupCodec.decode(raw)
            ?: return ImportResult(false, error = "invalid-backup")
        val rates = ProfileDefaults.normalizedRates(panelRates)
        val defaults = ProfileDefaults.forRates(rates).associateBy { it.kind }
        val snapshot = snapshotCurrent(context, panelRates)
        var adapted = 0

        val profiles = mutableListOf<DeviceProfile>()
        val seenIds = mutableSetOf<String>()
        data.state.profiles.forEach { imported ->
            val profile = if (imported.isBuiltIn && !imported.customized) {
                defaults[imported.kind] ?: imported
            } else {
                val frequency = ProfileCodec.adaptFrequency(imported.frequency, rates)
                if (frequency != imported.frequency) adapted++
                imported.copy(
                    id = if (imported.isBuiltIn) imported.kind.canonicalId else imported.id,
                    name = if (imported.isBuiltIn) null else imported.name,
                    frequency = frequency,
                    video = imported.video.copy(
                        minHz = ProfileDefaults.nearestRate(imported.video.minHz, rates)
                    )
                )
            }
            if (profile.id in seenIds) return@forEach
            seenIds += profile.id
            profiles += profile
        }
        ProfileKind.entries
            .filter { it != ProfileKind.CUSTOM }
            .forEach { kind ->
                if (profiles.none { it.kind == kind }) {
                    defaults[kind]?.let { profiles += it }
                }
            }

        val validIds = profiles.mapTo(mutableSetOf()) { it.id }
        val fallbackId = profiles.firstOrNull { it.kind == ProfileKind.BALANCED }?.id
            ?: profiles.first().id
        var missingAssignments = 0
        val assignments = data.state.assignments.map { assignment ->
            if (assignment.profileId in validIds) {
                assignment
            } else {
                missingAssignments++
                assignment.copy(target = io.github.nevesz.onehz.core.profile.AppTarget.Profile(fallbackId))
            }
        }
        val active = data.state.activeProfileId.takeIf { it in validIds } ?: fallbackId
        val state = ProfileState(
            profiles = profiles,
            activeProfileId = active,
            assignments = assignments.distinctBy { it.packageName },
            autoEconomyOnBatterySaver = data.state.autoEconomyOnBatterySaver
        )
        try {
            ProfileStore.save(context, state)

            data.rules?.let { rules ->
                ActivationRulesStore.set(
                    context,
                    rules.copy(
                        lowBatteryProfileId = rules.lowBatteryProfileId?.takeIf { it in validIds },
                        chargingProfileId = rules.chargingProfileId?.takeIf { it in validIds },
                        windowProfileId = rules.windowProfileId?.takeIf { it in validIds }
                    )
                )
            }

            OneHzPreferences.setEnabled(context, data.enabled)
            OneHzPreferences.setAodSettings(
                context,
                master = data.aodMasterEnabled,
                rate = data.aodRateEnabled,
                brightness = data.aodBrightnessEnabled
            )
            OneHzPreferences.setAodBrightnessPct(context, data.aodBrightnessPct)
            OneHzPreferences.setAodBrightnessBand(
                context,
                data.aodBrightnessMinPct,
                data.aodBrightnessMaxPct
            )
            OneHzPreferences.setAodScheduleEnabled(context, data.aodScheduleEnabled)
            OneHzPreferences.setAodScheduleWindow(
                context,
                data.aodScheduleStartMinute,
                data.aodScheduleEndMinute
            )
            OneHzPreferences.setAodSchedulePct(context, data.aodSchedulePct)
            OneHzPreferences.setForcedVideoPackages(context, data.forcedVideoPackages)
            data.sleep?.let { sleep ->
                SleepPreferences.setEnabled(context, sleep.enabled)
                SleepPreferences.setDeep(context, sleep.deep)
                SleepPreferences.setDozeWhileCharging(context, sleep.dozeWhileCharging)
                SleepPreferences.setDozeWithMusic(context, sleep.dozeWithMusic)
                SleepPreferences.setWindowEnabled(context, sleep.windowEnabled)
                SleepPreferences.setWindow(
                    context,
                    sleep.windowStartMinute,
                    sleep.windowEndMinute
                )
            }
        } catch (t: Throwable) {
            restoreSnapshot(context, snapshot)
            return ImportResult(false, error = "import-failed")
        }

        return ImportResult(
            success = true,
            profiles = profiles.size,
            assignments = assignments.size,
            adapted = adapted,
            missingAssignments = missingAssignments,
            sleepIncluded = data.sleep != null
        )
    }

    private data class CurrentSnapshot(
        val state: io.github.nevesz.onehz.core.profile.ProfileState,
        val rules: ActivationRules,
        val enabled: Boolean,
        val aodMasterEnabled: Boolean,
        val aodRateEnabled: Boolean,
        val aodBrightnessEnabled: Boolean,
        val aodBrightnessPct: Int,
        val aodBrightnessMinPct: Int,
        val aodBrightnessMaxPct: Int,
        val aodScheduleEnabled: Boolean,
        val aodScheduleStartMinute: Int,
        val aodScheduleEndMinute: Int,
        val aodSchedulePct: Int,
        val forcedVideoPackages: Set<String>,
        val sleep: SleepBackup
    )

    private fun snapshotCurrent(context: Context, panelRates: List<Int>): CurrentSnapshot =
        CurrentSnapshot(
            state = ProfileStore.state(context, panelRates),
            rules = ActivationRulesStore.get(context),
            enabled = OneHzPreferences.isEnabled(context),
            aodMasterEnabled = OneHzPreferences.aodMasterEnabled(context),
            aodRateEnabled = OneHzPreferences.aodRateEnabled(context),
            aodBrightnessEnabled = OneHzPreferences.aodBrightnessEnabled(context),
            aodBrightnessPct = OneHzPreferences.aodBrightnessPct(context),
            aodBrightnessMinPct = OneHzPreferences.aodBrightnessMinPct(context),
            aodBrightnessMaxPct = OneHzPreferences.aodBrightnessMaxPct(context),
            aodScheduleEnabled = OneHzPreferences.aodScheduleEnabled(context),
            aodScheduleStartMinute = OneHzPreferences.aodScheduleStart(context),
            aodScheduleEndMinute = OneHzPreferences.aodScheduleEnd(context),
            aodSchedulePct = OneHzPreferences.aodSchedulePct(context),
            forcedVideoPackages = OneHzPreferences.forcedVideoPackages(context),
            sleep = SleepBackup(
                enabled = SleepPreferences.enabled(context),
                deep = SleepPreferences.deep(context),
                dozeWhileCharging = SleepPreferences.dozeWhileCharging(context),
                dozeWithMusic = SleepPreferences.dozeWithMusic(context),
                windowEnabled = SleepPreferences.windowEnabled(context),
                windowStartMinute = SleepPreferences.window(context).startMinute,
                windowEndMinute = SleepPreferences.window(context).endMinute
            )
        )

    private fun restoreSnapshot(context: Context, snapshot: CurrentSnapshot) {
        ProfileStore.save(context, snapshot.state)
        ActivationRulesStore.set(context, snapshot.rules)
        OneHzPreferences.setEnabled(context, snapshot.enabled)
        OneHzPreferences.setAodSettings(
            context,
            snapshot.aodMasterEnabled,
            snapshot.aodRateEnabled,
            snapshot.aodBrightnessEnabled
        )
        OneHzPreferences.setAodBrightnessPct(context, snapshot.aodBrightnessPct)
        OneHzPreferences.setAodBrightnessBand(
            context,
            snapshot.aodBrightnessMinPct,
            snapshot.aodBrightnessMaxPct
        )
        OneHzPreferences.setAodScheduleEnabled(context, snapshot.aodScheduleEnabled)
        OneHzPreferences.setAodScheduleWindow(
            context,
            snapshot.aodScheduleStartMinute,
            snapshot.aodScheduleEndMinute
        )
        OneHzPreferences.setAodSchedulePct(context, snapshot.aodSchedulePct)
        OneHzPreferences.setForcedVideoPackages(context, snapshot.forcedVideoPackages)
        SleepPreferences.setEnabled(context, snapshot.sleep.enabled)
        SleepPreferences.setDeep(context, snapshot.sleep.deep)
        SleepPreferences.setDozeWhileCharging(context, snapshot.sleep.dozeWhileCharging)
        SleepPreferences.setDozeWithMusic(context, snapshot.sleep.dozeWithMusic)
        SleepPreferences.setWindowEnabled(context, snapshot.sleep.windowEnabled)
        SleepPreferences.setWindow(
            context,
            snapshot.sleep.windowStartMinute,
            snapshot.sleep.windowEndMinute
        )
    }

    private fun readLimited(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_BYTES) return null
                output.write(buffer, 0, read)
            }
            output.toString(Charsets.UTF_8.name())
        }
    }.getOrNull()
}
