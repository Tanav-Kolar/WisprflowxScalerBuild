package app.showhow.practice

import app.showhow.Hint
import app.showhow.PracticeOfferMode
import app.showhow.Prefs

data class RelationWord(val hi: String, val en: String)

/**
 * Pure-Kotlin copy, relation-word extraction, and privacy-safe wrong-tap formatting
 * for Spec 07 Practice Payments.
 */
object PracticeCopy {
    private val RELATION_MAP: Map<String, RelationWord> = mapOf(
        "भाई" to RelationWord("भाई", "your brother"),
        "bhai" to RelationWord("भाई", "your brother"),
        "brother" to RelationWord("भाई", "your brother"),
        "बेटा" to RelationWord("बेटा", "your son"),
        "beta" to RelationWord("बेटा", "your son"),
        "son" to RelationWord("बेटा", "your son"),
        "बेटी" to RelationWord("बेटी", "your daughter"),
        "beti" to RelationWord("बेटी", "your daughter"),
        "daughter" to RelationWord("बेटी", "your daughter"),
        "बहन" to RelationWord("बहन", "your sister"),
        "behen" to RelationWord("बहन", "your sister"),
        "bahan" to RelationWord("बहन", "your sister"),
        "sister" to RelationWord("बहन", "your sister"),
        "बहू" to RelationWord("बहू", "your daughter-in-law"),
        "bahu" to RelationWord("बहू", "your daughter-in-law"),
        "पोता" to RelationWord("पोता", "your grandson"),
        "pota" to RelationWord("पोता", "your grandson"),
        "grandson" to RelationWord("पोता", "your grandson"),
        "पोती" to RelationWord("पोती", "your granddaughter"),
        "poti" to RelationWord("पोती", "your granddaughter"),
        "granddaughter" to RelationWord("पोती", "your granddaughter"),
    )

    private val PUNCT_REGEX = Regex("""[^\p{L}\p{N}\p{M}\s]+""")

    /**
     * Extracts ONLY a whitelisted family relation word from masked user text.
     * Never returns a personal name or masked placeholder.
     */
    fun extractRelationWord(maskedText: String): RelationWord? {
        val norm = PUNCT_REGEX.replace(maskedText.lowercase(), " ").trim()
        if (norm.isEmpty()) return null
        val tokens = norm.split(Regex("""\s+"""))
        for (tok in tokens) {
            RELATION_MAP[tok]?.let { return it }
        }
        return null
    }

    fun offerHint(
        mode: PracticeOfferMode,
        previousSendState: Prefs.LessonState = Prefs.LessonState.NONE,
    ): Hint {
        val progressHi = when (previousSendState) {
            Prefs.LessonState.UNASSISTED -> " पिछली बार आपने बिना मदद के खुद अभ्यास पूरा किया था।"
            Prefs.LessonState.GUIDED -> " पिछली बार आपने साथ में अभ्यास पूरा किया था।"
            Prefs.LessonState.NONE -> ""
        }
        val progressEn = when (previousSendState) {
            Prefs.LessonState.UNASSISTED -> " Last time you completed the practice completely on your own."
            Prefs.LessonState.GUIDED -> " Last time you completed the guided practice."
            Prefs.LessonState.NONE -> ""
        }
        return when (mode) {
            PracticeOfferMode.DO_NOW -> Hint(
                hi = "असली पेमेंट ऐप में मैं मदद नहीं करता, आपकी सुरक्षा के लिए।$progressHi पर पहले एक बार अभ्यास कर लें? फिर आप अपने ऐप में खुद भेज पाएँगे। अभ्यास करें?",
                en = "I stay out of real payment apps to keep you safe.$progressEn Would you like a quick practice run first? Then you can pay yourself in your own app. Shall we practice?",
            )
            PracticeOfferMode.LEARN -> Hint(
                hi = "असली पेमेंट ऐप में मैं मदद नहीं करता, आपकी सुरक्षा के लिए।$progressHi पर हम सुरक्षित अभ्यास कर सकते हैं, यहाँ असली पैसे नहीं जाते। शुरू करें?",
                en = "I stay out of real payment apps to keep you safe.$progressEn We can practice safely here with zero real money. Shall we start?",
            )
        }
    }

