package net.ultraremote.app

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import net.ultraremote.app.connection.PictureCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class PictureCodeTest {
    private val text = "ultraremote:setup?v=1&id=123456789&host=pc.example.net&key=" + "A".repeat(43) + "%3D&pass=" + "k7".repeat(10)

    /** A dark, busy screen of [w] x [h] with the code, [side] pixels wide, somewhere in it. */
    private fun screen(w: Int, h: Int, side: Int, x: Int, y: Int, dark: Int = 0x000000, light: Int = 0xFFFFFF): IntArray {
        val random = Random(1)
        val pixels = IntArray(w * h) { if (random.nextInt(9) == 0) 0xFF7788AA.toInt() else 0xFF202226.toInt() }
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, side, side)
        for (r in 0 until side) for (c in 0 until side) pixels[(y + r) * w + x + c] = (0xFF000000 or (if (code[c, r]) dark else light).toLong()).toInt()
        return pixels
    }

    @Test fun aScreenshotOfTheWholePc() = assertEquals(text, PictureCode.find(screen(1920, 1080, 270, 740, 390), 1920, 1080))
    @Test fun aPhonePicture() = assertEquals(text, PictureCode.find(screen(1080, 2340, 700, 190, 800), 1080, 2340))
    @Test fun paleAndGreyish() = assertEquals(text, PictureCode.find(screen(1200, 900, 400, 100, 300, 0x505050, 0xB0B0A0), 1200, 900))
    @Test fun nothingToFind() = assertNull(PictureCode.find(IntArray(400 * 300) { 0xFF336699.toInt() }, 400, 300))
}
