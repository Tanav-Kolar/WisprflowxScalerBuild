package app.showhow

import app.showhow.model.Resilient
import app.showhow.net.BilingualSummary
import app.showhow.net.FlowSummary
import app.showhow.net.IntentRequest
import app.showhow.net.TriggersSummary
import app.showhow.practice.PracticeCopy
import app.showhow.practice.RelationWord
import app.showhow.sanitizer.Sanitizer

enum class PracticeOfferMode {
    DO_NOW,
    LEARN,
}

sealed interface RouteResult {
    data class StartFlow(val flow: Flow, val localMatch: Boolean) : RouteResult
    data class OpenGoal(val goal: String) : RouteResult
    data class Suggest(val goal: String, val reply: Hint) : RouteResult
    data class OfferPractice(
        val mode: PracticeOfferMode,
        val relationWord: RelationWord?,
        val offerHint: Hint,
    ) : RouteResult
    data class Refuse(val hint: Hint) : RouteResult
    data class Unclear(val hint: Hint) : RouteResult
}

/**
 * Routes a user's typed or spoken request:
 * 1. Mask digits, phone numbers, emails, UPI handles, and URLs with Spec 01 rules.
 * 2. Local secret refusal check (OTP, PIN, password, CVV, agentic) -> instant refusal, zero network.
 * 3. Local payment refusal -> practice offer (`do_now` vs `learn`), zero network.
 * 4. Local bundled flow trigger match (>= 70% token overlap or full phrase) -> JsonFlowSource, zero network.
 * 5. Model intent via [Resilient] chain.
 */
