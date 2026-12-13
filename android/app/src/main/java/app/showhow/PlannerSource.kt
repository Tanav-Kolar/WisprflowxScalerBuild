package app.showhow

import app.showhow.model.Resilient
import app.showhow.model.StepOut
import app.showhow.net.StepHistoryEntry
import app.showhow.net.StepRequest
import app.showhow.sanitizer.SanitizeResult
import app.showhow.sanitizer.Sanitizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.MessageDigest

/**
 * Tier-2 model-driven [StepSource].
 *
 * [next] stays synchronous and pure: on a cache miss it kicks off one async model call
 * (cancelling any stale in-flight call), returns [StepDecision.NotFound] (showing "Looking..."
 * only after [lookingDelayMs]), and invokes [onDecisionReady] when the model replies so the
 * service re-runs `engine.onSnapshot` with the latest snapshot.
 */
class PlannerSource(
    private val goal: String,
    private val resilient: Resilient,
    private val scope: CoroutineScope,
    private val onDecisionReady: () -> Unit,
    private val refusalHint: Hint,
    private val lookingHint: Hint = LOOKING_HINT,
    private val unsureHint: Hint = UNSURE_HINT,
    private val limitHint: Hint = LIMIT_HINT,
    private val deviceInfo: String? = null,
    private val lookingDelayMs: Long = 600L,
    private val maxSteps: Int = MAX_STEPS,
    private val maxConsecutiveUnsure: Int = MAX_CONSECUTIVE_UNSURE,
    private val maxScrollableUnsure: Int = MAX_SCROLLABLE_UNSURE,
    private val unsureCooldownMs: Long = UNSURE_COOLDOWN_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val onContractViolation: (String) -> Unit = {},
) : StepSource {

    private data class CachedDecision(
        val decision: StepDecision,
        val chosenN: Int? = null,
    )

    private val lock = Any()
    private val cache = mutableMapOf<String, CachedDecision>()
    private val history = mutableListOf<StepHistoryEntry>()
    private var lastShownPayloadJson: String? = null
    private var lastShownHintEn: String? = null
    private var stepCount = 0
    private var consecutiveUnsure = 0
    private var lastUnsureAtMs = Long.MIN_VALUE

    private var activeSliderPkg: String? = null
    private var activeSliderBounds: Rect4? = null
    private var activeSliderInitialPercent: Int? = null
    private var activeSliderInitialText: String? = null

    // Tracks the primary target app once entered (e.g. com.whatsapp, com.android.vending)
    // so straying into an unrelated app emits StepDecision.OffPath and rings Back.
    private var activeTargetPkg: String? = null

    // Deterministic handoff across Android's sandboxed Photo Picker (which hides its UI from
    // AccessibilityService while leaving WhatsApp's Attach button visible underneath).
    private var lastShownWasGallery = false
    private var awaitingMediaSelection = false
    private var awaitingSendTap = false

    private var inFlightSignature: String? = null
    private var inFlightJob: Job? = null
    private var lookingVisibleForSignature: String? = null

    override fun next(session: SessionState, screen: ScreenSnapshot): StepDecision {
        val sanitized = Sanitizer.sanitize(screen)
        if (sanitized is SanitizeResult.Blocked) {
            cancel()
            return StepDecision.Blocked
        }
        val ok = sanitized as SanitizeResult.Ok
        val payloadJson = Sanitizer.toJson(ok.payload)

        synchronized(lock) {
            // If we were pointing at a slider and its value/label changed after the user dragged it,
            // complete deterministically without extra model calls.
            if (hasActiveSliderChanged(screen)) {
                clearActiveSliderLocked()
                cancel()
                return StepDecision.Done
            }

            // If we have entered the task's target app and the user strays into an unrelated app,
            // emit OffPath immediately (zero LLM calls) so Showhow rings Back and guides them home.
            val targetPkg = activeTargetPkg
            if (targetPkg != null &&
                screen.packageName.isNotEmpty() &&
                screen.packageName != targetPkg &&
                !isAllowedAuxiliaryPackage(screen.packageName)
            ) {
                cancel()
                return StepDecision.OffPath
            }

            // If we just pointed at WhatsApp's Gallery button and the Attach sheet has now closed,
            // enter awaitingMediaSelection even if WhatsApp didn't emit a labelled TYPE_VIEW_CLICKED.
            if (lastShownWasGallery && !hasGalleryButton(screen)) {
                lastShownWasGallery = false
                if (screen.packageName == "com.whatsapp" ||
                    "media" in screen.packageName.lowercase() ||
                    "gallery" in screen.packageName.lowercase() ||
                    "photos" in screen.packageName.lowercase()
                ) {
                    awaitingMediaSelection = true
                    awaitingSendTap = false
                }
            }

            // Deterministic WhatsApp Gallery -> Pick Photo -> Send handoff:
            // WhatsApp's in-app gallery has 30+ photo tiles that can push send_media_btn past
            // Sanitizer's element cap while leaving input_attach_button visible behind the sheet.
            // Inspecting the untruncated ScreenSnapshot handles both states deterministically.
            val isInAppWhatsappGallery = screen.packageName == "com.whatsapp" && screen.elements.any { el ->
                el.visible && (
                    el.viewId == "com.whatsapp:id/gallery_spinner" ||
                        el.viewId == "com.whatsapp:id/hd_control_btn" ||
                        el.viewId == "com.whatsapp:id/media_item_view" ||
                        el.viewId == "com.whatsapp:id/send_media_btn"
                    )
            }
            if (isInAppWhatsappGallery) {
                awaitingMediaSelection = true
            }

            if (awaitingMediaSelection) {
                val isMediaContext = screen.packageName == "com.whatsapp" ||
                    "media" in screen.packageName.lowercase() ||
                    "gallery" in screen.packageName.lowercase() ||
                    "photos" in screen.packageName.lowercase()
                if (!isMediaContext) {
                    awaitingMediaSelection = false
                    awaitingSendTap = false
                } else {
                    val sendEl = findVisibleSendButton(screen)
                    if (sendEl != null) {
                        awaitingSendTap = true
                        return StepDecision.Show(
                            stepId = "planner-send",
                            targetElementId = sendEl.id,
                            hint = SEND_PHOTO_HINT,
                            isLast = true,
                        )
                    }
                    if (awaitingSendTap) {
                        awaitingMediaSelection = false
                        awaitingSendTap = false
                        cancel()
                        return StepDecision.Done
                    }
                    return StepDecision.NotFound(
                        stepId = "planner-pick-photo",
                        hint = PICK_PHOTO_HINT,
                        canScroll = false,
                        preserveRing = false,
                    )
                }
            }

            // Advance stepCount and record changed_as_expected once the screen moves on from a shown step.
            val prevShown = lastShownPayloadJson
            if (prevShown != null && payloadJson != prevShown) {
                if (history.isNotEmpty()) {
                    val lastIdx = history.lastIndex
                    history[lastIdx] = history[lastIdx].copy(changedAsExpected = true)
                }
                stepCount++
                lastShownPayloadJson = null
            }

            val sig = signatureFor(payloadJson, goal, stepCount)
            cache[sig]?.let { cached ->
                val dec = cached.decision
                if (dec is StepDecision.Show && cached.chosenN != null) {
                    val freshTargetId = ok.localMap[cached.chosenN]
                    if (freshTargetId != null) {
                        return dec.copy(targetElementId = freshTargetId)
                    }
                }
                return dec
            }

            val hasScrollableList = screen.elements.any { it.scrollable && it.visible }
            val effectiveUnsureLimit = if (hasScrollableList) maxScrollableUnsure else maxConsecutiveUnsure

            if (stepCount >= maxSteps || consecutiveUnsure >= effectiveUnsureLimit) {
                val limitDecision = StepDecision.Say(limitHint, endsSession = true)
                cache[sig] = CachedDecision(limitDecision)
                return limitDecision
            }

            if (inFlightSignature != sig) {
                inFlightJob?.cancel()
                inFlightSignature = sig
                lookingVisibleForSignature = null

                val historySnapshot = history.takeLast(MAX_HISTORY)
                inFlightJob = scope.launch {
                    val lookingJob = launch {
                        delay(lookingDelayMs)
                        var shouldNotify = false
                        synchronized(lock) {
                            if (inFlightSignature == sig && !cache.containsKey(sig)) {
                                lookingVisibleForSignature = sig
                                shouldNotify = true
                            }
                        }
                        if (shouldNotify) onDecisionReady()
                    }

                    val stepOut = resilient.step(
                        StepRequest(
                            goal = goal,
                            history = historySnapshot,
                            screen = ok.payload,
                            device = deviceInfo,
                            lang = Prefs.currentLang.bcp47,
                        ),
                    )
                    lookingJob.cancel()

                    var shouldNotify = false
                    synchronized(lock) {
                        if (inFlightSignature == sig) {
                            val mapped = mapStepOut(stepOut, ok.localMap, screen, payloadJson, effectiveUnsureLimit)
                            val chosenN = if (mapped is StepDecision.Show) stepOut.n else null
                            cache[sig] = CachedDecision(mapped, chosenN = chosenN)
                            inFlightSignature = null
                            lookingVisibleForSignature = null
                            shouldNotify = true
                        }
                    }
                    if (shouldNotify) onDecisionReady()
                }
            }

            val hint = if (lookingVisibleForSignature == sig) lookingHint else null
            return StepDecision.NotFound(
                stepId = "planner-looking",
                hint = hint,
                canScroll = false,
                preserveRing = true,
            )
        }
    }

    override fun onInteraction(session: SessionState, screen: ScreenSnapshot, interaction: UiInteraction): StepDecision? {
        synchronized(lock) {
            if (awaitingSendTap && isSendInteraction(interaction)) {
                awaitingMediaSelection = false
                awaitingSendTap = false
                cancel()
                return StepDecision.Done
            }
            if (screen.packageName == "com.whatsapp" && isGalleryInteraction(interaction)) {
                awaitingMediaSelection = true
                awaitingSendTap = false
                cancel()
                return StepDecision.NotFound(
                    stepId = "planner-pick-photo",
                    hint = PICK_PHOTO_HINT,
                    canScroll = false,
                    preserveRing = false,
                )
            }
            val sliderBounds = activeSliderBounds ?: return null
            val simple = interaction.className.substringAfterLast('.').lowercase()
            val isSliderInteraction = "seekbar" in simple || "slider" in simple ||
                (!interaction.bounds.isEmpty && sliderBounds.contains(interaction.bounds))
            if (isSliderInteraction) {
                clearActiveSliderLocked()
                cancel()
                return StepDecision.Done
            }
            return null
        }
    }

    private fun isAllowedAuxiliaryPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return lower == "com.android.systemui" ||
            "launcher" in lower ||
            "inputmethod" in lower ||
            "keyboard" in lower ||
            "gboard" in lower ||
            "media" in lower ||
            "gallery" in lower ||
            "photos" in lower ||
            "documentsui" in lower ||
            "permissioncontroller" in lower ||
            "packageinstaller" in lower ||
            lower == "com.google.android.gms"
    }

    private fun hasGalleryButton(screen: ScreenSnapshot): Boolean =
        screen.elements.any { el ->
            el.visible && (
                el.viewId == "com.whatsapp:id/pickfiletype_gallery_holder" ||
                    el.desc?.trim().equals("Gallery", ignoreCase = true) ||
                    el.text?.trim().equals("Gallery", ignoreCase = true)
                )
        }

    private fun findVisibleSendButton(screen: ScreenSnapshot): UiElement? {
        val isPicker = "media" in screen.packageName.lowercase() || "gallery" in screen.packageName.lowercase()
        return screen.elements.firstOrNull { el ->
            if (!el.visible || !el.clickable) return@firstOrNull false
            val vid = el.viewId?.lowercase().orEmpty()
            val desc = el.desc?.trim().orEmpty()
            val text = el.text?.trim().orEmpty()
            val matchesSend = vid.endsWith(":id/send") ||
                "send_media_btn" in vid ||
                "send_btn" in vid ||
                "media_send" in vid ||
                desc.equals("Send", ignoreCase = true) ||
                desc.startsWith("Send ", ignoreCase = true) ||
                text.equals("Send", ignoreCase = true) ||
                text.startsWith("Send ", ignoreCase = true)
            val matchesPickerConfirm = isPicker && (
                desc.equals("Done", ignoreCase = true) ||
                    text.equals("Done", ignoreCase = true) ||
                    desc.equals("Add", ignoreCase = true) ||
                    desc.startsWith("Add ", ignoreCase = true) ||
                    text.equals("Add", ignoreCase = true) ||
                    text.startsWith("Add ", ignoreCase = true)
                )
            matchesSend || matchesPickerConfirm
        }
    }

    private fun isGalleryInteraction(interaction: UiInteraction): Boolean =
        interaction.viewId == "com.whatsapp:id/pickfiletype_gallery_holder" ||
            interaction.desc?.trim().equals("Gallery", ignoreCase = true) ||
            interaction.text?.trim().equals("Gallery", ignoreCase = true)

    private fun isSendInteraction(interaction: UiInteraction): Boolean {
        val vid = interaction.viewId?.lowercase().orEmpty()
        val desc = interaction.desc?.trim().orEmpty()
        val text = interaction.text?.trim().orEmpty()
        return vid.endsWith(":id/send") ||
            "send_media_btn" in vid ||
            "send_btn" in vid ||
            "media_send" in vid ||
            desc.equals("Send", ignoreCase = true) ||
            desc.startsWith("Send ", ignoreCase = true) ||
            text.equals("Send", ignoreCase = true) ||
            text.startsWith("Send ", ignoreCase = true)
    }

    private fun hasActiveSliderChanged(screen: ScreenSnapshot): Boolean {
        val bounds = activeSliderBounds ?: return false
        if (screen.packageName != activeSliderPkg) {
            clearActiveSliderLocked()
            return false
        }
        val slider = screen.elements.firstOrNull { el ->
            val simple = el.className.substringAfterLast('.').lowercase()
            ("seekbar" in simple || "slider" in simple) && el.bounds == bounds
        } ?: return false
        val initPct = activeSliderInitialPercent
        val curPct = slider.rangePercent
        if (initPct != null && curPct != null && kotlin.math.abs(curPct - initPct) >= 3) {
            return true
        }
        val curText = "${slider.text.orEmpty()}|${slider.desc.orEmpty()}"
        val initText = activeSliderInitialText
        return initText != null && curText != initText
    }

    private fun clearActiveSliderLocked() {
        activeSliderPkg = null
        activeSliderBounds = null
        activeSliderInitialPercent = null
        activeSliderInitialText = null
    }

    private fun mapStepOut(
        out: StepOut,
        localMap: Map<Int, Int>,
        screen: ScreenSnapshot,
        payloadJson: String,
        effectiveUnsureLimit: Int,
    ): StepDecision {
        return when (out.action) {
            "point" -> {
                val targetId = out.n?.let { localMap[it] }
                if (targetId == null) {
                    onContractViolation("Planner returned n=${out.n} outside localMap keys=${localMap.keys}")
                    recordUnsure(limit = maxConsecutiveUnsure)
                } else {
                    consecutiveUnsure = 0
                    if (activeTargetPkg == null &&
                        screen.packageName.isNotEmpty() &&
                        !isAllowedAuxiliaryPackage(screen.packageName)
                    ) {
                        activeTargetPkg = screen.packageName
                    }
                    val targetEl = screen.elementById(targetId)
                    val simple = targetEl?.className?.substringAfterLast('.')?.lowercase().orEmpty()
                    if (targetEl != null && ("seekbar" in simple || "slider" in simple)) {
                        activeSliderPkg = screen.packageName
                        activeSliderBounds = targetEl.bounds
                        activeSliderInitialPercent = targetEl.rangePercent
                        activeSliderInitialText = "${targetEl.text.orEmpty()}|${targetEl.desc.orEmpty()}"
                    } else {
                        clearActiveSliderLocked()
                    }
                    lastShownWasGallery = screen.packageName == "com.whatsapp" && targetEl != null && (
                        targetEl.viewId == "com.whatsapp:id/pickfiletype_gallery_holder" ||
                            targetEl.desc?.trim().equals("Gallery", ignoreCase = true) ||
                            targetEl.text?.trim().equals("Gallery", ignoreCase = true)
                        )
                    val isRepeatHint = lastShownHintEn != null && lastShownHintEn.equals(out.hint.en, ignoreCase = true)
                    val nextNum = if (isRepeatHint) stepCount.coerceAtLeast(1) else stepCount + 1
                    if (!isRepeatHint) {
                        history.add(StepHistoryEntry(hintEn = out.hint.en, changedAsExpected = false))
                        if (history.size > MAX_HISTORY) history.removeAt(0)
                    }
                    lastShownHintEn = out.hint.en
                    lastShownPayloadJson = if (isRepeatHint) null else payloadJson
                    StepDecision.Show(
                        stepId = "planner-$nextNum",
                        targetElementId = targetId,
                        hint = out.hint,
                        isLast = false,
                    )
                }
            }
            "done" -> {
                consecutiveUnsure = 0
                StepDecision.Done
            }
            "refuse" -> StepDecision.Say(refusalHint, endsSession = true)
            else -> recordUnsure(customHint = out.hint, limit = effectiveUnsureLimit)
        }
    }

    private fun recordUnsure(customHint: Hint? = null, limit: Int = maxConsecutiveUnsure): StepDecision {
        val hasCustomHint = customHint != null &&
            customHint.hi.isNotBlank() &&
            customHint.en.isNotBlank() &&
            customHint != UNSURE_HINT &&
            customHint != unsureHint
        val now = nowMs()
        // Rapid scroll/transition animations shouldn't burn through the unsure cap in 3 seconds
        // when the model is giving a valid gesture hint (e.g. "Slide down" / "Scroll down").
        val withinBurstCooldown = hasCustomHint &&
            lastUnsureAtMs != Long.MIN_VALUE &&
            (now - lastUnsureAtMs) < unsureCooldownMs
        if (!withinBurstCooldown) {
            consecutiveUnsure++
            lastUnsureAtMs = now
        }
        return if (consecutiveUnsure >= limit) {
            StepDecision.Say(limitHint, endsSession = true)
        } else {
            val chosenHint = if (hasCustomHint) customHint else unsureHint
            StepDecision.NotFound(
                stepId = "planner-unsure",
                hint = chosenHint,
                canScroll = true,
                preserveRing = true,
            )
        }
    }

    fun cancel() {
        synchronized(lock) {
            inFlightJob?.cancel()
            inFlightJob = null
            inFlightSignature = null
            lookingVisibleForSignature = null
        }
    }

    companion object {
        const val MAX_STEPS = 15
        const val MAX_CONSECUTIVE_UNSURE = 3
        const val MAX_SCROLLABLE_UNSURE = 6
        const val UNSURE_COOLDOWN_MS = 2_500L
        const val MAX_HISTORY = 8

        val LOOKING_HINT = Hint(
            hi = "देख रहा हूँ…",
            en = "Looking…",
        )

        val UNSURE_HINT = Hint(
            hi = "मुझे पक्का नहीं पता। थोड़ा ऊपर-नीचे स्क्रॉल करके देखिए।",
            en = "I'm not sure. Try scrolling up or down.",
        )

        val LIMIT_HINT = Hint(
            hi = "मैं यहाँ मदद नहीं कर पा रहा…",
            en = "I can't help further here…",
        )

        val PICK_PHOTO_HINT = Hint(
            hi = "जो फ़ोटो भेजनी है उस पर दबाएँ",
            en = "Tap the photo you want to send",
            mr = "पाठवायचा फोटो निवडा",
            ta = "அனுப்ப வேண்டிய புகைப்படத்தைத் தட்டவும்",
            te = "పంపాల్సిన ఫోటోపై నొక్కండి",
            kn = "ಕಳುಹಿಸಬೇಕಾದ ಫೋಟೋವನ್ನು ಟ್ಯಾಪ್ ಮಾಡಿ",
            ml = "അയക്കേണ്ട ഫോട്ടോ ടാപ്പ് ചെയ്യുക",
            bn = "যে ছবিটি পাঠাতে চান সেটিতে ট্যাপ করুন",
            gu = "મોકલવાનો ફોટો પસંદ કરો",
            pa = "ਭੇਜਣ ਵਾਲੀ ਫ਼ੋਟੋ 'ਤੇ ਟੈਪ ਕਰੋ",
            or = "ପଠାଇବାକୁ ଥିବା ଫଟୋ ଉପରେ ଟ୍ୟାପ୍ କରନ୍ତୁ",
        )

        val SEND_PHOTO_HINT = Hint(
            hi = "फ़ोटो भेजने के लिए हरे Send बटन पर दबाएँ",
            en = "Tap the green Send button to send the photo",
            mr = "फोटो पाठवण्यासाठी हिरव्या Send बटणावर टॅप करा",
            ta = "புகைப்படத்தை அனுப்ப பச்சை Send பொத்தானைத் தட்டவும்",
            te = "ఫోటో పంపడానికి ఆకుపచ్చ Send బటన్ నొక్కండి",
            kn = "ಫೋಟೋ ಕಳುಹಿಸಲು ಹಸಿರು Send ಬಟನ್ ಟ್ಯಾಪ್ ಮಾಡಿ",
            ml = "ഫോട്ടോ അയക്കാൻ പച്ച Send ബട്ടൺ ടാപ്പ് ചെയ്യുക",
            bn = "ছবিটি পাঠাতে সবুজ Send বোতামে ট্যাপ করুন",
            gu = "ફોટો મોકલવા માટે લીલા Send બટન પર ટૅપ કરો",
            pa = "ਫ਼ੋਟੋ ਭੇਜਣ ਲਈ ਹਰੇ Send ਬਟਨ 'ਤੇ ਟੈਪ ਕਰੋ",
            or = "ଫଟୋ ପଠାଇବାକୁ ସବୁଜ Send ବଟନ୍ ଟ୍ୟାପ୍ କରନ୍ତୁ",
        )

        fun signatureFor(payloadJson: String, goal: String, stepCount: Int): String {
            val md = MessageDigest.getInstance("SHA-256")
            val bytes = md.digest("$payloadJson|$goal|$stepCount".toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
