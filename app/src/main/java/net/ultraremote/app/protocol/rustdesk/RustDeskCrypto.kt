package net.ultraremote.app.protocol.rustdesk

import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.SodiumAndroid
import com.goterl.lazysodium.interfaces.Box
import com.goterl.lazysodium.interfaces.SecretBox
import com.goterl.lazysodium.interfaces.Sign
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * RustDesk authentication helpers.
 *
 * Password derivation, verified against rustdesk/src/client.rs:
 *   step1 = SHA256(password_bytes ‖ salt_utf8)
 *   final = SHA256(step1 ‖ challenge_utf8)
 * `final` is sent as LoginRequest.password.
 */
object RustDeskAuth {
    fun hashPassword(password: ByteArray, salt: String, challenge: String): ByteArray {
        val step1 = sha256(password + salt.toByteArray(Charsets.UTF_8))
        return sha256(step1 + challenge.toByteArray(Charsets.UTF_8))
    }

    private fun sha256(input: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(input)
}

/** Agrees on a key with the PC, then encrypts and decrypts everything after that. */
interface SecureChannel {
    fun establishAsInitiator(signedId: ByteArray, peerSignPk: ByteArray): RustDeskSecureChannel.PublicKeyMaterial
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(cipher: ByteArray): ByteArray
}

/**
 * The NaCl secure channel used after the TCP/relay socket is up, modelled on RustDesk's classic
 * (kx_version 0) handshake:
 *
 *  1. The peer (controlled side) sends `Message{signed_id}` where `signed_id.id` is its Curve25519
 *     box public key, signed with its Ed25519 key. We already hold that Ed25519 public key from the
 *     rendezvous response (`pk`).
 *  2. We `cryptoSignOpen` to recover the peer's box public key, generate a random secretbox key,
 *     seal it to the peer with `crypto_box` (our ephemeral box keypair), and send
 *     `Message{public_key{asymmetric_value = our box pk, symmetric_value = sealed key}}`.
 *  3. From then on every message body is `crypto_secretbox`-sealed with the shared key, one
 *     monotonic 24-byte little-endian nonce counter per direction.
 *
 * NOTE: the per-direction nonce start value and the box-seal nonce are the two constants most
 * likely to need adjustment against a live peer (RustDesk's `Encrypt`); they are isolated here and
 * documented so a single live test pins them down. The sign/box/secretbox primitives themselves are
 * exercised by [net.ultraremote.app.protocol.rustdesk] unit tests.
 */
class RustDeskSecureChannel(
    private val sodium: LazySodiumAndroid = LazySodiumAndroid(SodiumAndroid()),
) : SecureChannel {
    private var sharedKey: ByteArray? = null
    // RustDesk (tcp.rs Encrypt): per-direction u64 seqnum, incremented BEFORE each op (first = 1);
    // the 24-byte secretbox nonce is seqnum as little-endian u64 in bytes 0..8, the rest zero.
    private var sendSeq = 0L
    private var recvSeq = 0L

    private fun nonceFor(seq: Long): ByteArray {
        val n = ByteArray(SecretBox.NONCEBYTES)
        for (i in 0 until 8) n[i] = ((seq ushr (8 * i)) and 0xFF).toByte()
        return n
    }

    val isSecure: Boolean get() = sharedKey != null

    /**
     * The `pk` field in a PunchHoleResponse/RelayResponse from a keyed server is the peer's identity
     * signed by the server: `sign(IdPk{id, pk}, server_sk)`. Verify it with the server's Ed25519
     * public key and return the opened bytes (an `IdPk` protobuf), from which the caller reads the
     * peer's real sign public key.
     */
    fun openServerSigned(signed: ByteArray, serverSignPk: ByteArray): ByteArray {
        require(serverSignPk.size == Sign.PUBLICKEYBYTES) { "server key must decode to 32 bytes" }
        require(signed.size > Sign.BYTES) { "signed pk too short" }
        val opened = ByteArray(signed.size - Sign.BYTES)
        check(
            (sodium as Sign.Native).cryptoSignOpen(opened, signed, signed.size.toLong(), serverSignPk)
        ) { "server signature on peer pk failed to verify" }
        return opened
    }

    /**
     * Verify the peer's SignedId with its Ed25519 public key, establish the shared key, and return
     * the `asymmetric_value` / `symmetric_value` pair to put in the outgoing PublicKey message.
     *
     * @param signedId raw bytes of `SignedId.id` (the signed box public key).
     * @param peerSignPk the peer's Ed25519 public key from the rendezvous `pk` field (32 bytes).
     */
    override fun establishAsInitiator(signedId: ByteArray, peerSignPk: ByteArray): PublicKeyMaterial {
        require(peerSignPk.size == Sign.PUBLICKEYBYTES) { "peer sign pk must be 32 bytes" }

        // 1. Open the signature, then parse the payload as an IdPk protobuf and read its box pk
        //    (matches rustdesk decode_id_pk_dtls: IdPk::parse_from_bytes(sign::verify(...)).pk).
        require(signedId.size > Sign.BYTES) { "signed_id too short" }
        val opened = ByteArray(signedId.size - Sign.BYTES)
        val ok = (sodium as Sign.Native)
            .cryptoSignOpen(opened, signedId, signedId.size.toLong(), peerSignPk)
        check(ok) { "SignedId signature verification failed (peer identity not trusted)" }
        val peerBoxPk = net.ultraremote.app.proto.IdPk.parseFrom(opened).pk.toByteArray()
        require(peerBoxPk.size == Box.PUBLICKEYBYTES) { "peer box pk must be 32 bytes" }

        // 2. Our ephemeral box keypair.
        val ourBoxPk = ByteArray(Box.PUBLICKEYBYTES)
        val ourBoxSk = ByteArray(Box.SECRETKEYBYTES)
        check((sodium as Box.Native).cryptoBoxKeypair(ourBoxPk, ourBoxSk)) { "box keypair failed" }

        // 3. Fresh secretbox session key.
        val key = ByteArray(SecretBox.KEYBYTES).also { SecureRandom().nextBytes(it) }

        // 4. Seal the key to the peer: crypto_box_easy(key, nonce0, peerBoxPk, ourBoxSk).
        val boxNonce = ByteArray(Box.NONCEBYTES) // zero nonce; one-shot with an ephemeral keypair
        val sealed = ByteArray(key.size + Box.MACBYTES)
        check(
            (sodium as Box.Native)
                .cryptoBoxEasy(sealed, key, key.size.toLong(), boxNonce, peerBoxPk, ourBoxSk)
        ) { "sealing session key failed" }

        sharedKey = key
        return PublicKeyMaterial(asymmetricValue = ourBoxPk, symmetricValue = sealed)
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val key = sharedKey ?: error("secure channel not established")
        sendSeq += 1
        val out = ByteArray(plain.size + SecretBox.MACBYTES)
        check(
            (sodium as SecretBox.Native)
                .cryptoSecretBoxEasy(out, plain, plain.size.toLong(), nonceFor(sendSeq), key)
        ) { "encrypt failed" }
        return out
    }

    override fun decrypt(cipher: ByteArray): ByteArray {
        val key = sharedKey ?: error("secure channel not established")
        recvSeq += 1
        val out = ByteArray(cipher.size - SecretBox.MACBYTES)
        check(
            (sodium as SecretBox.Native)
                .cryptoSecretBoxOpenEasy(out, cipher, cipher.size.toLong(), nonceFor(recvSeq), key)
        ) { "decrypt failed (bad key or nonce desync)" }
        return out
    }

    data class PublicKeyMaterial(val asymmetricValue: ByteArray, val symmetricValue: ByteArray)
}
