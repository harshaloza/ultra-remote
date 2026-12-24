package net.ultraremote.app.protocol.rustdesk

import com.google.protobuf.InvalidProtocolBufferException
import net.ultraremote.app.proto.LoginRequest
import net.ultraremote.app.proto.LoginResponse
import net.ultraremote.app.proto.Message
import net.ultraremote.app.transport.Transport
import java.io.Closeable

/** A logged-in connection beside the main one: for files, or for a command line. */
interface FileLink : Closeable {
    val windows: Boolean
    fun send(msg: Message)

    /** Waits for the next message; null when the PC closed the connection. */
    fun receive(): Message?
}

/**
 * RustDesk wants a connection of its own for files and for a command line. While the main session runs, the host accepts the
 * same password again for one with the same session id, also when it was a one-time password
 * (rustdesk src/server/connection.rs `is_recent_session`).
 */
class SecureFileLink private constructor(
    private val transport: Transport,
    private val channel: SecureChannel,
) : FileLink {
    override var windows = true
        private set

    private val sendLock = Any()

    override fun send(msg: Message) = synchronized(sendLock) {
        transport.sendFrame(channel.encrypt(msg.toByteArray()))
    }

    override fun receive(): Message? {
        while (true) {
            val body = transport.receiveFrame() ?: return null
            val plain = channel.decrypt(body)
            // A message from a newer RustDesk that we can't read is skipped.
            try { return Message.parseFrom(plain) } catch (_: InvalidProtocolBufferException) {}
        }
    }

    override fun close() { runCatching { transport.close() } }

    private fun logIn(password: ByteArray, login: (hashedPassword: ByteArray) -> LoginRequest) {
        while (true) {
            val msg = receive() ?: error("the PC closed the connection")
            when (msg.unionCase) {
                Message.UnionCase.HASH -> {
                    val hashed = RustDeskAuth.hashPassword(password, msg.hash.salt, msg.hash.challenge)
                    send(Message.newBuilder().setLoginRequest(login(hashed)).build())
                }
                Message.UnionCase.TEST_DELAY -> if (!msg.testDelay.fromClient) send(msg)
                Message.UnionCase.LOGIN_RESPONSE -> {
                    val answer = msg.loginResponse
                    check(answer.unionCase == LoginResponse.UnionCase.PEER_INFO) {
                        when (answer.error) {
                            "No permission of file transfer" -> "it doesn't allow file transfer"
                            "No permission of terminal" -> "it doesn't allow a command line"
                            else -> answer.error
                        }
                    }
                    windows = answer.peerInfo.platform.let { it.isEmpty() || it == "Windows" }
                    return
                }
                else -> {}
            }
        }
    }

    companion object {
        fun open(
            transport: Transport,
            peerSignPk: ByteArray,
            password: ByteArray,
            channel: SecureChannel = RustDeskSecureChannel(),
            login: (hashedPassword: ByteArray) -> LoginRequest,
        ): SecureFileLink {
            val link = SecureFileLink(transport, channel)
            try {
                openSecurely(transport, peerSignPk, link.channel)
                link.logIn(password, login)
            } catch (e: Exception) {
                link.close()
                throw e
            }
            return link
        }
    }
}
