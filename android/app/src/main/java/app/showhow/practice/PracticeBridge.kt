package app.showhow.practice

import android.os.Handler
import android.os.Looper
import app.showhow.PracticeOfferMode
import app.showhow.ScreenSnapshot
import java.lang.ref.WeakReference

/**
 * Pure-Kotlin self-package allowlist guard (DEC-013 refinement):
 * Showhow ignores all `app.showhow` accessibility events/snapshots EXCEPT
 * when [PracticePayActivity] is in the foreground and the snapshot belongs to a practice screen.
 */
object PracticeGuard {
    private val PRACTICE_ROOT_IDS = setOf(
        "app.showhow:id/practice_home_root",
        "app.showhow:id/practice_chat_root",
        "app.showhow:id/practice_amount_root",
        "app.showhow:id/practice_confirm_root",
        "app.showhow:id/practice_pin_root",
        "app.showhow:id/practice_success_anchor",
        "app.showhow:id/practice_scam_root",
        "app.showhow:id/practice_scam_declined_anchor",
    )

    fun shouldProcessSelfPackageEvent(isPracticeForeground: Boolean): Boolean =
        isPracticeForeground

    fun shouldProcessSelfPackageSnapshot(
        isPracticeForeground: Boolean,
        snapshot: ScreenSnapshot,
    ): Boolean {
        if (!isPracticeForeground) return false
        return snapshot.elements.any { it.viewId in PRACTICE_ROOT_IDS }
    }
}

/**
 * Pure-Kotlin in-memory keypad buffer for practice amount and PIN.
 * Holds digits strictly in RAM and zeroes/clears them on wipe() / onDestroy().
 */
class PracticeKeypadBuffer(private val maxLength: Int) {
    private val digits = StringBuilder(maxLength)

    val value: String
        get() = digits.toString()

    val length: Int
        get() = digits.length

    fun appendDigit(digit: Char, stripLeadingZero: Boolean = false): String {
        if (digit !in '0'..'9') return value
        if (stripLeadingZero && digits.length == 1 && digits[0] == '0') {
            digits.setCharAt(0, digit)
            return value
        }
        if (digits.length < maxLength) {
            digits.append(digit)
        }
        return value
    }

    fun backspace(): String {
        if (digits.isNotEmpty()) {
            digits.deleteCharAt(digits.length - 1)
        }
        return value
    }

    fun clear() {
        for (i in 0 until digits.length) {
            digits.setCharAt(i, '\u0000')
        }
        digits.setLength(0)
    }

    companion object {
        const val PRACTICE_PIN = "1234"
    }
}

interface PracticeHost {
    fun onVoiceRestartLesson()
    fun onVoiceStartSoloRun()
    fun onVoiceStartScamDrill()
    fun onVoiceDeclineScam()
    fun onVoiceFallForScamTrap()
    fun onVoiceOpenRecap()
    fun onVoiceClosePractice()
}

/**
 * Lightweight main-thread bridge between [ShowhowService] voice commands and [PracticePayActivity].
 */
object PracticeBridge {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var hostRef: WeakReference<PracticeHost>? = null

    fun attach(host: PracticeHost) {
        hostRef = WeakReference(host)
    }

    fun detach(host: PracticeHost) {
        if (hostRef?.get() === host) {
            hostRef = null
        }
    }

    fun dispatch(action: PracticeHost.() -> Unit) {
        mainHandler.post {
            hostRef?.get()?.action()
        }
    }

    var currentOfferMode: PracticeOfferMode = PracticeOfferMode.DO_NOW
    var currentRelationWord: RelationWord? = null
}
