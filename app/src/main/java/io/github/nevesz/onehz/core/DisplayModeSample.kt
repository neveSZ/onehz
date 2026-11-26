package io.github.nevesz.onehz.core

/** Physical display mode identity used to deduplicate observer callbacks. */
data class DisplayModeSample(val modeId: Int, val hz: Int) {
    companion object {
        val EMPTY = DisplayModeSample(-1, 0)
    }
}
