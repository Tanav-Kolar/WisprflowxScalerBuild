package app.showhow.voice

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.showhow.Hint
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

interface Speaker {
    val id: String
    fun speak(hint: Hint)
    fun stop()
}

/**
 * Pure-Kotlin speak-only-on-change guard (Spec 04).
 * Prevents re-speaking when the highlight ring merely repositions on scroll, while still
 * speaking whenever the step id OR the effective bilingual message changes (e.g. clipped target
 * transitioning from scroll prompt to step hint).
 */
class SpeakDeduper {
    private var lastKey: String? = null

    fun shouldSpeak(key: String, hint: Hint): Boolean {
        val signature = "$key|${hint.hi}|${hint.en}"
        if (signature == lastKey) return false
        lastKey = signature
        return true
    }

    fun reset() {
        lastKey = null
    }
}

/**
 * On-device Android TextToSpeech (default Speaker, Spec 04).
 * - Uses USAGE_ASSISTANCE_ACCESSIBILITY so speech is heard over the app underneath.
 * - Speaks Hindi at 0.85x speed when Hindi voice data is installed; otherwise falls back to
 *   English and sets [hindiVoiceAvailable] = false so MainActivity shows an install note.
 */
class AndroidTts(context: Context) : Speaker {
    companion object {
        const val ID = "ondevice:android_tts"
        const val HINDI_SPEECH_RATE = 0.85f
    }

    override val id: String = ID

    @Volatile
    private var ready = false
    @Volatile
    private var hindiAvailable = true
    private val speakingFlag = AtomicBoolean(false)
    private val utteranceCounter = AtomicLong(0L)
    private val pendingCallbacks = ConcurrentHashMap<String, () -> Unit>()
    @Volatile
    private var queuedBeforeReady: Pair<Hint, (() -> Unit)?>? = null

    /** Observable for MainActivity to display a one-line Hindi voice-pack note if absent. */
    var hindiVoiceAvailable by mutableStateOf(true)
        private set

    val isSpeaking: Boolean
        get() = speakingFlag.get()

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            configureEngine()
            ready = true
            queuedBeforeReady?.let { (hint, cb) ->
                queuedBeforeReady = null
                speak(hint, cb)
            }
        }
    }

    private fun configureEngine() {
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                speakingFlag.set(true)
            }

            override fun onDone(utteranceId: String?) {
                speakingFlag.set(false)
                utteranceId?.let { pendingCallbacks.remove(it)?.invoke() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                speakingFlag.set(false)
                utteranceId?.let { pendingCallbacks.remove(it)?.invoke() }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                speakingFlag.set(false)
                utteranceId?.let { pendingCallbacks.remove(it)?.invoke() }
            }
        })

        val hiLocale = Locale.Builder().setLanguage("hi").setRegion("IN").build()
        val hiRes = tts.isLanguageAvailable(hiLocale)
        if (hiRes >= TextToSpeech.LANG_AVAILABLE) {
            tts.language = hiLocale
            tts.setSpeechRate(HINDI_SPEECH_RATE)
            hindiAvailable = true
            hindiVoiceAvailable = true
        } else {
            tts.language = Locale.US
            tts.setSpeechRate(0.95f)
            hindiAvailable = false
            hindiVoiceAvailable = false
        }
    }

    override fun speak(hint: Hint) {
        speak(hint, onDone = null)
    }

    fun speak(hint: Hint, onDone: (() -> Unit)?) {
        val text = if (hindiAvailable) {
            hint.hi.ifBlank { hint.en }
        } else {
            hint.en.ifBlank { hint.hi }
        }
        if (text.isBlank()) {
            onDone?.invoke()
            return
        }
        if (!ready) {
            queuedBeforeReady = hint to onDone
            return
        }
        val uid = "sh_${utteranceCounter.incrementAndGet()}"
        pendingCallbacks.clear()
        if (onDone != null) {
            pendingCallbacks[uid] = onDone
        }
        speakingFlag.set(true)
        val params = Bundle()
        val result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, uid)
        if (result != TextToSpeech.SUCCESS) {
            speakingFlag.set(false)
            pendingCallbacks.remove(uid)?.invoke()
        }
    }

    override fun stop() {
        queuedBeforeReady = null
        pendingCallbacks.clear()
        speakingFlag.set(false)
        runCatching { tts.stop() }
    }

    fun shutdown() {
        stop()
        runCatching { tts.shutdown() }
    }
}
