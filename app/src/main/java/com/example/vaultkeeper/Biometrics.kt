package com.example.vaultkeeper

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/** Thin wrapper around the system fingerprint dialog. */
object Biometrics {
    /**
     * True while the fingerprint dialog is up (and for a moment after). Some phones report the
     * app as stopped while the dialog shows, and the app must not auto-lock because of that.
     */
    @Volatile
    var busy = false
        private set

    private val handler = Handler(Looper.getMainLooper())

    private const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_WEAK

    /** False when the phone has no fingerprint sensor or no fingerprint is enrolled. */
    fun isAvailable(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    /** Shows the dialog. [onResult] is called once on the main thread: true = verified. */
    fun prompt(activity: FragmentActivity, title: String, subtitle: String, onResult: (Boolean) -> Unit) {
        busy = true
        var finished = false

        fun finish(ok: Boolean) {
            if (finished) return
            finished = true
            handler.postDelayed({ busy = false }, 800)
            onResult(ok)
        }

        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                finish(true)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                finish(false)
            }
        }

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(AUTHENTICATORS)
            .build()

        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback).authenticate(info)
    }
}
