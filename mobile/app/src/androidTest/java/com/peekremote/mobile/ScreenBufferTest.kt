package com.peekremote.mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.peekremote.mobile.net.LiveProtocol
import com.peekremote.mobile.net.ScreenBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

// A real, lossless single-rectangle v2 packet for the Android decoder and WebSocket.
internal fun framePacket(
    width: Int,
    height: Int,
    color: Int,
    patch: Boolean = false,
): ByteArray {
    val w = if (patch) 2 else width
    val h = if (patch) 2 else height
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(color)
    val png = ByteArrayOutputStream()
    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png))
    val out = ByteArrayOutputStream()
    with(DataOutputStream(out)) {
        writeByte(LiveProtocol.MAGIC_V2)
        writeByte(LiveProtocol.VERSION_V2)
        writeByte(if (patch) 0 else LiveProtocol.FLAG_FULL)
        writeByte(1) // rectangle count
        writeShort(1) // sequence
        writeShort(width)
        writeShort(height)
        writeShort(1920)
        writeShort(1080)
        writeByte(1) // monitor
        writeByte(90)
        writeShort(0)
        writeShort(0)
        writeShort(w)
        writeShort(h)
        writeInt(png.size())
        png.writeTo(this)
    }
    return out.toByteArray()
}

class ScreenBufferTest {
    @Test
    fun publishedFramesRemainDrawableAfterDeltaResizeAndRelease() {
        val buffer = ScreenBuffer()
        fun receive(bytes: ByteArray) = buffer.applyPacket(bytes, checkNotNull(LiveProtocol.parseV2(bytes)))
        val original = checkNotNull(receive(framePacket(64, 36, Color.RED)))
        val delta = checkNotNull(receive(framePacket(64, 36, Color.BLUE, patch = true)))
        val resized = checkNotNull(receive(framePacket(96, 54, Color.GREEN)))
        buffer.release()
        assertNull(receive(framePacket(96, 54, Color.BLUE, patch = true)))

        // Render all three after teardown as may happen with queued Compose draws.
        val target = Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        canvas.drawBitmap(original, 0f, 0f, null)
        assertEquals(Color.RED, target.getPixel(0, 0))
        canvas.drawBitmap(delta, 0f, 0f, null)
        assertEquals(Color.BLUE, target.getPixel(0, 0))
        assertEquals(Color.RED, target.getPixel(3, 3))
        canvas.drawBitmap(resized, 0f, 0f, null)
        assertEquals(Color.GREEN, target.getPixel(95, 53))
    }
}
