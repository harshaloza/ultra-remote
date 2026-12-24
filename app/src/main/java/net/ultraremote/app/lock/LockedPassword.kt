package net.ultraremote.app.lock

import java.util.Base64
import javax.crypto.Cipher

/** The stored form of a locked password: "iv:encrypted", tied to the PC it is for. */
object LockedPassword {
    fun seal(cipher: Cipher, partnerId: String, password: String): String {
        cipher.updateAAD(partnerId.toByteArray())
        val locked = cipher.doFinal(password.toByteArray())
        return Base64.getEncoder().run { "${encodeToString(cipher.iv)}:${encodeToString(locked)}" }
    }

    /** @throws java.security.GeneralSecurityException if it was changed, or belongs to another PC. */
    fun open(cipher: Cipher, partnerId: String, sealed: String): String {
        cipher.updateAAD(partnerId.toByteArray())
        return String(cipher.doFinal(Base64.getDecoder().decode(sealed.substringAfter(':'))))
    }

    fun iv(sealed: String): ByteArray = Base64.getDecoder().decode(sealed.substringBefore(':'))
}
