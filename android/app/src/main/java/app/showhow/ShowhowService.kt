package app.showhow

import android.Manifest
import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.showhow.model.ModelRegistry
import app.showhow.practice.PracticeBridge
import app.showhow.practice.PracticeCopy
import app.showhow.practice.PracticeGuard
import app.showhow.practice.PracticePayActivity
import app.showhow.practice.RelationWord
import app.showhow.practice.WrongTapFormatter
import app.showhow.sanitizer.SanitizeResult
import app.showhow.sanitizer.Sanitizer
import app.showhow.sanitizer.SendLog
import app.showhow.voice.AndroidTts
import app.showhow.voice.CallMicLoop
import app.showhow.voice.ConsentReply
import app.showhow.voice.MidSessionCommand
import app.showhow.voice.PcmAudio
import app.showhow.voice.PracticeCommand
import app.showhow.voice.SarvamBulbulSpeaker
import app.showhow.voice.SpeakDeduper
import app.showhow.voice.SttResult
import app.showhow.voice.VoiceCommands
import app.showhow.voice.VoiceRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Read-only: this service never executes actions or gestures on the user's behalf. */
class ShowhowService : AccessibilityService() {
    companion object {
        private const val ENGINE_TAG = "SHOWHOW_ENGINE"
        private const val SANITIZED_TAG = "SHOWHOW_SANITIZED"
        private const val SETTLE_DELAY_MS = 150L
        private const val PLANNER_SETTLE_DELAY_MS = 700L
        private const val START_DELAY_MS = 250L
        private const val IDLE_NUDGE_INITIAL_MS = 5_000L
        private const val IDLE_NUDGE_REPEAT_MS = 7_000L
        private const val CHECK_SCREEN_DELAY_MS = 300L
        private const val CHECK_SCREEN_RETRY_MS = 150L
        private const val CHECK_SCREEN_MAX_RETRIES = 4

        /** Live connection state of the service (true while bound and running). */
        var isConnected by mutableStateOf(false)
            private set

        /** True while a guided flow session is currently active. */
        var isSessionActive by mutableStateOf(false)
            private set

        /** Spoken hints toggle (in-memory only, defaults ON per Spec 04). */
        var speakHints by mutableStateOf(true)

        /** Live call companion mode (in-memory only, defaults ON when mic permission is granted). */
        var liveCallMode by mutableStateOf(true)

        /** False if Android TTS reports no Hindi voice installed (MainActivity shows install note). */
        var hindiTtsAvailable by mutableStateOf(true)
            private set

        /** Debug-only screen-tree / click logcat toggle; kept in memory so it resets to off on restart. */
        var dumpTree by mutableStateOf(false)

        /** Debug-only sanitized payload logcat toggle; kept in memory so it resets to off on restart. */
        var logSanitized by mutableStateOf(false)

        /** Debug-only trajectory capture toggle; kept in memory so it resets to off on restart. */
        var recordTask by mutableStateOf(false)
            private set

        /** Debug-only goal metadata for the current/next trajectory recording. */
        var recordGoal by mutableStateOf("")

        fun setRecording(enabled: Boolean) {
            if (!BuildConfig.DEBUG) return
            recordTask = enabled
            if (enabled) {
                CaptureLog.start(recordGoal)
            } else {
                CaptureLog.stop()
            }
        }

        private var instance: ShowhowService? = null

        /** Starts a guided flow session, stopping any previous one. Returns false if service is not connected. */
        fun startFlow(flow: Flow): Boolean {
            val service = instance ?: return false
            service.beginSession(flow)
            return true
        }

        /** Starts a model-driven planner session for an open goal. Returns false if service is not connected. */
        fun startPlannerGoal(goal: String): Boolean {
            val service = instance ?: return false
            service.beginPlannerSession(goal)
            return true
        }

        fun stopSession() {
            instance?.endSession()
        }

        fun startPracticeSendSession(soloMode: Boolean) {
            instance?.beginPracticeSendSession(soloMode)
        }

        fun refreshCurrentScreen() {
            instance?.scheduleSettle(60L)
        }

        fun stopPracticeSession() {
            val svc = instance ?: return
            if (svc.isPracticeSession) {
                svc.endSession()
            }
        }

        fun onPracticeSendCompleted(isSolo: Boolean) {
            instance?.handlePracticeSendCompleted(isSolo)
        }

        fun onPracticeScamShown() {
            instance?.handlePracticeScamShown()
        }

        fun onPracticeScamTrapped() {
            instance?.handlePracticeScamTrapped()
        }

        fun onPracticeScamDeclined() {
            instance?.handlePracticeScamDeclined()
        }

        fun onPracticePinWrong() {
            instance?.handlePracticePinWrong()
        }

        fun onPracticeRecapShown(mode: PracticeOfferMode, relationWord: RelationWord?) {
            instance?.handlePracticeRecapShown(mode, relationWord)
        }

        fun speakNow(hint: Hint, onDone: (() -> Unit)? = null) {
            val svc = instance
            if (svc != null && speakHints) {
                svc.speakDirect(hint, onDone)
            } else {
                onDone?.invoke()
            }
        }

        fun stopSpeaking() {
            instance?.tts?.stop()
        }

        fun repeatLastHint() {
            instance?.repeatCurrentHint()
        }

        fun pauseCallMicForSheet(paused: Boolean) {
            instance?.setSheetMicPause(paused)
        }

        /**
         * Closes the sheet, waits for the underlying app to regain focus, snapshots + audits it,
         * logs to [SendLog], and opens [SendsActivity] on that entry.
         */
        fun checkThisScreen(): Boolean {
            val service = instance ?: return false
            service.scheduleCheckThisScreen()
            return true
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activePlanner: PlannerSource? = null
    private val volumeDown = VolumePressCounter()
    private val buttonCallback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) = openSheet()
    }

