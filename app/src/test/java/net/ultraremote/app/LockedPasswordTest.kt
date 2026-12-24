package net.ultraremote.app

import net.ultraremote.app.lock.LockedPassword
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/** With an ordinary key in place of the phone's. */
class LockedPasswordTest {
    private fun newKey() = KeyGenerator.getInstance("AES").run { init(256); generateKey() }
    private val key = newKey()

    private fun seal(id: String, password: String) =
        LockedPassword.seal(Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }, id, password)

    private fun open(id: String, sealed: String, with: javax.crypto.SecretKey = key) = LockedPassword.open(
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, with, GCMParameterSpec(128, LockedPassword.iv(sealed))) }, id, sealed,
    )

    @Test fun a_locked_password_comes_back_unchanged() {
        for (password in listOf("test-only", "with space : colon", "पासवर्ड🔑")) assertEquals(password, open("123", seal("123", password)))
    }

    @Test fun it_is_not_readable_and_never_looks_the_same() {
        val a = seal("123", "test-only")
        assertFalse(a.contains("test-only"))
        assertNotEquals(a, seal("123", "test-only"))
    }

    @Test fun it_opens_only_for_its_own_pc_and_key_and_unchanged() {
        val a = seal("123", "test-only")
        assertThrows(GeneralSecurityException::class.java) { open("124", a) }
        assertThrows(GeneralSecurityException::class.java) { open("123", a, newKey()) }
        val i = a.indexOf(':') + 1
        assertThrows(GeneralSecurityException::class.java) { open("123", a.replaceRange(i, i + 1, if (a[i] == 'A') "B" else "A")) }
    }
}
