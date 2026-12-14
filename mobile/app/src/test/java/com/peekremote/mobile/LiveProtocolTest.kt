package com.peekremote.mobile

import com.peekremote.mobile.net.LiveProtocol
import com.peekremote.mobile.updater.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LiveProtocolTest {
    @Test
    fun parsesMultiRectV2Packet() {
        val patch1 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02)
        val patch2 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x03, 0x04, 0x05)
        val buf = ByteBuffer.allocate(16 + 12 + patch1.size + 12 + patch2.size).order(ByteOrder.BIG_ENDIAN)

        buf.put(LiveProtocol.MAGIC_V2.toByte())
        buf.put(LiveProtocol.VERSION_V2.toByte())
        buf.put(LiveProtocol.FLAG_CRISP.toByte())
        buf.put(2.toByte())
        buf.putShort(42)
        buf.putShort(1280)
        buf.putShort(720)
        buf.putShort(1920)
        buf.putShort(1080)
        buf.put(1.toByte())
        buf.put(68.toByte())

        buf.putShort(16); buf.putShort(32); buf.putShort(64); buf.putShort(48); buf.putInt(patch1.size)
        buf.put(patch1)
        buf.putShort(1120); buf.putShort(600); buf.putShort(80); buf.putShort(64); buf.putInt(patch2.size)
        buf.put(patch2)

        val decoded = LiveProtocol.parseV2(buf.array())
        assertNotNull(decoded)
        assertEquals(42, decoded!!.header.seq)
        assertEquals(1280, decoded.header.width)
        assertEquals(1920, decoded.header.monitorWidth)
        assertTrue(decoded.header.isCrisp)
        assertEquals(2, decoded.patches.size)
        assertEquals(16, decoded.patches[0].x)
        assertEquals(patch1.size, decoded.patches[0].length)
        assertEquals(1120, decoded.patches[1].x)
        assertEquals(patch2.size, decoded.patches[1].length)
    }

    @Test
    fun parsesHeartbeatPacket() {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
        buf.put(LiveProtocol.MAGIC_V2.toByte())
        buf.put(LiveProtocol.VERSION_V2.toByte())
        buf.put(LiveProtocol.FLAG_HEARTBEAT.toByte())
        buf.put(0.toByte())
        buf.putShort(7)
        buf.putShort(1280); buf.putShort(720); buf.putShort(1920); buf.putShort(1080)
        buf.put(1.toByte()); buf.put(0.toByte())

        val decoded = LiveProtocol.parseV2(buf.array())
        assertNotNull(decoded)
        assertTrue(decoded!!.header.isHeartbeat)
        assertEquals(0, decoded.patches.size)
    }

    @Test
    fun rejectsTruncatedPacket() {
        assertNull(LiveProtocol.parseV2(byteArrayOf(0x50, 0x02, 0x01)))
    }

    private fun singleRectPacket(): ByteBuffer = ByteBuffer.allocate(29).apply {
        put(LiveProtocol.MAGIC_V2.toByte()); put(LiveProtocol.VERSION_V2.toByte())
        put(LiveProtocol.FLAG_FULL.toByte()); put(1); putShort(1)
        putShort(1920); putShort(1080); putShort(1920); putShort(1080)
        put(1); put(64)
        putShort(0); putShort(0); putShort(1920); putShort(1080)
        putInt(1); put(1)
    }

    @Test
    fun rejectsOverflowingEmptyAndTruncatedPayloads() {
        assertNotNull(LiveProtocol.parseV2(singleRectPacket().array()))
        for (length in listOf(-1, 0, 2, Int.MAX_VALUE)) {
            assertNull(LiveProtocol.parseV2(singleRectPacket().putInt(24, length).array()))
        }
    }

    @Test
    fun rejectsUnsafeGeometryAndOutOfBoundsRectangles() {
        assertNull(LiveProtocol.parseV2(singleRectPacket().putShort(6, 0).array()))
        assertNull(LiveProtocol.parseV2(singleRectPacket().putShort(8, -1).array()))
        assertNull(LiveProtocol.parseV2(singleRectPacket().putShort(8, 6000).array()))
        assertNull(LiveProtocol.parseV2(singleRectPacket().putShort(16, 1).array()))
        assertNull(LiveProtocol.parseV2(singleRectPacket().putShort(18, 1).array()))
        assertNull(LiveProtocol.parseV2(singleRectPacket().putShort(20, 0).array()))
    }

    @Test
    fun comparesMainAndTestingVersionsProperly() {
        assertTrue(AppUpdater.compareVersions("1.0.22-testing.2", "1.0.22-testing.1") > 0)
        assertTrue(AppUpdater.compareVersions("1.0.22", "1.0.22-testing.9") > 0)
        assertTrue(AppUpdater.compareVersions("1.0.23-testing.1", "1.0.22") > 0)
        assertEquals(0, AppUpdater.compareVersions("v1.0.22-testing.3", "1.0.22-testing.3"))
    }
}