    private var overlay: Overlay? = null
    private var engine: StepEngine? = null
    private var tts: SarvamBulbulSpeaker? = null
    private val speakDeduper = SpeakDeduper()
    private var lastSpokenHint: Hint? = null
    private var callMicLoop: CallMicLoop? = null
    private enum class PracticePrompt {
        NONE,
        OFFER_SOLO,
        OFFER_SCAM,
        SCAM_DECISION,
        RECAP_CLOSING,
    }

    private var pausedForBlocked = false
    private var pausedForSheet = false
    private var handlingCallUtterance = false
    private var pendingSuggestedGoal: String? = null
    private var pendingMidSessionOffer: RouteResult.OfferPractice? = null
    private var cachedFlows: List<Flow> = emptyList()

    private var isPracticeSession = false
    private var isPracticeSoloMode = false
    private var practiceSoloAssisted = false
    private var practiceGuidedAssisted = false
    private var practicePrompt = PracticePrompt.NONE
    private var currentStepShow: StepDecision.Show? = null
    private val spokenNoMatchSteps = mutableSetOf<String>()
    private var lastWrongTapAtMs = 0L

    private val settleRunnable = Runnable { onScreenSettled() }
    private val soloHesitationRunnable = Runnable { onSoloHesitationTimeout() }

    override fun onServiceConnected() {
        instance = this
        Prefs.init(this)
        isConnected = true
        cachedFlows = FlowAssets.loadAll(this)
        tts = SarvamBulbulSpeaker(AndroidTts(this))
        hindiTtsAvailable = tts?.hindiVoiceAvailable ?: true
        overlay = Overlay(context = this)
        accessibilityButtonController.registerAccessibilityButtonCallback(buttonCallback)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.repeatCount == 0 &&
            volumeDown.onPress(event.eventTime)
        ) {
            openSheet()
        }
        return false // never consume: the volume must still change
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Ignore events emitted by Showhow's own overlays/sheets, EXCEPT PracticePayActivity (DEC-013 refinement).
        if (event.packageName?.toString() == packageName &&
            !PracticeGuard.shouldProcessSelfPackageEvent(PracticePayActivity.isForeground)
        ) {
            return
        }

        if (BuildConfig.DEBUG && dumpTree) {
            when (event.eventType) {
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> TreeDump.tree(rootInActiveWindow)
                AccessibilityEvent.TYPE_VIEW_CLICKED -> TreeDump.click(event)
            }
        }

