package io.github.nevesz.onehz.ui.components

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.nevesz.onehz.core.DisplayGate
import io.github.nevesz.onehz.core.DisplayProfile
import io.github.nevesz.onehz.core.DisplayProfileResolver
import io.github.nevesz.onehz.core.DisplayRates
import io.github.nevesz.onehz.shizuku.ShizukuGateway

/**
 * Re-evaluates the display gate when the privileged route probe completes or the screen
 * returns to the foreground. A plain `remember { DisplayGate.evaluate(context) }` freezes
 * the pre-Shizuku "Blocked" result on the AOSP route.
 */
@Composable
fun rememberDisplayGate(context: Context): DisplayGate.Result {
    val routeVersion by ShizukuGateway.displayRouteVersion.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumeVersion by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeVersion++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return remember(context, routeVersion, resumeVersion) { DisplayGate.evaluate(context) }
}

@Composable
fun rememberDisplayProfile(context: Context): DisplayProfile {
    val routeVersion by ShizukuGateway.displayRouteVersion.collectAsStateWithLifecycle()
    return remember(context, routeVersion) { DisplayProfileResolver.detect(context) }
}

@Composable
fun rememberDisplayRates(context: Context): List<Int> {
    val routeVersion by ShizukuGateway.displayRouteVersion.collectAsStateWithLifecycle()
    return remember(context, routeVersion) { DisplayRates.main(context) }
}
