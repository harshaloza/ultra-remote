package net.ultraremote.app.lock

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Passwords of PCs, encrypted with a key that never leaves the phone's secure hardware. Android lets
 * the key be used once per fingerprint, both to save a password and to read it. It destroys the key
 * when a fingerprint is added to the phone.
 */
class PasswordVault(private val context: Context) {
    private val prefs = context.getSharedPreferences("locked_passwords", Context.MODE_PRIVATE) // see xml/backup_rules

    /** Before Android 11 a key can't be asked to accept only strong biometrics. */
    val usable: Boolean
        get() = Build.VERSION.SDK_INT >= 30 && context.getSystemService(BiometricManager::class.java)
            ?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    /** The IDs of the PCs whose password is saved. */
    fun ids(): Set<String> = prefs.all.keys.toSet()

    fun put(partnerId: String, sealed: String) = prefs.edit().putString(partnerId, sealed).apply()
    fun forget(partnerId: String) = prefs.edit().remove(partnerId).apply()
    fun forgetAllBut(partnerIds: Set<String>) = (ids() - partnerIds).forEach(::forget)

    /** For saving a password, once the fingerprint is given. */
    @RequiresApi(30)
    fun lockingCipher(): Cipher = try {
        cipher().apply { init(Cipher.ENCRYPT_MODE, key() ?: newKey()) }
    } catch (e: KeyPermanentlyInvalidatedException) {
        forgetAllBut(emptySet()) // nothing can read these any more
        cipher().apply { init(Cipher.ENCRYPT_MODE, newKey()) }
    }

    /** For reading a saved password, once the fingerprint is given. Null if it can never be read again; then it is forgotten. */
    @RequiresApi(30)
    fun unlockingCipher(partnerId: String): Cipher? = try {
        val sealed = checkNotNull(sealed(partnerId))
        cipher().apply { init(Cipher.DECRYPT_MODE, checkNotNull(key()), GCMParameterSpec(128, LockedPassword.iv(sealed))) }
    } catch (e: KeyPermanentlyInvalidatedException) {
        forgetAllBut(emptySet())
        null
    } catch (e: Exception) {
        forget(partnerId)
        null
    }

    fun sealed(partnerId: String): String? = prefs.getString(partnerId, null)

    private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")
    private fun key() = KeyStore.getInstance(STORE).run { load(null); getKey(KEY, null) as SecretKey? }

    @RequiresApi(30)
    private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
        init(
            KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG) // 0: every single time
                .setInvalidatedByBiometricEnrollment(true)
                .build()
        )
        generateKey()
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val KEY = "pc_passwords"
    }
}
