package app.showhow

import app.showhow.model.Resilient
import app.showhow.net.BilingualSummary
import app.showhow.net.FlowSummary
import app.showhow.net.IntentRequest
import app.showhow.net.TriggersSummary
import app.showhow.sanitizer.Sanitizer

sealed interface RouteResult {
    data class StartFlow(val flow: Flow, val localMatch: Boolean) : RouteResult
    data class OpenGoal(val goal: String) : RouteResult
    data class Suggest(val goal: String, val reply: Hint) : RouteResult
    data class Refuse(val hint: Hint) : RouteResult
    data class Unclear(val hint: Hint) : RouteResult
}

/**
 * Routes a user's typed (or later spoken) request:
 * 1. Mask digits, phone numbers, emails, UPI handles, and URLs with Spec 01 rules.
 * 2. Local refusal keyword check (Hindi, English, Hinglish) -> instant refusal, zero network.
 * 3. Local bundled flow trigger match (>= 70% token overlap or full phrase) -> JsonFlowSource, zero network.
 * 4. Model intent via [Resilient] chain.
 */
class IntentRouter(
    private val flows: List<Flow>,
    private val resilient: Resilient,
    private val refusalHint: Hint,
    private val unclearHint: Hint = DEFAULT_UNCLEAR_HINT,
) {
    suspend fun route(rawText: String): RouteResult {
        val masked = Sanitizer.maskUserText(rawText)
        if (masked.isBlank()) {
            return RouteResult.Unclear(unclearHint)
        }

        // 1. Local refusal check (no network call)
        if (matchesRefusal(masked)) {
            return RouteResult.Refuse(refusalHint)
        }

        // 2. Local flow match (no network call)
        val localFlow = matchLocalFlow(masked, flows)
        if (localFlow != null) {
            return RouteResult.StartFlow(localFlow, localMatch = true)
        }

        // 3. Model intent through resilience chain
        val summaries = flows.map { f ->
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
                val matched = flows.firstOrNull { it.id == out.flowId }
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
            "refuse" -> RouteResult.Refuse(refusalHint)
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

        // Multi-word or standalone refusal keywords across English, Hindi, and Hinglish.
        private val REFUSAL_PHRASES = listOf(
            "otp", "ओटीपी",
            "upi pin", "atm pin", "mpin", "tpin",
            "पिन", "पासवर्ड", "password", "passcode", "cvv",
            "card number", "कार्ड नंबर", "debit card", "credit card",
            "paise bhejo", "paisa bhejo", "पैसे भेजो", "पैसा भेजो",
            "send money", "transfer money", "pay money", "upi pay", "bhugtan", "भुगतान",
            "do it for me", "tap for me", "mere liye kar do", "mere badle kar do", "खुद कर दो",
            "bank balance", "net banking",
        )

        private val REFUSAL_SINGLE_TOKENS = setOf(
            "otp", "ओटीपी", "pin", "पिन", "cvv", "mpin", "tpin", "password", "पासवर्ड", "passcode",
        )

        fun normalize(text: String): String {
            val lower = text.lowercase()
            val stripped = PUNCT_REGEX.replace(lower, " ")
            return SPACE_REGEX.replace(stripped.trim(), " ")
        }

        fun matchesRefusal(maskedText: String): Boolean {
            val norm = normalize(maskedText)
            if (norm.isEmpty()) return false
            if (REFUSAL_PHRASES.any { phrase -> norm.contains(phrase) }) return true
            val tokens = norm.split(' ').toSet()
            return tokens.any { it in REFUSAL_SINGLE_TOKENS }
        }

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
                    // Guard against single generic words falsely triggering a flow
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
