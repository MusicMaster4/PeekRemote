package com.peekremote.mobile.net

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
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

    // The largest profile is 1920px wide, including portrait monitors. Bound
    // both decoded memory and the longest side before calling Android graphics.
    private const val MAX_SIDE = 8192
    private const val MAX_PIXELS = 3840 * 2160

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

        if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE || width * height > MAX_PIXELS) return null
        val patches = ArrayList<DirtyPatch>(rectCount)
        var pos = HEADER_SIZE_V2
        for (i in 0 until rectCount) {
            if (bytes.size - pos < RECT_HEADER_SIZE_V2) return null
            buf.position(pos)
            val rx = buf.short.toInt() and 0xFFFF
            val ry = buf.short.toInt() and 0xFFFF
            val rw = buf.short.toInt() and 0xFFFF
            val rh = buf.short.toInt() and 0xFFFF
            val len = buf.int
            pos += RECT_HEADER_SIZE_V2
            if (len <= 0 || len > bytes.size - pos) return null
            if (rw == 0 || rh == 0 || rx + rw > width || ry + rh > height) return null
            patches.add(DirtyPatch(rx, ry, rw, rh, pos, len))
            pos += len
        }
        return DecodedPacketV2(header, patches)
    }
}

/**
 * A published bitmap may still be in Compose or Android's render queue even
 * after the next frame arrives or the screen closes. Never recycle or modify
 * one. Use decoded keyframes directly and make just one copy for a delta.
 */
class ScreenBuffer {
    private var previous: Bitmap? = null
    private val decodeOptions by lazy {
        BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
    }

    private fun decode(bytes: ByteArray, patch: DirtyPatch): Bitmap? {
        // Verify the encoded dimensions too, before allocating the pixel buffer.
        decodeOptions.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, patch.offset, patch.length, decodeOptions)
        if (decodeOptions.outWidth != patch.width || decodeOptions.outHeight != patch.height) return null
        decodeOptions.inJustDecodeBounds = false
        return BitmapFactory.decodeByteArray(bytes, patch.offset, patch.length, decodeOptions)
    }

    @Synchronized
    fun applyPacket(bytes: ByteArray, packet: DecodedPacketV2): Bitmap? {
        val h = packet.header
        if (h.isHeartbeat || packet.patches.isEmpty()) return null

        val full = packet.patches.singleOrNull()
        if (full != null && full.width == h.width && full.height == h.height) {
            return decode(bytes, full).also { previous = it }
        }

        val next = if (h.isFull) {
            Bitmap.createBitmap(h.width, h.height, Bitmap.Config.ARGB_8888)
        } else {
            val last = previous ?: return null
            if (last.width != h.width || last.height != h.height) return null
            last.copy(Bitmap.Config.ARGB_8888, true) ?: return null
        }
        val canvas = Canvas(next)
        for (patch in packet.patches) {
            val bmp = decode(bytes, patch) ?: return null
            canvas.drawBitmap(bmp, patch.x.toFloat(), patch.y.toFloat(), null)
            bmp.recycle() // Only this private, software-composited patch is ours to recycle.
        }
        previous = next
        return next
    }

    @Synchronized
    fun release() {
        previous = null
    }
}
