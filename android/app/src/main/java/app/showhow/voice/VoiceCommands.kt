package app.showhow.voice

sealed interface MidSessionCommand {
    data object Stop : MidSessionCommand
    data object Repeat : MidSessionCommand
    data class Utterance(val text: String) : MidSessionCommand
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

    fun classify(rawText: String): MidSessionCommand {
        val norm = rawText
            .trim()
            .lowercase()
            .replace(Regex("[।.,!?]+$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (norm.isEmpty()) return MidSessionCommand.Utterance("")
        if (norm in STOP_PHRASES) return MidSessionCommand.Stop
        if (norm in REPEAT_PHRASES) return MidSessionCommand.Repeat
        return MidSessionCommand.Utterance(rawText.trim())
    }
}
