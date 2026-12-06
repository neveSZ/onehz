package io.github.nevesz.onehz.shizuku

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BinaryEvdevParserTest {

    private fun pack64(vararg events: Triple<Int, Int, Int>): ByteArray {
        val buf = ByteBuffer.allocate(events.size * BinaryEvdevParser.EVENT_SIZE_64)
            .order(ByteOrder.LITTLE_ENDIAN)
        for ((type, code, value) in events) {
            buf.putLong(100L) // tv_sec
            buf.putLong(0L)   // tv_usec
            buf.putShort(type.toShort())
            buf.putShort(code.toShort())
            buf.putInt(value)
        }
        return buf.array()
    }

    private fun pack32(vararg events: Triple<Int, Int, Int>): ByteArray {
        val buf = ByteBuffer.allocate(events.size * BinaryEvdevParser.EVENT_SIZE_32)
            .order(ByteOrder.LITTLE_ENDIAN)
        for ((type, code, value) in events) {
            buf.putInt(100) // tv_sec
            buf.putInt(0)   // tv_usec
            buf.putShort(type.toShort())
            buf.putShort(code.toShort())
            buf.putInt(value)
        }
        return buf.array()
    }

    @Test
    fun `64-bit buffer emits single down and up edges for multi-touch gesture`() {
        val parser = BinaryEvdevParser(BinaryEvdevParser.EVENT_SIZE_64)
        val raw = pack64(
            Triple(BinaryEvdevParser.EV_ABS, BinaryEvdevParser.ABS_MT_TRACKING_ID, 10),
            Triple(BinaryEvdevParser.EV_KEY, BinaryEvdevParser.BTN_TOUCH, 1),
            Triple(BinaryEvdevParser.EV_ABS, 0x35, 420), // ABS_MT_POSITION_X (ignored)
            Triple(BinaryEvdevParser.EV_ABS, BinaryEvdevParser.ABS_MT_SLOT, 1),
            Triple(BinaryEvdevParser.EV_ABS, BinaryEvdevParser.ABS_MT_TRACKING_ID, 11),
            // Lift second finger: first finger remains down, so no UP edge.
            Triple(BinaryEvdevParser.EV_ABS, BinaryEvdevParser.ABS_MT_TRACKING_ID, -1),
            // Lift first finger: transitions 1 -> 0.
            Triple(BinaryEvdevParser.EV_ABS, BinaryEvdevParser.ABS_MT_SLOT, 0),
            Triple(BinaryEvdevParser.EV_ABS, BinaryEvdevParser.ABS_MT_TRACKING_ID, -1)
        )
        val edges = mutableListOf<Pair<Boolean, Int>>()
        parser.feedBuffer(raw, raw.size) { down, pointers ->
            edges += down to pointers
        }
        assertEquals(listOf(true to 1, false to 0), edges)
        assertFalse(parser.down)
        assertEquals(0, parser.activePointers)
    }

    @Test
    fun `32-bit buffer handles BTN_TOUCH fallback without tracking ids`() {
        val parser = BinaryEvdevParser(BinaryEvdevParser.EVENT_SIZE_32)
        val raw = pack32(
            Triple(BinaryEvdevParser.EV_KEY, BinaryEvdevParser.BTN_TOUCH, 1),
            Triple(BinaryEvdevParser.EV_KEY, BinaryEvdevParser.BTN_TOUCH, 0)
        )
        val edges = mutableListOf<Boolean>()
        parser.feedBuffer(raw, raw.size) { down, _ -> edges += down }
        assertEquals(listOf(true, false), edges)
    }

    @Test
    fun `BTN_TOUCH up is ignored while another MT-B finger remains down`() {
        val parser = BinaryEvdevParser(BinaryEvdevParser.EVENT_SIZE_64)
        assertEquals(1, parser.feedEvent(BinaryEvdevParser.EV_ABS, BinaryEvdevParser.ABS_MT_TRACKING_ID, 1))
        assertEquals(0, parser.feedEvent(BinaryEvdevParser.EV_ABS, BinaryEvdevParser.ABS_MT_SLOT, 1))
        assertEquals(0, parser.feedEvent(BinaryEvdevParser.EV_ABS, BinaryEvdevParser.ABS_MT_TRACKING_ID, 2))
        assertEquals(0, parser.feedEvent(BinaryEvdevParser.EV_KEY, BinaryEvdevParser.BTN_TOUCH, 0))
        assertTrue(parser.down)
        assertEquals(2, parser.activePointers)
        assertEquals(-1, parser.reset())
        assertEquals(0, parser.reset())
    }

    @Test
    fun `eventSizeForArch distinguishes 64-bit and 32-bit kernels`() {
        assertEquals(BinaryEvdevParser.EVENT_SIZE_64, BinaryEvdevParser.eventSizeForArch("aarch64"))
        assertEquals(BinaryEvdevParser.EVENT_SIZE_64, BinaryEvdevParser.eventSizeForArch("x86_64"))
        assertEquals(BinaryEvdevParser.EVENT_SIZE_32, BinaryEvdevParser.eventSizeForArch("armv7l"))
        assertEquals(BinaryEvdevParser.EVENT_SIZE_32, BinaryEvdevParser.eventSizeForArch("i686"))
    }
}