    val offerRepromptHint = Hint(
        hi = "कोई बात नहीं, मैं सुन नहीं पाया। अभ्यास करने के लिए ‘हाँ’ या ‘नहीं’ बोलिए, या नीचे बटन दबाइए।",
        en = "No worries, I missed that. Say yes or no to practice, or tap a button below.",
    )

    val offerDeclinedHint = Hint(
        hi = "ठीक है। जब मन हो, बोलिए।",
        en = "Okay. Just call me whenever you want to practice.",
    )

    val soloOfferHint = Hint(
        hi = "बहुत बढ़िया! अब मैं घेरा हटा देता हूँ — क्या आप एक बार खुद अपने आप करके देखेंगे?",
        en = "Well done! Now I'll hide the glowing ring — would you like to try once completely on your own?",
    )

    val soloSuccessOfferScamHint = Hint(
        hi = "देखा? आपने बिना मेरी मदद के खुद पैसे भेज दिए! अब एक ज़रूरी बात सीखें — धोखा पहचानना?",
        en = "See? You sent money all by yourself without my ring! Ready to learn one vital skill — spotting a payment scam?",
    )

    val guidedOfferScamHint = Hint(
        hi = "शाबाश! आपने खुद कर लिया। अब एक ज़रूरी बात सीखें — धोखा पहचानना?",
        en = "Well done! Ready to learn one vital skill — spotting a payment scam?",
    )

    val scamAskHint = Hint(
        hi = "देखिए, संदेश आया है: “आपने ₹500 जीते, पाने के लिए PIN डालें।” आप क्या करेंगे — PIN डालेंगे, या मना करेंगे?",
        en = "Look, a message arrived: \"You won ₹500, enter PIN to receive.\" What will you do — enter PIN, or decline?",
    )

    val scamRepromptHint = Hint(
        hi = "कोई बात नहीं — आप PIN डालेंगे, या मना करेंगे?",
        en = "No worries — will you enter your PIN, or decline?",
    )

    val scamTrapHint = Hint(
        hi = "अच्छा हुआ यह अभ्यास था! कोई नुकसान नहीं हुआ। याद रखिए, PIN डालने से पैसे आते नहीं, जाते हैं। अब नीचे चमकते घेरे वाले Decline बटन पर दबाइए।",
        en = "Good thing this is practice! No harm done. Remember: entering a PIN only sends money out, never receives it. Now tap the glowing Decline button.",
    )

    val scamDeclinedHint = Hint(
        hi = "बिल्कुल सही! आप धोखे में नहीं आए। PIN सिर्फ़ पैसे भेजने के लिए होता है, पाने के लिए कभी नहीं।",
        en = "Spot on! You didn't fall for it. A PIN is only for sending money, never for receiving.",
    )

    val pinWrongDigitHint = Hint(
        hi = "कोई बात नहीं, गलत अंक दब गया। पीले बॉक्स में 1, 2, 3, 4 लिखा है — फिर से डालें।",
        en = "No worries, wrong digit. The yellow box says 1, 2, 3, 4 — try again.",
    )

    val practiceStoppedHint = Hint(
        hi = "ठीक है, अभ्यास बंद कर दिया।",
        en = "Okay, practice stopped.",
    )

    val practiceNoMatchHint = Hint(
        hi = "कोई बात नहीं, मैं ठीक से सुन नहीं पाया। आप ‘फिर से बोलो’ या ‘रुको’ कह सकते हैं।",
        en = "No worries, I couldn't hear clearly. You can say repeat or stop.",
    )

    fun recapSpokenHint(mode: PracticeOfferMode, relationWord: RelationWord?): Hint {
        val baseHi = "याद रखने वाली 3 बातें: 1. भेजने से पहले बैंकिंग नाम देखिए। 2. रकम ज़ोर से पढ़िए। 3. PIN सिर्फ़ भेजने के लिए, पाने के लिए कभी नहीं। आपके असली ऐप में बटन थोड़े अलग दिख सकते हैं, पर कदम यही चार होते हैं।"
        val baseEn = "Three rules to remember: 1. Check the banking name before sending. 2. Read the amount aloud. 3. A PIN only sends money, never receives it. Buttons in your real app may look slightly different, but the four steps are the same."
        val handoffHi = if (mode == PracticeOfferMode.DO_NOW) {
            val target = relationWord?.hi ?: "जिसे भेजना था"
            " अब आप अपने असली पेमेंट ऐप में $target को खुद भेज सकते हैं — और आपकी सुरक्षा के लिए मैं अंदर नहीं आऊँगा।"
        } else {
            ""
        }
        val handoffEn = if (mode == PracticeOfferMode.DO_NOW) {
            val target = relationWord?.en ?: "whoever you needed to"
            " Now you can pay $target yourself in your real payment app — and I'll stay out for your safety."
        } else {
            ""
        }
        val closingHi = " क्या आप एक बार और अभ्यास करना चाहेंगे, या अब आप खुद करने के लिए तैयार हैं?"
        val closingEn = " Would you like to practice once more, or are you ready now?"
        return Hint(hi = baseHi + handoffHi + closingHi, en = baseEn + handoffEn + closingEn)
    }

