package com.verbatim.recorder.ui

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.verbatim.recorder.Graph
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Small vibrations for key moments (respects the Haptics setting). */
object Haptics {
    enum class Kind { START, STOP, TICK, MARK, REJECT }

    fun perform(view: View, kind: Kind) {
        if (!Graph.settings.haptics.value) return
        val c = when (kind) {
            Kind.START -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS
            Kind.STOP -> HapticFeedbackConstants.LONG_PRESS
            Kind.TICK -> HapticFeedbackConstants.CLOCK_TICK
            Kind.MARK -> HapticFeedbackConstants.VIRTUAL_KEY
            Kind.REJECT -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(c)
    }
}

/** A message with an optional Undo action, shown as a snackbar by the root screen. */
data class UndoEvent(val message: String, val actionLabel: String? = null, val action: (() -> Unit)? = null)

object UndoBus {
    val events = MutableSharedFlow<UndoEvent>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    fun show(message: String, actionLabel: String? = S(R.string.undo), action: (() -> Unit)? = null) {
        events.tryEmit(UndoEvent(message, actionLabel, action))
    }
}

/**
 * Fingerprint / face / PIN lock. Locks when the app comes back after 30 s in the
 * background, and gates the "Private" recordings view separately.
 */
object AppLock {
    private const val GRACE_MS = 30_000L
    private val _locked = MutableStateFlow(true)
    val locked: StateFlow<Boolean> = _locked
    private val _privateVisible = MutableStateFlow(false)
    val privateVisible: StateFlow<Boolean> = _privateVisible
    private var backgroundedAt = 0L
    private var firstStart = true

    fun onStart() {
        if (!Graph.settings.appLock.value) { _locked.value = false; return }
        if (firstStart || SystemClock.elapsedRealtime() - backgroundedAt > GRACE_MS) _locked.value = true
        firstStart = false
    }

    fun onStop() {
        backgroundedAt = SystemClock.elapsedRealtime()
        _privateVisible.value = false
    }

    fun hidePrivate() { _privateVisible.value = false }

    private const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL

    fun canAuthenticate(activity: FragmentActivity): Boolean =
        BiometricManager.from(activity).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    fun authenticate(activity: FragmentActivity, title: String, onResult: (Boolean) -> Unit) {
        if (!canAuthenticate(activity)) { onResult(true); return } // no screen lock set up: nothing to check against
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onResult(false)
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle("Verbatim")
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build()
        )
    }

    fun unlockApp(activity: FragmentActivity) = authenticate(activity, S(R.string.unlock_verbatim)) { ok -> if (ok) _locked.value = false }

    fun showPrivate(activity: FragmentActivity) = authenticate(activity, S(R.string.show_private_recordings)) { ok -> if (ok) _privateVisible.value = true }
}
