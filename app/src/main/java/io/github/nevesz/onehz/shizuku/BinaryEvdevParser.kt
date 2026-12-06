package io.github.nevesz.onehz.shizuku

/**
 * Zero-allocation parser for raw Linux `/dev/input/eventX` `struct input_event` records.
 *
 * Implements the same MT-B state machine as [MtTouchParser]:
 * - `ABS_MT_SLOT` selects the active contact slot;
 * - `ABS_MT_TRACKING_ID == -1` releases the slot, any non-negative value activates it;
 * - `BTN_TOUCH` (1/0) acts as a fallback for drivers that never emit `ABS_MT_TRACKING_ID`.
 *
 * Pure Kotlin so it can be unit-tested on the JVM for both 64-bit (24-byte) and 32-bit
 * (16-byte) `struct input_event` layouts.
 */
class BinaryEvdevParser(
    val eventSize: Int = EVENT_SIZE_64
) {
    init {
        require(eventSize == EVENT_SIZE_64 || eventSize == EVENT_SIZE_32) {
            "Unsupported input_event size: $eventSize"
        }
    }

    @PublishedApi internal val typeOffset = eventSize - 8
    @PublishedApi internal val codeOffset = eventSize - 6
    @PublishedApi internal val valueOffset = eventSize - 4

    // Bitmask for slots 0..63 avoids boxing Ints on every touch event.
    private var slotMask = 0L
    private var extraSlots: MutableSet<Int>? = null
    private var currentSlot = 0
    private var sawTracking = false
    private var isDown = false

    val down: Boolean
        get() = isDown

    val activePointers: Int
        get() = java.lang.Long.bitCount(slotMask) + (extraSlots?.size ?: 0)

    /**
     * Feeds a single decoded `(type, code, value)` triple.
     * Returns `1` on 0 -> 1 finger, `-1` on 1 -> 0 fingers, or `0` when unchanged.
     */
    fun feedEvent(type: Int, code: Int, value: Int): Int {
        when (type) {
            EV_ABS -> when (code) {
                ABS_MT_SLOT -> currentSlot = value
                ABS_MT_TRACKING_ID -> {
                    sawTracking = true
                    if (value == -1) removeSlot(currentSlot) else addSlot(currentSlot)
                    return transition()
                }
            }

            EV_KEY -> if (code == BTN_TOUCH && !sawTracking) {
                if (value != 0) addSlot(currentSlot) else clearSlots()
                return transition()
            }
        }
        return 0
    }

    /**
     * Parses all complete `input_event` structs in [buffer]`[0 until length]` and invokes
     * [onEdge] only on 0 -> 1 or 1 -> 0 transitions.
     */
    inline fun feedBuffer(
        buffer: ByteArray,
        length: Int,
        onEdge: (down: Boolean, pointers: Int) -> Unit
    ) {
        var offset = 0
        val limit = length - eventSize
        while (offset <= limit) {
            val type = readU16Le(buffer, offset + typeOffset)
            if (type == EV_ABS || type == EV_KEY) {
                val code = readU16Le(buffer, offset + codeOffset)
                val value = readS32Le(buffer, offset + valueOffset)
                val edge = feedEvent(type, code, value)
                if (edge != 0) {
                    onEdge(edge > 0, activePointers)
                }
            }
            offset += eventSize
        }
    }

    fun reset(): Int {
        clearSlots()
        return transition()
    }

    private fun addSlot(slot: Int) {
        if (slot in 0..63) {
            slotMask = slotMask or (1L shl slot)
        } else {
            (extraSlots ?: mutableSetOf<Int>().also { extraSlots = it }).add(slot)
        }
    }

    private fun removeSlot(slot: Int) {
        if (slot in 0..63) {
            slotMask = slotMask and (1L shl slot).inv()
        } else {
            extraSlots?.remove(slot)
        }
    }

    private fun clearSlots() {
        slotMask = 0L
        extraSlots?.clear()
    }

    private fun transition(): Int {
        val nowDown = slotMask != 0L || (extraSlots?.isNotEmpty() == true)
        if (nowDown == isDown) return 0
        isDown = nowDown
        return if (nowDown) 1 else -1
    }

    @PublishedApi
    internal fun readU16Le(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)

    @PublishedApi
    internal fun readS32Le(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)

    companion object {
        const val EVENT_SIZE_64 = 24
        const val EVENT_SIZE_32 = 16

        const val EV_KEY = 0x01
        const val EV_ABS = 0x03
        const val BTN_TOUCH = 0x14a
        const val ABS_MT_SLOT = 0x2f
        const val ABS_MT_TRACKING_ID = 0x39

        /** Returns 24 on 64-bit Linux kernels and 16 on 32-bit kernels. */
        fun eventSizeForArch(machine: String?): Int {
            val arch = machine?.lowercase().orEmpty()
            return if (arch.contains("64")) EVENT_SIZE_64 else EVENT_SIZE_32
        }
    }
}
