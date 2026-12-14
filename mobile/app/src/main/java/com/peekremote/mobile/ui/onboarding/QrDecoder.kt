package com.peekremote.mobile.ui.onboarding

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer

/**
 * Decodes a QR code from a camera Y (luminance) plane.
 *
 * Camera planes are usually row-padded (rowStride > width). The stride must be
 * passed as ZXing's dataWidth, otherwise every row is shifted and nothing ever
 * decodes even though the preview looks perfect.
 */
class QrDecoder {
    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
            )
        )
    }

    fun decode(luma: ByteArray, width: Int, height: Int, rowStride: Int): String? {
        if (width <= 0 || height <= 0 || rowStride < width) return null
        // The last row may be unpadded, so require only what we actually read.
        if (luma.size < rowStride * (height - 1) + width) return null
        val data = if (luma.size >= rowStride * height) luma else luma.copyOf(rowStride * height)
        val source = PlanarYUVLuminanceSource(data, rowStride, height, 0, 0, width, height, false)
        return tryDecode(source) ?: tryDecode(source.invert())
    }

    private fun tryDecode(source: LuminanceSource): String? {
        for (bitmap in listOf(
            BinaryBitmap(HybridBinarizer(source)),
            BinaryBitmap(GlobalHistogramBinarizer(source)),
        )) {
            try {
                val text = reader.decodeWithState(bitmap).text?.trim()
                if (!text.isNullOrEmpty()) return text
            } catch (_: Exception) {
                // NotFound / checksum / format: try the next strategy.
            } finally {
                reader.reset()
            }
        }
        return null
    }
}
