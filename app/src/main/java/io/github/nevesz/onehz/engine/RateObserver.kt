package io.github.nevesz.onehz.engine

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.view.Display
import io.github.nevesz.onehz.core.DisplayModeSample
import kotlin.math.roundToInt

/**
 * Event-driven physical display mode observer.
 *
 * It never polls and never runs a shell command. Callbacks are delivered on the supplied
 * handler, deduplicated by mode id and refresh rate, and coalesced to avoid firmware bursts.
 */
object RateObserver {
    private const val COALESCE_MS = 150L

    private var displayManager: DisplayManager? = null
    private var listener: DisplayManager.DisplayListener? = null
    private var handler: Handler? = null
    private var onChanged: ((Int) -> Unit)? = null
    private var last = DisplayModeSample.EMPTY

    private val emit = Runnable {
        val manager = displayManager ?: return@Runnable
        val sample = read(manager)
        if (sample == last) return@Runnable
        last = sample
        if (sample.hz > 0) onChanged?.invoke(sample.hz)
    }

    @Synchronized
    fun start(context: Context, target: Handler, callback: (Int) -> Unit) {
        if (listener != null) return
        val manager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return
        displayManager = manager
        handler = target
        onChanged = callback
        last = read(manager)
        val currentListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != Display.DEFAULT_DISPLAY) return
                val targetHandler = handler ?: return
                targetHandler.removeCallbacks(emit)
                targetHandler.postDelayed(emit, COALESCE_MS)
            }
        }
        listener = currentListener
        manager.registerDisplayListener(currentListener, target)
    }

    @Synchronized
    fun stop(context: Context) {
        val current = listener ?: return
        runCatching { context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager }
            .getOrNull()
            ?.unregisterDisplayListener(current)
        listener = null
        displayManager = null
        handler?.removeCallbacks(emit)
        handler = null
        onChanged = null
        last = DisplayModeSample.EMPTY
    }

    private fun read(manager: DisplayManager): DisplayModeSample {
        val mode = runCatching {
            manager.getDisplay(Display.DEFAULT_DISPLAY)?.mode
        }.getOrNull()
        return DisplayModeSample(
            modeId = mode?.modeId ?: -1,
            hz = mode?.refreshRate?.roundToInt() ?: 0
        )
    }
}
