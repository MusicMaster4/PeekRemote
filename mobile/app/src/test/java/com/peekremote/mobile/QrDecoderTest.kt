package com.peekremote.mobile

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.peekremote.mobile.ui.onboarding.QrDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrDecoderTest {
    // Same shape as the desktop pairing QR: tailnet URL + single-use HMAC token.
    private val payload =
        "https://my-pc.tail1234.ts.net/peekremote/api/qr-login?t=1797882767:Ab3dEf9hIjKl:" +
            "0f1e2d3c4b5a69788796a5b4c3d2e1f00f1e2d3c4b5a69788796a5b4c3d2e1f0"

    /** Renders the QR (dark on light) into a camera-like Y plane with row padding. */
    private fun cameraFrame(
        width: Int,
        height: Int,
        rowStride: Int,
        qrSize: Int,
        invert: Boolean = false,
    ): ByteArray {
        val matrix = QRCodeWriter().encode(
            payload, BarcodeFormat.QR_CODE, qrSize, qrSize,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4),
        )
        val dark: Byte = if (invert) 225.toByte() else 25
        val light: Byte = if (invert) 25 else 225.toByte()
        val padding: Byte = 0x7F
        val frame = ByteArray(rowStride * height) { padding }
        val ox = (width - qrSize) / 2
        val oy = (height - qrSize) / 2
        for (y in 0 until height) {
            for (x in 0 until width) {
                val qx = x - ox
                val qy = y - oy
                val inQr = qx in 0 until qrSize && qy in 0 until qrSize
                frame[y * rowStride + x] = if (inQr && matrix[qx, qy]) dark else light
            }
        }
        return frame
    }

    @Test
    fun decodesPaddedCameraPlane() {
        // 1280x720 analysis frame with 64 bytes of row padding (very common on phones).
        val frame = cameraFrame(width = 1280, height = 720, rowStride = 1344, qrSize = 420)
        assertEquals(payload, QrDecoder().decode(frame, 1280, 720, 1344))
    }

    @Test
    fun decodesUnpaddedLastRow() {
        val stride = 1344
        val full = cameraFrame(width = 1280, height = 720, rowStride = stride, qrSize = 420)
        val trimmed = full.copyOf(stride * 719 + 1280)
        assertEquals(payload, QrDecoder().decode(trimmed, 1280, 720, stride))
    }

    @Test
    fun decodesInvertedQr() {
        val frame = cameraFrame(width = 960, height = 720, rowStride = 960, qrSize = 420, invert = true)
        assertEquals(payload, QrDecoder().decode(frame, 960, 720, 960))
    }

    @Test
    fun rejectsInvalidPlaneSizesAndRecoversOnTheNextFrame() {
        val decoder = QrDecoder()
        assertNull(decoder.decode(ByteArray(100), 64, 2, 80))
        assertNull(decoder.decode(ByteArray(100), 64, 2, Int.MAX_VALUE))
        assertNull(decoder.decode(ByteArray(100), 64, 1, 32))
        val valid = cameraFrame(width = 640, height = 480, rowStride = 672, qrSize = 320)
        assertEquals(payload, decoder.decode(valid, 640, 480, 672))
    }

    @Test
    fun returnsNullWithoutQr() {
        assertNull(QrDecoder().decode(ByteArray(640 * 480) { 100 }, 640, 480, 640))
    }
}
