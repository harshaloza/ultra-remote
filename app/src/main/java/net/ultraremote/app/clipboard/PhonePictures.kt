package net.ultraremote.app.clipboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlin.math.sqrt

/**
 * Pictures on the phone's clipboard. Android keeps only an address there, so a picture from the PC is
 * put in a file of ours, which Android lets the app read that the user pastes into. Its functions are slow.
 */
class PhonePictures(private val context: Context) {
    private val folder = File(context.cacheDir, "copied")
    private val authority = "${context.packageName}.copied"

    fun isOurs(uri: Uri) = uri.authority == authority

    /** Saves a picture from the PC and gives its address, or null when it is damaged. Only the newest is kept. */
    fun save(picture: Copied): Uri? = runCatching {
        val old = folder.listFiles().orEmpty()
        folder.mkdirs()
        val file = File(folder, "From the PC ${System.currentTimeMillis()}.png")
        val done = runCatching {
            file.outputStream().use { out ->
                when (picture) {
                    is Copied.Pixels -> bitmap(picture).run { compress(Bitmap.CompressFormat.PNG, 100, out).also { recycle() } }
                    is Copied.Picture -> isPicture(picture.file).also { if (it) out.write(picture.file) }
                    is Copied.Text -> false
                }
            }
        }.getOrDefault(false)
        if (!done) {
            file.delete()
            return null
        }
        old.forEach { it.delete() }
        FileProvider.getUriForFile(context, authority, file)
    }.getOrNull()

    private fun isPicture(file: ByteArray): Boolean {
        val about = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(file, 0, file.size, about)
        return about.outWidth > 0 && about.outHeight > 0
    }

    private fun bitmap(p: Copied.Pixels): Bitmap {
        // Some programs on Windows leave the alpha out, which would make the whole picture invisible.
        val opaque = (3 until p.rgba.size step 4).all { p.rgba[it].toInt() == 0 }
        val bitmap = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888)
        val row = IntArray(p.width)
        var i = 0
        for (y in 0 until p.height) {
            for (x in 0 until p.width) {
                val a = if (opaque) 0xFF else p.rgba[i + 3].toInt() and 0xFF
                row[x] = (a shl 24) or ((p.rgba[i].toInt() and 0xFF) shl 16) or
                    ((p.rgba[i + 1].toInt() and 0xFF) shl 8) or (p.rgba[i + 2].toInt() and 0xFF)
                i += 4
            }
            bitmap.setPixels(row, 0, p.width, 0, y, p.width, 1)
        }
        return bitmap
    }

    /**
     * Reads a picture copied on the phone, as a PNG of at most [maxBytes]: a larger one would hold up the
     * session's picture and clicks while it is sent. A photo is made smaller until it fits.
     */
    fun forPc(uri: Uri, maxBytes: Int): Copied.Picture? = runCatching {
        val start = context.contentResolver.openInputStream(uri)?.use { it.upTo(maxBytes + 1) } ?: return null
        if (start.size <= maxBytes && start.isPng()) return Copied.Picture(start)
        var bitmap = decode(uri) ?: return null
        repeat(8) {
            val out = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            if (out.size() <= maxBytes) return Copied.Picture(out.toByteArray())
            // A little less than what would just fit, so that one more try is mostly enough.
            val scale = (sqrt(maxBytes.toDouble() / out.size()) * 0.95).coerceIn(0.3, 0.9)
            bitmap = Bitmap.createScaledBitmap(
                bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true,
            )
        }
        null
    }.getOrNull()

    private fun decode(uri: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) { // turns a photo the right way up, too
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val pixels = info.size.width.toDouble() * info.size.height
                if (pixels > MAX_PIXELS) {
                    val scale = sqrt(MAX_PIXELS / pixels)
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1),
                    )
                }
            }
        }
        fun <T> read(f: (InputStream) -> T) = context.contentResolver.openInputStream(uri)?.use(f)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        read { BitmapFactory.decodeStream(it, null, options) }
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (options.outWidth.toLong() * options.outHeight / options.inSampleSize / options.inSampleSize > MAX_PIXELS) options.inSampleSize *= 2
        return read { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun InputStream.upTo(max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        while (out.size() < max) {
            val n = read(chunk, 0, minOf(chunk.size, max - out.size()))
            if (n < 0) break
            out.write(chunk, 0, n)
        }
        return out.toByteArray()
    }

    private fun ByteArray.isPng() = size > 8 && this[0] == 0x89.toByte() && String(this, 1, 3, Charsets.US_ASCII) == "PNG"

    companion object {
        private const val MAX_PIXELS = 8_000_000.0

        /** On 1 Mbit/s the smaller one takes about 12 seconds. The PC ends a session after 30 seconds without a message. */
        fun limit(slowNetwork: Boolean) = if (slowNetwork) 1_500_000 else 6_000_000
    }
}
