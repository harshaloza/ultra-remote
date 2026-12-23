package net.ultraremote.app.protocol.rustdesk

import com.google.protobuf.ByteString
import net.ultraremote.app.proto.Message
import net.ultraremote.app.proto.PublicKey
import net.ultraremote.app.transport.Transport

/** Checks that the PC owns [peerSignPk] and sets up [channel]'s encryption. Throws when that fails. */
internal fun openSecurely(transport: Transport, peerSignPk: ByteArray, channel: RustDeskSecureChannel) {
    // 1. The PC introduces itself (plaintext).
    val first = checkNotNull(transport.receiveFrame()?.let { runCatching { Message.parseFrom(it) }.getOrNull() }) {
        "Peer closed before handshake"
    }
    check(first.unionCase == Message.UnionCase.SIGNED_ID) { "Expected signed_id, got ${first.unionCase}" }

    // 2. Establish the secretbox channel and send our public_key (plaintext).
    val mat = channel.establishAsInitiator(first.signedId.id.toByteArray(), peerSignPk)
    val pk = Message.newBuilder()
        .setPublicKey(
            PublicKey.newBuilder()
                .setAsymmetricValue(ByteString.copyFrom(mat.asymmetricValue))
                .setSymmetricValue(ByteString.copyFrom(mat.symmetricValue))
                .setKxVersion(0)
        )
        .build()
    transport.sendFrame(pk.toByteArray())
}
