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

enum class PracticeCommand {
    REPEAT,
    SLOWER,
    STOP,
    RESTART,
    YES,
    NO,
    SCAM_DECLINE,
    SCAM_FALL,
    NONE,
}

/**
 * Fast local classifier for live-call mid-session utterances and practice-lesson commands
 * so lesson controls run 100% on-device with zero model calls.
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
        "kya bola",
        "क्या बोला",
    )

    private val SLOWER_PHRASES = setOf(
        "slower",
        "speak slowly",
        "slow down",
        "where",
        "where is it",
        "i am confused",
        "confused",
        "dheere bolo",
        "dhire bolo",
        "धीरे बोलो",
        "samajh nahi aaya",
        "samajh nahin aaya",
        "समझ नहीं आया",
        "kahan hai",
        "kaha hai",
        "कहाँ है",
        "कहां है",
    )

    private val RESTART_PHRASES = setOf(
        "restart",
        "start over",
        "from the beginning",
        "shuru se",
        "शुरू से",
        "phir se shuru karo",
        "fir se shuru karo",
        "फिर से शुरू करो",
    )

    private val YES_PHRASES = setOf(
        "yes", "yeah", "yep", "yup", "ok", "okay", "sure", "alright", "please",
        "yes please", "do it", "show me", "go ahead", "start", "let's do it", "lets do it",
        "again", "one more time", "ek baar aur", "एक बार और",
        "haan", "ha", "han", "haanji", "hanji", "haan ji", "ji", "ji haan", "theek hai", "thik hai",
        "karo", "kar do", "chalo", "sikhao", "dikhao", "dikhaiye", "haan karo", "haan dikhao", "haan dikhaiye",
        "हाँ", "हां", "हां जी", "हाँ जी", "जी", "जी हाँ", "ठीक है", "करो", "कर दो", "चलो", "सिखाओ", "दिखाओ", "दिखाइए",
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
        "i am ready", "im ready", "ready", "taiyar hoon", "तैयार हूँ",
        "nahi", "nahin", "na", "mat", "mat karo", "rehne do", "baad mein", "chhodo", "chodo",
        "नहीं", "नही", "ना", "मत", "मत करो", "रहने दो", "बाद में", "छोड़ो",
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

    private val SCAM_DECLINE_PHRASES = setOf(
        "decline",
        "i will decline",
        "reject",
        "do not enter",
        "no",
        "nahi",
        "nahin",
        "mana karunga",
        "mana karoonga",
        "mana karo",
        "nahi dalunga",
        "nahi daalunga",
        "मना करूँगा",
        "मना करूंगा",
        "नहीं डालूँगा",
        "नहीं डालूंगा",
        "मना करो",
        "नहीं",
    )

    private val SCAM_FALL_PHRASES = setOf(
        "enter pin",
        "i will enter pin",
        "take money",
        "yes",
        "haan",
        "pin dalunga",
        "pin daalunga",
        "haan dalunga",
        "paise le lunga",
        "PIN डालूँगा",
        "pin डालूँगा",
        "पिन डालूँगा",
        "पिन डालूंगा",
        "हाँ डालूँगा",
        "हां डालूंगा",
        "पैसे ले लूँगा",
        "पैसे ले लूंगा",
        "हाँ",
        "हां",
    )

    private fun normalize(rawText: String): String =
        rawText
            .trim()
            .lowercase()
            .replace(Regex("""[^\p{L}\p{N}\p{M}\s]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun matchesFuzzy(norm: String, candidates: Set<String>): Boolean {
        if (norm.isEmpty()) return false
        if (norm in candidates) return true
        val tokens = norm.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty() || tokens.size > 6) return false
        val tokenSet = tokens.toSet()
        for (cand in candidates) {
            val cNorm = normalize(cand)
            if (cNorm.isEmpty()) continue
            if (norm == cNorm) return true
            val candTokens = cNorm.split(' ').filter { it.isNotEmpty() }
            if (candTokens.isEmpty()) continue
            // Require >= 0.80 token overlap against the candidate AND guard short phrases from noisy rambling.
            val matched = candTokens.count { it in tokenSet }
            val recall = matched.toDouble() / candTokens.size.toDouble()
            val precision = matched.toDouble() / tokenSet.size.toDouble()
            if (recall >= 0.80 && precision >= 0.50) return true
        }
        return false
    }

    fun classify(rawText: String): MidSessionCommand {
        val norm = normalize(rawText)
        if (norm.isEmpty()) return MidSessionCommand.Utterance("")
        if (norm in STOP_PHRASES) return MidSessionCommand.Stop
        if (norm in REPEAT_PHRASES) return MidSessionCommand.Repeat
        return MidSessionCommand.Utterance(rawText.trim())
    }

    /**
     * Classifies a spoken/typed reply during a Practice Payments session (Spec 07).
     * Context-gated: YES/NO only trigger when [questionPending] is true;
     * SCAM_DECLINE/SCAM_FALL only trigger when [scamDrillPending] is true.
     */
    fun classifyPractice(
        rawText: String,
        questionPending: Boolean,
        scamDrillPending: Boolean,
    ): PracticeCommand {
        val norm = normalize(rawText)
        if (norm.isEmpty()) return PracticeCommand.NONE
        if (matchesFuzzy(norm, STOP_PHRASES)) return PracticeCommand.STOP
        if (matchesFuzzy(norm, RESTART_PHRASES)) return PracticeCommand.RESTART
        if (matchesFuzzy(norm, SLOWER_PHRASES)) return PracticeCommand.SLOWER
        if (matchesFuzzy(norm, REPEAT_PHRASES)) return PracticeCommand.REPEAT
        if (scamDrillPending) {
            if (matchesFuzzy(norm, SCAM_DECLINE_PHRASES)) return PracticeCommand.SCAM_DECLINE
            if (matchesFuzzy(norm, SCAM_FALL_PHRASES)) return PracticeCommand.SCAM_FALL
        }
        if (questionPending) {
            if (matchesFuzzy(norm, NO_PHRASES)) return PracticeCommand.NO
            if (matchesFuzzy(norm, YES_PHRASES)) return PracticeCommand.YES
        }
        return PracticeCommand.NONE
    }

    /**
     * Classifies a user's spoken or typed reply to a diagnostic consent prompt.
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