        val activeEngine = engine?.takeIf { it.isActive }
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SELECTED,
            -> {
                if (BuildConfig.DEBUG && recordTask && event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                    CaptureLog.recordClick(buildInteraction(event))
                }
                if (activeEngine != null) {
                    val interaction = buildInteraction(event)
                    val decision = activeEngine.onInteraction(interaction)
                    if (decision is StepDecision.Done) {
                        logDecision(decision, activeEngine.lastSnapshot)
                        if (isPracticeSession) {
                            cancelSoloHesitation()
                            overlay?.hideGuide()
                        } else {
                            completeSessionWithVoice()
                        }
                    } else if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                        handlePossibleWrongTap(interaction, activeEngine.lastSnapshot)
                    }
                }
            }

            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            -> {
                if (activeEngine != null || (BuildConfig.DEBUG && (logSanitized || recordTask))) {
                    val delay = if (activePlanner != null) PLANNER_SETTLE_DELAY_MS else SETTLE_DELAY_MS
                    scheduleSettle(delay)
                }
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        endSession()
        tts?.shutdown()
        tts = null
        serviceScope.cancel()
        SendLog.clear()
        ActionLog.clear()
        setRecording(false)
        instance = null
        isConnected = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        endSession()
        tts?.shutdown()
        tts = null
        serviceScope.cancel()
        SendLog.clear()
        ActionLog.clear()
        setRecording(false)
        instance = null
        isConnected = false
        accessibilityButtonController.unregisterAccessibilityButtonCallback(buttonCallback)
        super.onDestroy()
    }

    private fun beginSession(flow: Flow) {
        endSession()
        SendLog.resetSessionDedupe()
        speakDeduper.reset()
        lastSpokenHint = null
        val homePkg = resolveHomePackage()
        engine = StepEngine(flowId = flow.id, source = JsonFlowSource(flow, homePackage = homePkg))
        isSessionActive = true
        ActionLog.start(title = flow.title.textFor(Prefs.currentLang), mode = ActionMode.OFFLINE_FLOW)
        startCallMicIfAllowed()
        // Wait briefly for ListenSheetActivity.finish() to return focus to the app underneath.
        scheduleSettle(START_DELAY_MS)
    }

    private fun beginPlannerSession(goal: String) {
        endSession()
        SendLog.resetSessionDedupe()
        ModelRegistry.init(this)
        val loc = Prefs.localizedContext(this)
        val appName = loc.getString(R.string.app_name)
        val refusalText = loc.getString(R.string.refusal_text, appName)
        val refusalHint = Hint(hi = refusalText, en = refusalText)
        val lookingText = loc.getString(R.string.planner_looking)
        val unsureText = loc.getString(R.string.planner_unsure)
        val limitText = loc.getString(R.string.planner_limit)
        val deviceInfo = "${Build.MANUFACTURER} / Android ${Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT}"
        val planner = PlannerSource(
            goal = goal,
            resilient = ModelRegistry.newResilient(),
            scope = serviceScope,
            onDecisionReady = { mainHandler.post { onScreenSettled() } },
            refusalHint = refusalHint,
            lookingHint = Hint(hi = lookingText, en = lookingText),
            unsureHint = Hint(hi = unsureText, en = unsureText),
            limitHint = Hint(hi = limitText, en = limitText),
            deviceInfo = deviceInfo,
            onContractViolation = { msg ->
                if (BuildConfig.DEBUG) Log.w(ENGINE_TAG, "CONTRACT_VIOLATION: $msg")
            },
        )
        activePlanner = planner
        engine = StepEngine(flowId = "planner:$goal", source = planner)
        isSessionActive = true
        ActionLog.start(title = goal, mode = ActionMode.AI_GUIDE)
        speakDeduper.reset()
        lastSpokenHint = null
        startCallMicIfAllowed()
        scheduleSettle(START_DELAY_MS)
    }

    private fun completeSessionWithVoice() {
        cancelIdleNudge()
        stopCallMic()
        activePlanner?.cancel()
        activePlanner = null
        engine = null
        isSessionActive = false
        pausedForBlocked = false
        pendingSuggestedGoal = null
        ActionLog.finish(ActionOutcome.COMPLETED)
        val loc = Prefs.localizedContext(this)
        val doneText = loc.getString(R.string.overlay_complete)
        val doneHint = Hint(hi = doneText, en = doneText)
        overlay?.showDoneAndAutoHide()
        speakIfChanged("done", doneHint)
    }

    private fun resolveHomePackage(): String? {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val pkg = packageManager.resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
        return pkg?.takeIf { it != "android" }
    }

    private fun endSession() {
        mainHandler.removeCallbacks(settleRunnable)
        cancelSoloHesitation()
        cancelIdleNudge()
        stopCallMic()
        tts?.stop()
        speakDeduper.reset()
        lastSpokenHint = null
        pendingSuggestedGoal = null
        pausedForBlocked = false
        isPracticeSession = false
        isPracticeSoloMode = false
        practiceSoloAssisted = false
        practiceGuidedAssisted = false
        practicePrompt = PracticePrompt.NONE
        currentStepShow = null
        spokenNoMatchSteps.clear()
        activePlanner?.cancel()
        activePlanner = null
        engine?.stop()
        engine = null
        isSessionActive = false
        ActionLog.finish(ActionOutcome.STOPPED)
        overlay?.hideAll()
    }

    private fun beginPracticeSendSession(soloMode: Boolean) {
        val sendFlow = FlowAssets.loadPracticeFlow(this, "practice-send-money") ?: return
        endSession()
        SendLog.resetSessionDedupe()
        speakDeduper.reset()
        lastSpokenHint = null
        isPracticeSession = true
        isPracticeSoloMode = soloMode
        practiceSoloAssisted = false
        practiceGuidedAssisted = false
        practicePrompt = PracticePrompt.NONE
        currentStepShow = null
        spokenNoMatchSteps.clear()
        engine = StepEngine(flowId = sendFlow.id, source = JsonFlowSource(sendFlow, homePackage = null))
        isSessionActive = true
        ActionLog.start(title = sendFlow.title.textFor(Prefs.currentLang), mode = ActionMode.OFFLINE_FLOW)
        startCallMicIfAllowed()
        scheduleSettle(START_DELAY_MS)
    }

    private fun handlePracticeSendCompleted(isSolo: Boolean) {
        if (!isPracticeSession) return
        cancelSoloHesitation()
        cancelIdleNudge()
        currentStepShow = null
        engine?.stop()
        engine = null
        overlay?.hideGuide()
        if (isSolo) {
            val stateBucket = if (practiceSoloAssisted) {
                Prefs.LessonState.GUIDED
            } else {
                Prefs.LessonState.UNASSISTED
            }
            Prefs.setPracticeState(this, "practice-send-money", stateBucket)
            practicePrompt = PracticePrompt.OFFER_SCAM
            val hint = if (practiceSoloAssisted) {
                PracticeCopy.guidedOfferScamHint
            } else {
                PracticeCopy.soloSuccessOfferScamHint
            }
            overlay?.showSay(hint, autoHide = false)
            speakDirect(hint)
        } else {
            val stateBucket = if (practiceGuidedAssisted) {
                Prefs.LessonState.GUIDED
            } else {
                Prefs.LessonState.GUIDED
            }
            Prefs.setPracticeState(this, "practice-send-money", stateBucket)
            practicePrompt = PracticePrompt.OFFER_SOLO
            overlay?.showSay(PracticeCopy.soloOfferHint, autoHide = false)
            speakDirect(PracticeCopy.soloOfferHint)
        }
    }

    private fun handlePracticeScamShown() {
        if (!isPracticeSession) {
            isPracticeSession = true
            isSessionActive = true
            startCallMicIfAllowed()
        }
        cancelSoloHesitation()
        cancelIdleNudge()
        isPracticeSoloMode = false
        currentStepShow = null
        engine?.stop()
        engine = null
        practicePrompt = PracticePrompt.SCAM_DECISION
        // Unspoiled scam drill: NO ring initially; speak neutral question and wait for voice or tap.
        overlay?.showSay(PracticeCopy.scamAskHint, autoHide = false)
        speakDirect(PracticeCopy.scamAskHint)
    }

    private fun handlePracticeScamTrapped() {
        if (!isPracticeSession) return
        practicePrompt = PracticePrompt.NONE
        val scamFlow = FlowAssets.loadPracticeFlow(this, "practice-scam-collect")
        if (scamFlow != null) {
            speakDeduper.reset()
            engine = StepEngine(flowId = scamFlow.id, source = JsonFlowSource(scamFlow, homePackage = null))
            // Schedule settle so the ring immediately guides the elder's finger to Decline.
            scheduleSettle(60L)
        } else {
            overlay?.showSay(PracticeCopy.scamTrapHint, autoHide = false)
            speakDirect(PracticeCopy.scamTrapHint)
        }
    }

    private fun handlePracticeScamDeclined() {
        if (!isPracticeSession) return
        cancelSoloHesitation()
        cancelIdleNudge()
        practicePrompt = PracticePrompt.NONE
        currentStepShow = null
        engine?.stop()
        engine = null
        overlay?.hideGuide()
        overlay?.showSay(PracticeCopy.scamDeclinedHint, autoHide = false)
        speakDirect(PracticeCopy.scamDeclinedHint)
    }

    private fun handlePracticePinWrong() {
        if (!isPracticeSession) return
        practiceGuidedAssisted = true
        if (isPracticeSoloMode) practiceSoloAssisted = true
        lastWrongTapAtMs = System.currentTimeMillis()
        overlay?.showMessage(PracticeCopy.pinWrongDigitHint, preserveRing = !isPracticeSoloMode || practiceSoloAssisted)
        speakDirect(PracticeCopy.pinWrongDigitHint)
    }

    private fun handlePracticeRecapShown(mode: PracticeOfferMode, relationWord: RelationWord?) {
        if (!isPracticeSession) {
            isPracticeSession = true
            isSessionActive = true
            startCallMicIfAllowed()
        }
        cancelSoloHesitation()
        cancelIdleNudge()
        currentStepShow = null
        engine?.stop()
        engine = null
        overlay?.hideGuide()
        practicePrompt = PracticePrompt.RECAP_CLOSING
        val recapHint = PracticeCopy.recapSpokenHint(mode, relationWord)
        speakDirect(recapHint)
    }

    private fun cancelSoloHesitation() {
        mainHandler.removeCallbacks(soloHesitationRunnable)
    }

    private fun scheduleSoloHesitation() {
        cancelSoloHesitation()
        if (isPracticeSession && isPracticeSoloMode && !practiceSoloAssisted) {
            mainHandler.postDelayed(soloHesitationRunnable, 6_000L)
        }
    }

    private fun onSoloHesitationTimeout() {
        if (!isPracticeSession || !isPracticeSoloMode || practiceSoloAssisted) return
        practiceSoloAssisted = true
        onScreenSettled()
    }

    private fun hasMicPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun startCallMicIfAllowed() {
        stopCallMic()
        pausedForBlocked = false
        if (!liveCallMode || !hasMicPermission()) return
        val loop = CallMicLoop(
            isAssistantSpeaking = { tts?.isSpeaking == true },
            onBargeIn = {
                mainHandler.post {
                    tts?.stop()
                }
            },
            onUtterance = { audio -> handleLiveCallUtterance(audio) },
        )
        callMicLoop = loop
        loop.setPaused(pausedForSheet || pausedForBlocked)
        loop.start()
    }

    private fun stopCallMic() {
        callMicLoop?.stop()
        callMicLoop = null
    }

    private fun setSheetMicPause(paused: Boolean) {
        pausedForSheet = paused
        syncCallMicPause()
    }

    private fun syncCallMicPause() {
        callMicLoop?.setPaused(pausedForSheet || pausedForBlocked || handlingCallUtterance)
    }

    private fun speakDirect(
        hint: Hint,
        onDone: (() -> Unit)? = null,
        speechRateOverride: Float? = null,
    ) {
        val engineTts = tts
        hindiTtsAvailable = engineTts?.hindiVoiceAvailable ?: true
        if (!speakHints || engineTts == null) {
            onDone?.invoke()
            return
        }
        lastSpokenHint = hint
        engineTts.speak(hint, speechRateOverride = speechRateOverride) {
            mainHandler.post {
                onDone?.invoke()
            }
        }
    }

    private val idleNudgeRunnable = Runnable {
        if (!isSessionActive || pausedForBlocked || handlingCallUtterance || !speakHints || practicePrompt != PracticePrompt.NONE) return@Runnable
        val engineTts = tts ?: return@Runnable
        val hint = lastSpokenHint ?: return@Runnable
        if (!engineTts.isSpeaking) {
            engineTts.speak(hint) {
                mainHandler.post {
                    scheduleIdleNudge(IDLE_NUDGE_REPEAT_MS)
                }
            }
        } else {
            scheduleIdleNudge(IDLE_NUDGE_REPEAT_MS)
        }
    }

    private fun scheduleIdleNudge(delayMs: Long = IDLE_NUDGE_INITIAL_MS) {
        mainHandler.removeCallbacks(idleNudgeRunnable)
        if (isSessionActive && !pausedForBlocked && speakHints) {
            mainHandler.postDelayed(idleNudgeRunnable, delayMs)
        }
    }

    private fun cancelIdleNudge() {
        mainHandler.removeCallbacks(idleNudgeRunnable)
    }

    private fun speakIfChanged(key: String, hint: Hint) {
        lastSpokenHint = hint
        val engineTts = tts
        hindiTtsAvailable = engineTts?.hindiVoiceAvailable ?: true
        if (!speakHints || engineTts == null) return
        if (!speakDeduper.shouldSpeak(key, hint)) return
        val shouldNudge = key != "done" && key != "blocked" && !key.startsWith("say:true")
        cancelIdleNudge()
        engineTts.speak(hint) {
            mainHandler.post {
                if (shouldNudge) {
                    scheduleIdleNudge(IDLE_NUDGE_INITIAL_MS)
                }
            }
        }
    }

    private fun repeatCurrentHint() {
        val hint = lastSpokenHint ?: return
        speakDirect(hint)
    }

    private fun handleLiveCallUtterance(audio: PcmAudio) {
        if (!isSessionActive || handlingCallUtterance) {
            audio.clear()
            return
        }
        handlingCallUtterance = true
        mainHandler.post {
            syncCallMicPause()
        }
        serviceScope.launch(Dispatchers.IO) {
            val sttResult = try {
                VoiceRegistry.buildStt(this@ShowhowService)
                    .transcribe(audio, langHint = Prefs.currentLang.bcp47)
            } finally {
                audio.clear()
            }
            mainHandler.post {
                if (!isSessionActive) {
                    handlingCallUtterance = false
                    return@post
                }
                if (sttResult is SttResult.Ok) {
                    if (isPracticeSession) {
                        handlingCallUtterance = false
                        handlePracticeVoice(sttResult.text)
                        syncCallMicPause()
                        return@post
                    }
                    val pendingOffer = pendingMidSessionOffer
                    if (pendingOffer != null) {
                        when (VoiceCommands.classifyPractice(sttResult.text, questionPending = true, scamDrillPending = false)) {
                            PracticeCommand.YES -> {
                                pendingMidSessionOffer = null
                                handlingCallUtterance = false
                                startActivity(
                                    PracticePayActivity.intent(
                                        this@ShowhowService,
                                        mode = pendingOffer.mode,
                                        relationWord = pendingOffer.relationWord,
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                                return@post
                            }
                            PracticeCommand.NO, PracticeCommand.STOP -> {
                                pendingMidSessionOffer = null
                                handlingCallUtterance = false
                                speakDirect(PracticeCopy.offerDeclinedHint)
                                syncCallMicPause()
                                return@post
                            }
                            else -> pendingMidSessionOffer = null
                        }
                    }
                    val pendingGoal = pendingSuggestedGoal
                    if (pendingGoal != null) {
                        when (VoiceCommands.classifyConsent(sttResult.text)) {
                            ConsentReply.YES -> {
                                pendingSuggestedGoal = null
                                handlingCallUtterance = false
                                beginPlannerSession(pendingGoal)
                                return@post
                            }
                            ConsentReply.NO -> {
                                pendingSuggestedGoal = null
                                handlingCallUtterance = false
                                syncCallMicPause()
                                return@post
                            }
                            ConsentReply.OTHER -> {
                                pendingSuggestedGoal = null
                            }
                        }
                    }
                    when (val cmd = VoiceCommands.classify(sttResult.text)) {
                        MidSessionCommand.Stop -> {
                            handlingCallUtterance = false
                            endSession()
                        }
                        MidSessionCommand.Repeat -> {
                            handlingCallUtterance = false
                            syncCallMicPause()
                            repeatCurrentHint()
                        }
                        is MidSessionCommand.Utterance -> {
                            if (cmd.text.isBlank()) {
                                handlingCallUtterance = false
                                syncCallMicPause()
                            } else {
                                routeMidSessionUtterance(cmd.text)
                            }
                        }
                    }
                } else {
                    handlingCallUtterance = false
                    syncCallMicPause()
                }
            }
        }
    }

    private fun handlePracticeVoice(transcript: String) {
        val cmd = VoiceCommands.classifyPractice(
            rawText = transcript,
            questionPending = practicePrompt != PracticePrompt.NONE,
            scamDrillPending = practicePrompt == PracticePrompt.SCAM_DECISION,
        )
        when (cmd) {
            PracticeCommand.STOP -> {
                PracticeBridge.dispatch { onVoiceClosePractice() }
                cancelSoloHesitation()
                cancelIdleNudge()
                stopCallMic()
                engine?.stop()
                engine = null
                isPracticeSession = false
                isSessionActive = false
                overlay?.hideAll()
                speakDirect(PracticeCopy.practiceStoppedHint)
            }
            PracticeCommand.RESTART -> {
                spokenNoMatchSteps.clear()
                PracticeBridge.dispatch { onVoiceRestartLesson() }
            }
            PracticeCommand.SLOWER -> {
                practiceGuidedAssisted = true
                if (isPracticeSoloMode && !practiceSoloAssisted) {
                    practiceSoloAssisted = true
                    cancelSoloHesitation()
                    onScreenSettled()
                }
                val slowHint = currentStepShow?.hintSlow ?: lastSpokenHint ?: return
                overlay?.pulseRingStrongly(slowHint)
                speakDirect(slowHint, speechRateOverride = 0.75f)
            }
            PracticeCommand.REPEAT -> {
                repeatCurrentHint()
            }
            PracticeCommand.YES -> when (practicePrompt) {
                PracticePrompt.OFFER_SOLO -> {
                    practicePrompt = PracticePrompt.NONE
                    PracticeBridge.dispatch { onVoiceStartSoloRun() }
                }
                PracticePrompt.OFFER_SCAM -> {
                    practicePrompt = PracticePrompt.NONE
                    PracticeBridge.dispatch { onVoiceStartScamDrill() }
                }
                PracticePrompt.RECAP_CLOSING -> {
                    practicePrompt = PracticePrompt.NONE
                    PracticeBridge.dispatch { onVoiceRestartLesson() }
                }
                else -> Unit
            }
            PracticeCommand.NO -> when (practicePrompt) {
                PracticePrompt.OFFER_SOLO -> {
                    practicePrompt = PracticePrompt.NONE
                    PracticeBridge.dispatch { onVoiceStartScamDrill() }
                }
                PracticePrompt.OFFER_SCAM -> {
                    practicePrompt = PracticePrompt.NONE
                    PracticeBridge.dispatch { onVoiceOpenRecap() }
                }
                PracticePrompt.RECAP_CLOSING -> {
                    practicePrompt = PracticePrompt.NONE
                    PracticeBridge.dispatch { onVoiceClosePractice() }
                }
                else -> Unit
            }
            PracticeCommand.SCAM_DECLINE -> {
                if (practicePrompt == PracticePrompt.SCAM_DECISION) {
                    practicePrompt = PracticePrompt.NONE
                    PracticeBridge.dispatch { onVoiceDeclineScam() }
                }
            }
            PracticeCommand.SCAM_FALL -> {
                if (practicePrompt == PracticePrompt.SCAM_DECISION) {
                    practicePrompt = PracticePrompt.NONE
                    PracticeBridge.dispatch { onVoiceFallForScamTrap() }
                }
            }
            PracticeCommand.NONE -> {
                if (practicePrompt == PracticePrompt.SCAM_DECISION) {
                    val key = "scam_reprompt"
                    if (spokenNoMatchSteps.add(key)) {
                        overlay?.showSay(PracticeCopy.scamRepromptHint, autoHide = false)
                        speakDirect(PracticeCopy.scamRepromptHint)
                    } else {
                        practicePrompt = PracticePrompt.NONE
                    }
                } else {
                    val stepKey = currentStepShow?.stepId ?: practicePrompt.name
                    if (spokenNoMatchSteps.add(stepKey)) {
                        speakDirect(PracticeCopy.practiceNoMatchHint)
                    }
                }
            }
        }
    }

    private fun handlePossibleWrongTap(interaction: UiInteraction, snapshot: ScreenSnapshot?) {
        if (!isSessionActive || snapshot == null) return
        val show = currentStepShow ?: return
        val now = System.currentTimeMillis()
        val cooldownMs = if (isPracticeSession) 900L else 2_200L
        if (now - lastWrongTapAtMs < cooldownMs) return

        val clickedViewId = interaction.viewId
        val targetEl = snapshot.elementById(show.targetElementId)
        val clickedTarget = (targetEl?.viewId != null && targetEl.viewId == clickedViewId) ||
            (targetEl != null && !interaction.bounds.isEmpty && targetEl.bounds.contains(interaction.bounds))
        if (clickedTarget) return

        if (isPracticeSession) {
            // On Amount screen, tapping any digit or backspace is valid flexible amount entry.
            val isAmountScreen = snapshot.elements.any { it.viewId == "app.showhow:id/practice_amount_root" }
            if (isAmountScreen && clickedViewId != null && clickedViewId.startsWith("app.showhow:id/key_")) {
                return
            }
            // On PIN screen, PracticePayActivity handles wrong PIN digits directly with its own calm shake + voice.
            val isPinScreen = snapshot.elements.any { it.viewId == "app.showhow:id/practice_pin_root" }
            if (isPinScreen && clickedViewId != null && clickedViewId.startsWith("app.showhow:id/key_")) {
                return
            }
            // On Scam screen before trapping, tapping the trap has its own dedicated handler.
            if (clickedViewId == "app.showhow:id/btn_request_trap") return
        } else {
            // In third-party apps, avoid nagging on system nav, typing, or optional chat-list picks
            // (e.g., when pointing at WhatsApp's Search bar while telling the user they can also tap a chat).
            val vidLower = clickedViewId?.lowercase().orEmpty()
            val clsLower = interaction.className.lowercase()
            if ("back" in vidLower || "home" in vidLower || "recent" in vidLower) return
            if ("edittext" in clsLower) return
            val targetVid = targetEl?.viewId?.lowercase().orEmpty()
            val targetDesc = targetEl?.desc?.lowercase().orEmpty()
            if ("search" in targetVid || "search" in targetDesc) return
        }

        lastWrongTapAtMs = now
        if (isPracticeSession) {
            practiceGuidedAssisted = true
            if (isPracticeSoloMode) {
                practiceSoloAssisted = true
                cancelSoloHesitation()
            }
        }
        val tappedLabel = interaction.text ?: interaction.desc
        val wrongHint = WrongTapFormatter.format(
            isPracticePackage = (snapshot.packageName == packageName),
            tappedLabel = tappedLabel,
            stepWrongTapHint = show.wrongTapHint,
        )
        if (targetEl != null && isMeaningfullyVisible(targetEl.bounds)) {
            overlay?.showRingAndHint(targetEl.bounds, wrongHint)
        } else {
            overlay?.showMessage(wrongHint, preserveRing = true)
        }
        speakDirect(wrongHint)
    }

    private fun routeMidSessionUtterance(text: String) {
        val loc = Prefs.localizedContext(this)
        val appName = loc.getString(R.string.app_name)
        val refusalText = loc.getString(R.string.refusal_text, appName)
        val unclearText = loc.getString(R.string.unclear_text)
        val refusalHint = Hint(hi = refusalText, en = refusalText)
        val unclearHint = Hint(hi = unclearText, en = unclearText)
        serviceScope.launch {
            ModelRegistry.init(this@ShowhowService)
            val router = IntentRouter(
                flows = cachedFlows,
                resilient = ModelRegistry.newResilient(),
                refusalHint = refusalHint,
                unclearHint = unclearHint,
            )
            val result = router.route(text)
            handlingCallUtterance = false
            if (!isSessionActive) return@launch
            when (result) {
                is RouteResult.StartFlow -> beginSession(result.flow)
                is RouteResult.OpenGoal -> beginPlannerSession(result.goal)
                is RouteResult.Suggest -> {
                    pendingSuggestedGoal = result.goal
                    overlay?.showSay(result.reply, autoHide = false)
                    speakDirect(result.reply)
                }
                is RouteResult.OfferPractice -> {
                    pendingMidSessionOffer = result
                    overlay?.showSay(result.offerHint, autoHide = false)
                    speakDirect(result.offerHint)
                }
                is RouteResult.Refuse -> {
                    overlay?.showSay(result.hint, autoHide = false)
                    speakDirect(result.hint)
                }
                is RouteResult.Unclear -> {
                    speakDirect(result.hint)
                }
            }
            syncCallMicPause()
        }
    }

    private fun scheduleSettle(delayMs: Long) {
        mainHandler.removeCallbacks(settleRunnable)
        mainHandler.postDelayed(settleRunnable, delayMs)
    }

    private fun onScreenSettled() {
        val snapshot = SnapshotCapture.capture(activeAppRootNode()) ?: return
        // Never snapshot Showhow's own window except PracticePayActivity (DEC-013 refinement).
        if (snapshot.packageName == packageName &&
            !PracticeGuard.shouldProcessSelfPackageSnapshot(PracticePayActivity.isForeground, snapshot)
        ) {
            return
        }

        if (BuildConfig.DEBUG && recordTask && snapshot.packageName != packageName) {
            CaptureLog.recordScreen(snapshot)
        }

        val debugLogOn = BuildConfig.DEBUG && logSanitized && snapshot.packageName != packageName
        val activeEngine = engine?.takeIf { it.isActive }

        if (snapshot.packageName != packageName && (debugLogOn || activeEngine != null)) {
            val audited = Sanitizer.sanitizeWithAudit(snapshot)
            if (debugLogOn) {
                when (val res = audited.result) {
                    is SanitizeResult.Ok -> Log.d(SANITIZED_TAG, Sanitizer.toJson(res.payload))
                    is SanitizeResult.Blocked -> Log.d(SANITIZED_TAG, "BLOCKED: ${res.reason} (${snapshot.packageName})")
                }
            }
            if (activeEngine != null) {
                SendLog.record(snapshot.packageName, audited, deduplicateSession = true)
            } else if (debugLogOn) {
                SendLog.record(snapshot.packageName, audited, deduplicateSession = true)
            }
        }

        if (activeEngine == null) return
        val decision = activeEngine.onSnapshot(snapshot)
        logDecision(decision, snapshot)
        renderDecision(decision, snapshot)
    }

    private fun scheduleCheckThisScreen(attempt: Int = 0) {
        val delay = if (attempt == 0) CHECK_SCREEN_DELAY_MS else CHECK_SCREEN_RETRY_MS
        mainHandler.postDelayed({
            val snapshot = SnapshotCapture.capture(rootInActiveWindow)
            if ((snapshot == null || snapshot.packageName == packageName) && attempt < CHECK_SCREEN_MAX_RETRIES) {
                scheduleCheckThisScreen(attempt + 1)
                return@postDelayed
            }
            val intent = Intent(this, SendsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (snapshot != null && snapshot.packageName != packageName) {
                val audited = Sanitizer.sanitizeWithAudit(snapshot)
                val entry = SendLog.record(snapshot.packageName, audited, deduplicateSession = false)
                if (entry != null) {
                    intent.putExtra(SendsActivity.EXTRA_ENTRY_ID, entry.id)
                }
            } else {
                intent.putExtra(SendsActivity.EXTRA_NO_WINDOW, true)
            }
            startActivity(intent)
        }, delay)
    }

    private fun renderDecision(decision: StepDecision, snapshot: ScreenSnapshot) {
        val ov = overlay ?: return
        val loc = Prefs.localizedContext(this)
        val appName = loc.getString(R.string.app_name)

        // Auto-pause live-call mic on blocked/private screens (banking, UPI, password) and resume on leaving.
        val isBlocked = decision is StepDecision.Blocked
        if (pausedForBlocked != isBlocked) {
            pausedForBlocked = isBlocked
            syncCallMicPause()
        }

        currentStepShow = decision as? StepDecision.Show
        when (decision) {
            is StepDecision.Show -> {
                if (isPracticeSession && isPracticeSoloMode && !practiceSoloAssisted) {
                    // Solo Confidence Run: keep ring hidden and arm 6s hesitation safety net.
                    ov.hideGuide()
                    scheduleSoloHesitation()
                    return
                }
                cancelSoloHesitation()
                val target = snapshot.elementById(decision.targetElementId)
                if (target != null && isMeaningfullyVisible(target.bounds)) {
                    ov.showRingAndHint(target.bounds, decision.hint)
                    ActionLog.recordStep(decision.hint.textFor(Prefs.currentLang))
                    speakIfChanged("show:${decision.stepId}", decision.hint)
                } else {
                    val canScroll = snapshot.elements.any { it.scrollable && it.visible }
                    if (canScroll) {
                        val (hi, en) = scrollHintFor(snapshot, clippedTarget = target?.bounds)
                        ov.showMessage(hi = hi, en = en)
                        speakIfChanged("show_scroll:${decision.stepId}", Hint(hi = hi, en = en))
                    } else {
                        val msg = loc.getString(R.string.overlay_not_found)
                        val notFoundHint = Hint(hi = msg, en = msg)
                        ov.showMessage(hi = notFoundHint.hi, en = notFoundHint.en)
                        speakIfChanged("show_not_found:${decision.stepId}", notFoundHint)
                    }
                }
            }

            is StepDecision.NotFound -> {
                if (decision.hint == null && decision.preserveRing) {
                    // Silent wait (e.g. planner call under 600 ms): keep existing ring/hint untouched.
                    return
                }
                val hint = when {
                    decision.hint != null -> decision.hint
                    decision.canScroll -> {
                        val (hi, en) = scrollHintFor(snapshot, clippedTarget = null)
                        Hint(hi = hi, en = en)
                    }
                    else -> {
                        val msg = loc.getString(R.string.overlay_not_found)
                        Hint(hi = msg, en = msg)
                    }
                }
                ov.showMessage(hint, preserveRing = decision.preserveRing)
                speakIfChanged("not_found:${decision.stepId}", hint)
            }

            is StepDecision.Say -> {
                if (decision.endsSession) {
                    stopCallMic()
                    activePlanner?.cancel()
                    activePlanner = null
                    engine = null
                    isSessionActive = false
                    ActionLog.finish(ActionOutcome.ENDED_EARLY)
                }
                ov.showSay(decision.hint, autoHide = decision.endsSession)
                speakIfChanged("say:${decision.endsSession}", decision.hint)
            }

            is StepDecision.OffPath -> {
                val msg = loc.getString(R.string.overlay_off_path)
                val offPathHint = Hint(hi = msg, en = msg)
                val backBounds = findSystemBackBounds()
                if (backBounds != null && !backBounds.isEmpty) {
                    ov.showRingAndHint(backBounds, offPathHint)
                } else {
                    ov.showMessage(hi = offPathHint.hi, en = offPathHint.en)
                }
                speakIfChanged("off_path", offPathHint)
            }

            is StepDecision.Blocked -> {
                val msg = loc.getString(R.string.overlay_blocked, appName)
                val blockedHint = Hint(hi = msg, en = msg)
                ActionLog.markBlocked()
                ov.showMessage(hi = blockedHint.hi, en = blockedHint.en)
                speakIfChanged("blocked", blockedHint)
            }

            is StepDecision.Done -> {
                if (isPracticeSession) {
                    cancelSoloHesitation()
                    ov.hideGuide()
                } else {
                    completeSessionWithVoice()
                }
            }
        }
    }

    private fun buildInteraction(event: AccessibilityEvent): UiInteraction {
        val kind = if (event.eventType == AccessibilityEvent.TYPE_VIEW_SELECTED) {
            InteractionKind.SELECT
        } else {
            InteractionKind.CLICK
        }
        val source = event.source
        if (source != null) {
            val rect = Rect()
            return try {
                source.getBoundsInScreen(rect)
                val isPwd = source.isPassword
                UiInteraction(
                    kind = kind,
                    className = source.className?.toString().orEmpty(),
                    viewId = source.viewIdResourceName,
                    text = if (isPwd) null else source.text?.toString(),
                    desc = if (isPwd) null else source.contentDescription?.toString(),
                    bounds = Rect4(rect.left, rect.top, rect.right, rect.bottom),
                )
            } finally {
                @Suppress("DEPRECATION")
                source.recycle()
            }
        }
        val isPwd = event.isPassword
        return UiInteraction(
            kind = kind,
            className = event.className?.toString().orEmpty(),
            viewId = null,
            text = if (isPwd) null else event.text?.firstOrNull()?.toString(),
            desc = if (isPwd) null else event.contentDescription?.toString(),
            bounds = Rect4(0, 0, 0, 0),
        )
    }

    /** Debug-only engine telemetry: logs decision type, stepId, target class & viewId — never raw text. */
    private fun logDecision(decision: StepDecision, snapshot: ScreenSnapshot?) {
        if (!BuildConfig.DEBUG) return
        val msg = when (decision) {
            is StepDecision.Show -> {
                val el = snapshot?.elementById(decision.targetElementId)
                "Show step=${decision.stepId} isLast=${decision.isLast} class=${el?.className} viewId=${el?.viewId}"
            }
            is StepDecision.NotFound -> "NotFound step=${decision.stepId} canScroll=${decision.canScroll}"
            is StepDecision.Say -> "Say endsSession=${decision.endsSession}"
            StepDecision.OffPath -> "OffPath pkg=${snapshot?.packageName}"
            StepDecision.Blocked -> "Blocked pkg=${snapshot?.packageName}"
            StepDecision.Done -> "Done"
        }
        Log.d(ENGINE_TAG, msg)
    }

    /**
     * Rejects sliver elements barely peeking behind the status bar or 3-button navigation bar (CHG-009),
     * so Showhow prompts the user to scroll down instead of ringing an untappable edge strip.
     *
     * Uses real WindowInsets on API 30+ (avoiding double-subtracting the nav bar from
     * displayMetrics.heightPixels, which hid bottom-bar buttons like WhatsApp's Attach icon).
     */
    private fun isMeaningfullyVisible(bounds: Rect4): Boolean {
        if (bounds.isEmpty) return false
        val dm = resources.displayMetrics
        val minTappablePx = (24f * dm.density).toInt()
        val (usableTop, usableBottom) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = getSystemService(android.view.WindowManager::class.java)
            val metrics = wm?.currentWindowMetrics
            if (metrics != null) {
                val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                    android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars(),
                )
                val fullHeight = metrics.bounds.height()
                insets.top to (fullHeight - insets.bottom).coerceAtLeast(insets.top + minTappablePx)
            } else {
                (24f * dm.density).toInt() to dm.heightPixels
            }
        } else {
            (24f * dm.density).toInt() to dm.heightPixels
        }
        val visibleTop = bounds.top.coerceAtLeast(usableTop)
        val visibleBottom = bounds.bottom.coerceAtMost(usableBottom)
        return (visibleBottom - visibleTop) >= minTappablePx
    }

    /**
     * Prefers the topmost TYPE_APPLICATION window on screen (e.g. WhatsApp's floating
     * Attach popup OR Android's cross-package Photo Picker bottom sheet), falling back to [rootInActiveWindow].
     */
    private fun activeAppRootNode(): android.view.accessibility.AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        val activePkg = active?.packageName?.toString()
        if (activePkg == packageName) return active
        val allWindows = try {
            windows
        } catch (_: Exception) {
            return active
        }
        val topAppWindow = allWindows
            .asSequence()
            .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .filter { w ->
                val root = w.root ?: return@filter false
                val pkg = root.packageName?.toString()
                pkg != null && pkg != packageName && root.childCount > 0
            }
            .maxByOrNull { it.layer }
        return topAppWindow?.root ?: active
    }

    /**
     * Locates the system navigation bar's Back button (works on both left-back Pixel and right-back Samsung)
     * via read-only window inspection, recycling every node immediately. Returns null in gesture navigation.
     */
    private fun findSystemBackBounds(): Rect4? {
        val allWindows = try {
            windows
        } catch (_: Exception) {
            return null
        }
        val rect = Rect()
        for (window in allWindows) {
            if (window.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM) continue
            val root = window.root ?: continue
            try {
                val found = findBackNodeBounds(root, rect, depth = 0)
                if (found != null) return found
            } finally {
                @Suppress("DEPRECATION")
                root.recycle()
            }
        }
        return null
    }

    private fun findBackNodeBounds(
        node: android.view.accessibility.AccessibilityNodeInfo,
        rect: Rect,
        depth: Int,
    ): Rect4? {
        if (depth >= 12) return null
        val viewId = node.viewIdResourceName.orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val isBack = viewId.endsWith(":id/back") ||
            desc.equals("Back", ignoreCase = true) ||
            desc == "वापस जाएँ"
        if (isBack && node.isVisibleToUser) {
            node.getBoundsInScreen(rect)
            val r = Rect4(rect.left, rect.top, rect.right, rect.bottom)
            if (!r.isEmpty) return r
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                val found = findBackNodeBounds(child, rect, depth + 1)
                if (found != null) return found
            } finally {
                @Suppress("DEPRECATION")
                child.recycle()
            }
        }
        return null
    }

    private fun scrollHintFor(snapshot: ScreenSnapshot, clippedTarget: Rect4?): Pair<String, String> {
        val loc = Prefs.localizedContext(this)
        val dm = resources.displayMetrics
        if (clippedTarget != null && !clippedTarget.isEmpty) {
            val midY = (clippedTarget.top + clippedTarget.bottom) / 2
            val msg = if (midY < dm.heightPixels / 2) {
                loc.getString(R.string.overlay_scroll_up)
            } else {
                loc.getString(R.string.overlay_scroll)
            }
            return msg to msg
        }
        val canDown = snapshot.elements.any { it.scrollable && it.visible && it.canScrollForward }
        val canUp = snapshot.elements.any { it.scrollable && it.visible && it.canScrollBackward }
        val msg = when {
            canUp && !canDown -> loc.getString(R.string.overlay_scroll_up)
            canUp && canDown -> loc.getString(R.string.overlay_scroll_both)
            else -> loc.getString(R.string.overlay_scroll)
        }
        return msg to msg
    }

    private fun openSheet() {
        startActivity(Intent(this, ListenSheetActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
