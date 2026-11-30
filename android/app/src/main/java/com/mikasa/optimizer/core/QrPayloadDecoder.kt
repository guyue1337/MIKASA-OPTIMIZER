package com.mikasa.optimizer.core

import android.graphics.Bitmap
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * Reads the payment payload embedded in the decrypted QR bitmap.
 * The payload is kept in memory only and is never written to disk or logs.
 */
object QrPayloadDecoder {
    fun decode(bitmap: Bitmap): String? = runCatching {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
        MultiFormatReader()
            .decode(BinaryBitmap(HybridBinarizer(source)))
            .text
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}
