package net.ultraremote.app.connection

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** Finds a QR code in a picture, such as a screenshot or a photo of the PC's screen. */
object PictureCode {
    /** Large enough for a small code in a screenshot, small enough for every phone's memory. */
    private const val MAX_SIDE = 2400

    fun read(context: Context, picture: Uri): String? = runCatching {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(picture)?.use { BitmapFactory.decodeStream(it, null, size) }
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(size.outWidth, size.outHeight) / inSampleSize > MAX_SIDE) inSampleSize *= 2
        }
        val bitmap = context.contentResolver.openInputStream(picture)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val (w, h) = bitmap.width to bitmap.height
        val pixels = IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
        bitmap.recycle()
        find(pixels, w, h)
    }.getOrNull()

    /** @param pixels as ARGB. */
    fun find(pixels: IntArray, width: Int, height: Int): String? {
        val light = RGBLuminanceSource(width, height, pixels)
        val hints = mapOf(DecodeHintType.TRY_HARDER to true)
        for (picture in listOf(HybridBinarizer(light), GlobalHistogramBinarizer(light), HybridBinarizer(light.invert())))
            runCatching { return QRCodeReader().decode(BinaryBitmap(picture), hints).text }
        return null
    }
}