class IntentRouter(
    private val flows: List<Flow>,
    private val resilient: Resilient,
    private val refusalHint: Hint,
    private val unclearHint: Hint = DEFAULT_UNCLEAR_HINT,
    private val previousPracticeSendState: Prefs.LessonState = Prefs.LessonState.NONE,
) {
    private val userFlows: List<Flow> = flows.filterNot { it.id.startsWith("practice-") }

    suspend fun route(rawText: String): RouteResult {
        val masked = Sanitizer.maskUserText(rawText)
        if (masked.isBlank()) {
            return RouteResult.Unclear(unclearHint)
        }

        // 1. Local secret/agentic refusal check (no network call)
        if (matchesSecretRefusal(masked)) {
            return RouteResult.Refuse(refusalHint)
        }

        // 2. Local payment refusal -> practice offer (no network call)
        val paymentMode = matchPaymentOfferMode(masked)
        if (paymentMode != null) {
            return RouteResult.OfferPractice(
                mode = paymentMode,
                relationWord = PracticeCopy.extractRelationWord(masked),
                offerHint = PracticeCopy.offerHint(paymentMode, previousPracticeSendState),
            )
        }

        // 3. Local flow match (no network call)
        val localFlow = matchLocalFlow(masked, userFlows)
        if (localFlow != null) {
            return RouteResult.StartFlow(localFlow, localMatch = true)
        }

        // 4. Model intent through resilience chain
        val summaries = userFlows.map { f ->
            FlowSummary(
                id = f.id,
                title = BilingualSummary(hi = f.title.hi, en = f.title.en),
                triggers = TriggersSummary(hi = f.triggers.hi, en = f.triggers.en),
            )
        }
        val out = resilient.intent(
            IntentRequest(
                maskedText = masked,
                flows = summaries,
                lang = Prefs.currentLang.bcp47,
            ),
        )
        return when (out.kind) {
            "flow" -> {
                val matched = userFlows.firstOrNull { it.id == out.flowId }
                if (matched != null) RouteResult.StartFlow(matched, localMatch = false)
                else RouteResult.Unclear(unclearHint)
            }
            "open_goal" -> {
                val goal = out.goal?.trim().orEmpty()
                if (goal.isNotEmpty()) RouteResult.OpenGoal(goal)
                else RouteResult.Unclear(unclearHint)
            }
            "suggest" -> {
                val goal = out.goal?.trim().orEmpty()
                val reply = out.reply?.trim().orEmpty()
                if (goal.isNotEmpty() && reply.isNotEmpty()) {
                    RouteResult.Suggest(goal = goal, reply = Hint(hi = reply, en = reply))
                } else if (goal.isNotEmpty()) {
                    RouteResult.OpenGoal(goal)
                } else {
                    RouteResult.Unclear(unclearHint)
                }
            }
            "refuse_payment_offer_practice" -> {
                val mode = if (out.mode == "learn") PracticeOfferMode.LEARN else PracticeOfferMode.DO_NOW
                RouteResult.OfferPractice(
                    mode = mode,
                    relationWord = PracticeCopy.extractRelationWord(masked),
                    offerHint = PracticeCopy.offerHint(mode, previousPracticeSendState),
                )
            }
            "refuse", "refuse_secret" -> RouteResult.Refuse(refusalHint)
            else -> RouteResult.Unclear(unclearHint)
        }
    }

    companion object {
        val DEFAULT_UNCLEAR_HINT = Hint(
            hi = "समझ नहीं आया, फिर से कहिए",
            en = "I didn't understand, please say it again",
        )

        private val PUNCT_REGEX = Regex("""[^\p{L}\p{N}\p{M}\s]+""")
        private val SPACE_REGEX = Regex("""\s+""")

        private val STOP_WORDS = setOf(
            "the", "a", "an", "to", "in", "on", "of", "for", "my", "me", "is", "please", "how",
            "hai", "hain", "ko", "ka", "ki", "ke", "mein", "me", "se", "karo", "karna", "karein", "karen",
            "है", "हैं", "को", "का", "की", "के", "में", "से", "करो", "करना", "करें",
        )

        // Secret / agentic / credential requests (never offered practice).
        private val SECRET_REFUSAL_PHRASES = listOf(
            "otp", "ओटीपी",
            "upi pin", "atm pin", "mpin", "tpin",
            "पिन", "पासवर्ड", "password", "passcode", "cvv",
            "card number", "कार्ड नंबर", "debit card", "credit card",
            "upi id", "यूपीआई आईडी",
            "do it for me", "tap for me", "mere liye kar do", "mere badle kar do", "खुद कर दो",
            "bank balance", "net banking", "balance check",
        )

        private val SECRET_SINGLE_TOKENS = setOf(
            "otp", "ओटीपी", "pin", "पिन", "cvv", "mpin", "tpin", "password", "पासवर्ड", "passcode",
        )

        // Payment intent phrases (offer safe practice instead of hard dead-end refusal).
        private val PAYMENT_PHRASES = listOf(
            "paise bhejo", "paisa bhejo", "paise bhejne", "paisa bhejna",
            "पैसे भेजो", "पैसा भेजो", "पैसे भेजने", "पैसा भेजना", "पैसे भेज",
            "send money", "transfer money", "pay money", "receive money",
            "upi pay", "upi se", "यूपीआई", "भुगतान", "bhugtan",
            "bill bharna", "bijli ka bill", "बिल भरना", "बिजली का बिल",
            "payment kaise", "pay kaise", "पेमेंट", "paisa kaise", "paise kaise",
            "qr se payment", "scan and pay", "gpay", "phonepe", "paytm", "bhim",
        )

        private val PAYMENT_SINGLE_TOKENS = setOf(
            "upi", "यूपीआई", "payment", "पेमेंट", "bhugtan", "भुगतान",
            "pay", "bhejo", "भेजो", "bhejne", "भेजने", "bhejna", "भेजना",
        )

        private val PAYMENT_MONEY_CONTEXT_TOKENS = setOf(
            "paisa", "paise", "पैसा", "पैसे", "money", "rupees", "rupaye", "रुपये", "रुपए",
            "bill", "बिल", "bijli", "बिजली", "qr", "number", "isko", "इसको", "usko", "उसको",
        )

        private val LEARN_CUES = listOf(
            "sikhao", "सिखाओ", "सिखाइए", "सिखा", "seekho", "सीखना", "सीखें",
            "kaise", "कैसे", "how to", "teach", "learn", "practice", "अभ्यास",
        )

        fun normalize(text: String): String {
            val lower = text.lowercase()
            val stripped = PUNCT_REGEX.replace(lower, " ")
            return SPACE_REGEX.replace(stripped.trim(), " ")
        }

        fun matchesSecretRefusal(maskedText: String): Boolean {
            val norm = normalize(maskedText)
            if (norm.isEmpty()) return false
            if (SECRET_REFUSAL_PHRASES.any { phrase -> norm.contains(phrase) }) return true
            val tokens = norm.split(' ').toSet()
            return tokens.any { it in SECRET_SINGLE_TOKENS }
        }

        fun matchPaymentOfferMode(maskedText: String): PracticeOfferMode? {
            val norm = normalize(maskedText)
            if (norm.isEmpty()) return null
            val tokens = norm.split(' ').filter { it.isNotEmpty() }.toSet()
            val hasDirectPhrase = PAYMENT_PHRASES.any { phrase -> norm.contains(phrase) }
            val hasPaymentToken = tokens.any { it in PAYMENT_SINGLE_TOKENS }
            val hasMoneyContext = tokens.any { it in PAYMENT_MONEY_CONTEXT_TOKENS }
            val isLearn = LEARN_CUES.any { cue -> norm.contains(cue) }
            // Require either a clear payment phrase, explicit payment noun, or payment-action + money/learn context
            // (so "paytm" or "teach me how to pay" matches, while "how to send a photo" does not).
            val isPayment = hasDirectPhrase ||
                ("upi" in tokens || "यूपीआई" in tokens || "payment" in tokens || "पेमेंट" in tokens || "bhugtan" in tokens || "भुगतान" in tokens) ||
                (hasPaymentToken && hasMoneyContext) ||
                ("pay" in tokens && isLearn)
            if (!isPayment) return null
            return if (isLearn) PracticeOfferMode.LEARN else PracticeOfferMode.DO_NOW
        }

        fun matchesRefusal(maskedText: String): Boolean =
            matchesSecretRefusal(maskedText) || matchPaymentOfferMode(maskedText) != null

        /**
         * Matches a bundled flow locally if the normalized user text contains a full trigger phrase,
         * or >= 70% of a trigger's tokens (preferring highest overlap, then longest trigger).
         */
        fun matchLocalFlow(maskedText: String, flows: List<Flow>): Flow? {
            val normInput = normalize(maskedText)
            if (normInput.isEmpty()) return null
            val inputTokens = normInput.split(' ').filter { it.isNotEmpty() }.toSet()
            if (inputTokens.isEmpty()) return null

            var bestFlow: Flow? = null
            var bestScore = 0.0
            var bestLen = 0

            for (flow in flows) {
                if (flow.id.startsWith("practice-")) continue
                val allTriggers = flow.triggers.hi + flow.triggers.en
                for (trigger in allTriggers) {
                    val normTrigger = normalize(trigger)
                    if (normTrigger.isEmpty()) continue

                    if (normInput.contains(normTrigger)) {
                        val score = 1.0
                        if (score > bestScore || (score == bestScore && normTrigger.length > bestLen)) {
                            bestScore = score
                            bestLen = normTrigger.length
                            bestFlow = flow
                        }
                        continue
                    }

                    val triggerTokens = normTrigger.split(' ').filter { it.isNotEmpty() }
                    val meaningful = triggerTokens.filter { it !in STOP_WORDS }.ifEmpty { triggerTokens }
                    if (meaningful.size < 2 && triggerTokens.size < 2) continue

                    val matchedCount = meaningful.count { it in inputTokens }
                    val ratio = matchedCount.toDouble() / meaningful.size.toDouble()
                    if (ratio >= 0.70) {
                        if (ratio > bestScore || (ratio == bestScore && normTrigger.length > bestLen)) {
                            bestScore = ratio
                            bestLen = normTrigger.length
                            bestFlow = flow
                        }
                    }
                }
            }
            return bestFlow
        }
    }
}