    fun recapHandoffBanner(mode: PracticeOfferMode, relationWord: RelationWord?): Hint {
        return if (mode == PracticeOfferMode.DO_NOW) {
            val hiTarget = relationWord?.hi ?: "जिसे भेजना था"
            val enTarget = relationWord?.en ?: "whoever you needed to"
            Hint(
                hi = "अब आप अपने असली पेमेंट ऐप में $hiTarget को खुद भेज सकते हैं — आपकी सुरक्षा के लिए मैं अंदर नहीं आऊँगा।",
                en = "You can now pay $enTarget yourself in your real app — I'll stay out for your safety.",
            )
        } else {
            Hint(
                hi = "आपके असली ऐप में बटन थोड़े अलग दिख सकते हैं, पर कदम यही चार होते हैं।",
                en = "Buttons in your real app may look slightly different, but the four steps are identical.",
            )
        }
    }
}

object WrongTapFormatter {
    private val GENERIC_PRACTICE = Hint(
        hi = "कोई बात नहीं। यह %s है। चमकते घेरे वाला बटन दबाइए।",
        en = "No worries, that is %s. Tap the button inside the glowing ring.",
    )
    private val GENERIC_LABELLESS = Hint(
        hi = "कोई बात नहीं। चमकते घेरे वाला बटन दबाइए।",
        en = "No worries. Tap the button inside the glowing ring.",
        mr = "काही हरकत नाही. चमकणाऱ्या रिंगमधील बटण दाबा.",
        ta = "பரவாயில்லை. ஒளிரும் வளையத்தில் உள்ள பொத்தானைத் தட்டவும்.",
        te = "పర్వాలేదు. మెరుస్తున్న వలయంలోని బటన్ నొక్కండి.",
        kn = "ಪರವಾಗಿಲ್ಲ. ಹೊಳೆಯುವ ಉಂಗುರದ ಒಳಗಿನ ಬಟನ್ ಟ್ಯಾಪ್ ಮಾಡಿ.",
        ml = "കുഴപ്പമില്ല. തിളങ്ങുന്ന വളയത്തിനുള്ളിലെ ബട്ടൺ ടാപ്പ് ചെയ്യുക.",
        bn = "কোনো ব্যাপার না। উজ্জ্বল বলয়ের ভেতরের বোতামে ট্যাপ করুন।",
        gu = "વાંધો નહીં. ચમકતી રિંગની અંદરનું બટન દબાવો.",
        pa = "ਕੋਈ ਗੱਲ ਨਹੀਂ। ਚਮਕਦੇ ਘੇਰੇ ਵਾਲਾ ਬਟਨ ਦਬਾਓ।",
        or = "କିଛି କଥା ନାହିଁ। ଚମକୁଥିବା ବଳୟ ଭିତର ବଟନ୍ ଦବାନ୍ତୁ।",
    )

    fun format(
        isPracticePackage: Boolean,
        tappedLabel: String?,
        stepWrongTapHint: Hint?,
    ): Hint {
        if (!isPracticePackage) {
            // Privacy boundary: never inject third-party screen labels into speech or logs.
            return GENERIC_LABELLESS
        }
        val cleanLabel = tappedLabel?.trim()?.takeIf { it.isNotEmpty() }
            ?: return GENERIC_LABELLESS
        val template = stepWrongTapHint ?: GENERIC_PRACTICE
        return Hint(
            hi = if (template.hi.contains("%s")) template.hi.replace("%s", cleanLabel) else template.hi,
            en = if (template.en.contains("%s")) template.en.replace("%s", cleanLabel) else template.en,
        )
    }
}
