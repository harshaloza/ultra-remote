package net.ultraremote.app.clipboard

/** Something copied on the phone or the PC. It is private: never log it. These are not data classes, so that they can't be printed. */
sealed interface Copied {
    class Text(val text: String) : Copied

    /** A picture file such as a PNG. */
    class Picture(val file: ByteArray) : Copied

    /** A picture as bare pixels: red, green, blue and alpha, one byte each, row by row. */
    class Pixels(val width: Int, val height: Int, val rgba: ByteArray) : Copied
}
