package app.showhow.voice

sealed interface MidSessionCommand {
    data object Stop : MidSessionCommand
    data object Repeat : MidSessionCommand
    data class Utterance(val text: String) : MidSessionCommand
}

enum class ConsentReply {
    YES,
    NO,
    OTHER,
}

/**
 * Fast local classifier for live-call mid-session utterances so "stop" and "repeat"
 * execute instantly without a network round-trip.
 */
object VoiceCommands {
    private val STOP_PHRASES = setOf(
        "stop",
        "end",
        "end call",
        "cancel",
        "done",
        "ho gaya",
        "hogaya",
        "हो गया",
        "ruk jao",
        "ruko",
        "rok do",
        "roko",
        "रोको",
        "रोक दो",
        "रुक जाओ",
        "रुको",
        "band karo",
        "band kar do",
        "बंद करो",
        "बंद कर दो",
        "bas",
        "बस",
    )

    private val REPEAT_PHRASES = setOf(
        "repeat",
        "say it again",
        "say again",
        "again",
        "what",
        "dobara",
        "dobara bolo",
        "dobara sunao",
        "dobara sunaiye",
        "दोबारा",
        "दोबारा बोलो",
        "दोबारा सुनाइए",
        "phir se",
        "fir se",
        "phir se bolo",
        "फिर से",
        "फिर से बोलो",
        "kya kaha",
        "क्या कहा",
    )

    private val YES_PHRASES = setOf(
        "yes", "yeah", "yep", "yup", "ok", "okay", "sure", "alright", "please",
        "yes please", "do it", "show me", "go ahead", "start", "let's do it", "lets do it",
        "haan", "ha", "han", "haanji", "hanji", "ji", "ji haan", "theek hai", "thik hai",
        "karo", "kar do", "chalo", "dikhao", "dikhaiye", "haan karo", "haan dikhao", "haan dikhaiye",
        "हाँ", "हां", "जी", "जी हाँ", "ठीक है", "करो", "कर दो", "चलो", "दिखाओ", "दिखाइए",
        "होय", "हो", "आहे", "करा",
        "ஆமாம்", "ஆம்", "சரி",
        "అవును", "సరే",
        "ಹೌದು", "ಸರಿ",
        "അതെ", "ശരി",
        "হ্যাঁ", "ঠিক আছে",
        "હા", "સારું",
        "ਹਾਂ", "ਠੀਕ ਹੈ",
        "ହଁ", "ଠିକ୍ ଅଛି",
    )

    private val NO_PHRASES = setOf(
        "no", "nope", "nah", "no thanks", "not now", "cancel", "leave it", "skip",
        "nahi", "nahin", "na", "mat", "mat karo", "rehne do", "chhodo", "chodo",
        "नहीं", "नही", "ना", "मत", "मत करो", "रहने दो", "छोड़ो",
        "नाही", "नको",
        "இல்லை", "வேண்டாம்",
        "కాదు", "వద్దు",
        "ಇಲ್ಲ", "ಬೇಡ",
        "ഇല്ല", "വേണ്ട",
        "না",
        "ના",
        "ਨਹੀਂ",
        "ନା",
    )

    private fun normalize(rawText: String): String =
        rawText
            .trim()
            .lowercase()
            .replace(Regex("[।.,!?]+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun classify(rawText: String): MidSessionCommand {
        val norm = normalize(rawText)
        if (norm.isEmpty()) return MidSessionCommand.Utterance("")
        if (norm in STOP_PHRASES) return MidSessionCommand.Stop
        if (norm in REPEAT_PHRASES) return MidSessionCommand.Repeat
        return MidSessionCommand.Utterance(rawText.trim())
    }

    /**
     * Classifies a user's spoken or typed reply to a diagnostic consent prompt
     * ("Should we free up space by deleting large WhatsApp files?").
     */
    fun classifyConsent(rawText: String): ConsentReply {
        val norm = normalize(rawText)
        if (norm.isEmpty()) return ConsentReply.OTHER
        if (norm in YES_PHRASES) return ConsentReply.YES
        if (norm in NO_PHRASES) return ConsentReply.NO
        val tokens = norm.split(' ')
        if (tokens.size <= 4) {
            if (tokens.any { it in NO_PHRASES }) return ConsentReply.NO
            if (tokens.any { it in YES_PHRASES }) return ConsentReply.YES
        }
        return ConsentReply.OTHER
    }
}
