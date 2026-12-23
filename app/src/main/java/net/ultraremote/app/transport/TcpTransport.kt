package net.ultraremote.app.transport

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.InetSocketAddress
import java.io.IOException
import java.net.Socket

/**
 * Plain TCP implementation of [Transport] with RustDesk-style varint framing.
 * Used directly for the relay path and, once a hole-punch succeeds, for the direct P2P socket.
 */
open class TcpTransport : Transport {

    private var socket: Socket? = null
    private var input: BufferedInputStream? = null
    private var output: BufferedOutputStream? = null

    override val isConnected: Boolean get() = socket?.isConnected == true && socket?.isClosed == false

    /** Tries up to three times, because one lost attempt is common on mobile and long-distance links. */
    fun connect(host: String, port: Int, timeoutMs: Int = 5_000, readTimeoutMs: Int = 0) {
        val s = dial(host, port, timeoutMs)
        s.tcpNoDelay = true
        if (readTimeoutMs > 0) s.soTimeout = readTimeoutMs
        socket = s
        input = BufferedInputStream(s.getInputStream())
        output = BufferedOutputStream(s.getOutputStream())
    }

    private fun dial(host: String, port: Int, timeoutMs: Int): Socket {
        var failure: IOException? = null
        repeat(3) {
            val s = Socket()
            try {
                s.connect(InetSocketAddress(host, port), timeoutMs)
                return s
            } catch (e: IOException) {
                s.close()
                failure = e
            }
        }
        throw failure!!
    }

    /** Reads that wait longer than this throw SocketTimeoutException; 0 waits forever. */
    fun setReadTimeout(ms: Int) {
        socket?.soTimeout = ms
    }

    /** Adopt an already-connected socket (e.g. the one that won the P2P hole-punch race). */
    fun adopt(connected: Socket) {
        connected.tcpNoDelay = true
        socket = connected
        input = BufferedInputStream(connected.getInputStream())
        output = BufferedOutputStream(connected.getOutputStream())
    }

    override fun sendFrame(body: ByteArray) {
        val out = output ?: error("transport not connected")
        synchronized(out) {
            out.write(BytesCodec.encodeHeader(body.size))
            out.write(body)
            out.flush()
        }
    }

    override fun receiveFrame(): ByteArray? {
        val ins = input ?: return null
        val len = BytesCodec.decodeHeader { ins.read() }
        if (len < 0) return null
        val buf = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = ins.read(buf, read, len - read)
            if (n < 0) return null
            read += n
        }
        return buf
    }

    override fun close() {
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { socket?.close() }
        socket = null; input = null; output = null
    }
}
