package com.peekremote.mobile.net

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class FrameHeaderV2(
    val flags: Int,
    val rectCount: Int,
    val seq: Int,
    val width: Int,
    val height: Int,
    val monitorWidth: Int,
    val monitorHeight: Int,
    val monitorId: Int,
    val quality: Int,
) {
    val isFull: Boolean get() = (flags and LiveProtocol.FLAG_FULL) != 0
    val isCrisp: Boolean get() = (flags and LiveProtocol.FLAG_CRISP) != 0
    val isHeartbeat: Boolean get() = (flags and LiveProtocol.FLAG_HEARTBEAT) != 0
}

data class DirtyPatch(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val offset: Int,
    val length: Int,
)

data class DecodedPacketV2(
    val header: FrameHeaderV2,
    val patches: List<DirtyPatch>,
)

object LiveProtocol {
    const val MAGIC_V2: Int = 0x50
    const val VERSION_V2: Int = 2
    const val HEADER_SIZE_V2: Int = 16
    const val RECT_HEADER_SIZE_V2: Int = 12

    const val FLAG_FULL: Int = 0x01
    const val FLAG_CRISP: Int = 0x02
    const val FLAG_WEBP: Int = 0x04
    const val FLAG_HEARTBEAT: Int = 0x08

    fun parseV2(bytes: ByteArray): DecodedPacketV2? {
        if (bytes.size < HEADER_SIZE_V2) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val magic = buf.get().toInt() and 0xFF
        val version = buf.get().toInt() and 0xFF
        if (magic != MAGIC_V2 || version != VERSION_V2) return null

        val flags = buf.get().toInt() and 0xFF
        val rectCount = buf.get().toInt() and 0xFF
        val seq = buf.short.toInt() and 0xFFFF
        val width = buf.short.toInt() and 0xFFFF
        val height = buf.short.toInt() and 0xFFFF
        val monitorWidth = buf.short.toInt() and 0xFFFF
        val monitorHeight = buf.short.toInt() and 0xFFFF
        val monitorId = buf.get().toInt() and 0xFF
        val quality = buf.get().toInt() and 0xFF

        val header = FrameHeaderV2(
            flags = flags,
            rectCount = rectCount,
            seq = seq,
            width = width,
            height = height,
            monitorWidth = monitorWidth,
            monitorHeight = monitorHeight,
            monitorId = monitorId,
            quality = quality,
        )
        if (header.isHeartbeat || rectCount == 0) {
            return DecodedPacketV2(header, emptyList())
        }

        val patches = ArrayList<DirtyPatch>(rectCount)
        var pos = HEADER_SIZE_V2
        for (i in 0 until rectCount) {
            if (pos + RECT_HEADER_SIZE_V2 > bytes.size) return null
            buf.position(pos)
            val rx = buf.short.toInt() and 0xFFFF
            val ry = buf.short.toInt() and 0xFFFF
            val rw = buf.short.toInt() and 0xFFFF
            val rh = buf.short.toInt() and 0xFFFF
            val len = buf.int
            pos += RECT_HEADER_SIZE_V2
            if (len < 0 || pos + len > bytes.size) return null
            patches.add(DirtyPatch(rx, ry, rw, rh, pos, len))
            pos += len
        }
        return DecodedPacketV2(header, patches)
    }
}

/**
 * Persistent off-screen mutable Bitmap compositor.
 * Decodes incoming dirty JPEG/WebP rectangles natively with Skia (libjpeg-turbo)
 * and blits them onto a double-buffered pair of RGB_565/ARGB_8888 backing bitmaps
 * so the UI thread always draws a tear-free hardware snapshot with minimal GC churn.
 */
class ScreenBuffer {
    private var front: Bitmap? = null
    private var back: Bitmap? = null
    private var backCanvas: Canvas? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val decodeOptions = BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inMutable = false
    }

    @Synchronized
    fun applyPacket(bytes: ByteArray, packet: DecodedPacketV2): Bitmap? {
        val h = packet.header
        if (h.isHeartbeat || packet.patches.isEmpty() || h.width <= 0 || h.height <= 0) {
            return null
        }
        val sizeChanged = back == null || back!!.width != h.width || back!!.height != h.height
        if (sizeChanged) {
            if (!h.isFull) return null // Ask caller to request a full keyframe
            back?.recycle()
            front?.recycle()
            back = Bitmap.createBitmap(h.width, h.height, Bitmap.Config.ARGB_8888)
            front = Bitmap.createBitmap(h.width, h.height, Bitmap.Config.ARGB_8888)
            backCanvas = Canvas(back!!)
        }

        val canvas = backCanvas ?: return null
        for (patch in packet.patches) {
            val bmp = BitmapFactory.decodeByteArray(bytes, patch.offset, patch.length, decodeOptions)
                ?: continue
            canvas.drawBitmap(bmp, patch.x.toFloat(), patch.y.toFloat(), paint)
            bmp.recycle()
        }

        // Copy dirty back buffer into immutable-read front buffer for tear-free Compose draw
        val f = front ?: return null
        val frontCanvas = Canvas(f)
        frontCanvas.drawBitmap(back!!, 0f, 0f, null)
        return f
    }

    @Synchronized
    fun release() {
        front?.recycle()
        back?.recycle()
        front = null
        back = null
        backCanvas = null
    }
}
