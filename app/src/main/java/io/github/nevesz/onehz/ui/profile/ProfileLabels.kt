package io.github.nevesz.onehz.ui.profile

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.nevesz.onehz.R
import io.github.nevesz.onehz.core.profile.DeviceProfile
import io.github.nevesz.onehz.core.profile.ProfileKind

fun ProfileKind.labelRes(): Int = when (this) {
    ProfileKind.ECONOMY -> R.string.profile_economy_title
    ProfileKind.BALANCED -> R.string.profile_balanced_title
    ProfileKind.PERFORMANCE -> R.string.profile_performance_title
    ProfileKind.CUSTOM -> R.string.profile_name
}

@Composable
fun profileLabel(profile: DeviceProfile): String =
    profile.name ?: stringResource(profile.kind.labelRes())

@Composable
fun profileSummary(profile: DeviceProfile): String {
    if (profile.frequency.steps.isEmpty()) return stringResource(R.string.profile_empty)
    if (profile.isFixed) return stringResource(R.string.profile_fixed, profile.frequency.steps[0].hz)
    val chain = profile.frequency.steps.joinToString(" → ") { "${it.hz}" }
    return "$chain Hz"
}

/** Hold times are only shown in the editor, where they have a visible label. */
@Composable
fun profileTimes(profile: DeviceProfile): String? {
    if (profile.isFixed) return null
    val holds = profile.frequency.steps.dropLast(1)
        .mapNotNull { it.holdMs }
    if (holds.isEmpty()) return null
    val formatted = StringBuilder()
    for (i in holds.indices) {
        if (i > 0) formatted.append(" / ")
        formatted.append(formatSeconds(holds[i]))
    }
    return stringResource(R.string.profile_times_label, formatted.toString())
}

@Composable
fun formatSeconds(ms: Long): String =
    stringResource(R.string.duration_seconds, ms / 1000f)

@Composable
fun profileVideoSummary(profile: DeviceProfile): String = when {
    !profile.video.enabled -> stringResource(R.string.profile_video_summary_off)
    profile.video.matchContent -> stringResource(R.string.profile_video_summary_match, profile.video.minHz)
    else -> stringResource(R.string.profile_video_summary, profile.video.minHz)
}

@Composable
fun profileVideoLink(profile: DeviceProfile): String = when {
    !profile.video.enabled -> stringResource(R.string.profile_video_link_off)
    profile.video.matchContent -> stringResource(R.string.profile_video_link_match, profile.video.minHz)
    else -> stringResource(R.string.profile_video_link, profile.video.minHz)
}
