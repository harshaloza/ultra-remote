package net.ultraremote.app.lock

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import javax.crypto.Cipher

/**
 * Android's own fingerprint question. The app never sees the fingerprint; it only gets [cipher] back, ready to use once.
 *
 * @param context the activity.
 * @param onOther the button under it, named [other], was pressed.
 * @param onProblem with Android's explanation, such as too many tries. Not called when the user just closes it.
 */
@RequiresApi(30)
fun askFingerprint(
    context: Context, title: String, subtitle: String, other: String, cipher: Cipher,
    onOther: () -> Unit = {}, onProblem: (String) -> Unit, onDone: (Cipher) -> Unit,
) {
    val main = context.mainExecutor
    BiometricPrompt.Builder(context)
        .setTitle(title)
        .setSubtitle(subtitle)
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        .setNegativeButton(other, main) { _, _ -> onOther() }
        .setConfirmationRequired(false)
        .build()
        .authenticate(
            BiometricPrompt.CryptoObject(cipher), CancellationSignal(), main,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    result.cryptoObject?.cipher?.let(onDone)
                }

                override fun onAuthenticationError(code: Int, text: CharSequence?) {
                    if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED) {
                        onProblem(text?.toString() ?: "The fingerprint can't be used now.")
                    }
                }
            },
        )
}
