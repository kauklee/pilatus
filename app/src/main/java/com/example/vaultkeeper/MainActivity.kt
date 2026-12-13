package com.example.vaultkeeper

import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.fragment.app.FragmentActivity
import java.io.File

// FragmentActivity (not just ComponentActivity) is what the fingerprint dialog needs.
class MainActivity : FragmentActivity() {

    private lateinit var manager: VaultManager

    private val handler = Handler(Looper.getMainLooper())
    private val lockRunnable = Runnable { manager.lock() }
    private var pickerOpen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Blocks screenshots, screen recording and the recent-apps thumbnail.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))

        manager = VaultManager(File(filesDir, "vault.json"))

        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Palette.primary)) {
                VaultApp(manager, this@MainActivity)
            }
        }
    }

    /** Fingerprint check; on phones with no fingerprint set up, asks for the master key instead. */
    fun requireAuth(reason: String, onOk: () -> Unit) {
        if (Biometrics.isAvailable(this)) {
            Biometrics.prompt(this, "Verify your fingerprint", reason) { ok -> if (ok) onOk() }
        } else {
            manager.masterGate = VaultManager.MasterGate(reason, onOk)
        }
    }

    /**
     * Call right before opening the system file picker (Google Drive, Downloads, ...).
     * The picker is another screen, so without this the app would lock itself the moment it
     * opens. As a safety net the vault still locks after a few minutes if the picker is left open.
     */
    fun beginPicker() {
        pickerOpen = true
        handler.removeCallbacks(lockRunnable)
        handler.postDelayed(lockRunnable, PICKER_TIMEOUT_MS)
    }

    /** Call when the picker has returned (even if the user cancelled). */
    fun endPicker() {
        pickerOpen = false
        handler.removeCallbacks(lockRunnable)
    }

    // Lock as soon as the app leaves the screen.
    override fun onStop() {
        super.onStop()
        if (!Biometrics.busy && !pickerOpen) manager.lock()
    }

    private companion object {
        const val PICKER_TIMEOUT_MS = 3 * 60 * 1000L
    }
}
