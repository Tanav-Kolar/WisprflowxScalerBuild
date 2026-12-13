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
import app.showhow.sanitizer.SanitizeResult
import app.showhow.sanitizer.Sanitizer
import app.showhow.sanitizer.SendLog
import app.showhow.voice.AndroidTts
import app.showhow.voice.CallMicLoop
import app.showhow.voice.ConsentReply
import app.showhow.voice.MidSessionCommand
import app.showhow.voice.PcmAudio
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

        /** True when the user muted the live-call mic for the current session. */
        var isMicMuted by mutableStateOf(false)
            private set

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

        fun toggleMicMute() {
            instance?.onToggleMute()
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
    private var pausedForBlocked = false
    private var pausedForSheet = false
    private var handlingCallUtterance = false
    private var pendingSuggestedGoal: String? = null
    private var cachedFlows: List<Flow> = emptyList()

    private val settleRunnable = Runnable { onScreenSettled() }

    override fun onServiceConnected() {
        instance = this
        Prefs.init(this)
        isConnected = true
        cachedFlows = FlowAssets.loadAll(this)
        tts = SarvamBulbulSpeaker(AndroidTts(this))
        hindiTtsAvailable = tts?.hindiVoiceAvailable ?: true
        overlay = Overlay(
            context = this,
            onStopClicked = { endSession() },
            onRepeatClicked = { repeatCurrentHint() },
            onMuteToggled = { onToggleMute() },
        )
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
        // Ignore events emitted by Showhow's own overlays or closing sheet (CHG-002).
        if (event.packageName?.toString() == packageName) return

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
                        completeSessionWithVoice()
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
        updateCallBar()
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
        updateCallBar()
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
        overlay?.setCallBarState(CallBarState.HIDDEN, showMuteButton = false)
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
        cancelIdleNudge()
        stopCallMic()
        tts?.stop()
        speakDeduper.reset()
        lastSpokenHint = null
        pendingSuggestedGoal = null
        pausedForBlocked = false
        isMicMuted = false
        activePlanner?.cancel()
        activePlanner = null
        engine?.stop()
        engine = null
        isSessionActive = false
        ActionLog.finish(ActionOutcome.STOPPED)
        overlay?.hideAll()
    }

    private fun hasMicPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun startCallMicIfAllowed() {
        stopCallMic()
        pausedForBlocked = false
        isMicMuted = false
        if (!liveCallMode || !hasMicPermission()) return
        val loop = CallMicLoop(
            isAssistantSpeaking = { tts?.isSpeaking == true },
            onBargeIn = {
                mainHandler.post {
                    tts?.stop()
                    updateCallBar()
                }
            },
            onUtterance = { audio -> handleLiveCallUtterance(audio) },
        )
        callMicLoop = loop
        loop.setPaused(pausedForSheet || pausedForBlocked || isMicMuted)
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

    private fun onToggleMute() {
        isMicMuted = !isMicMuted
        syncCallMicPause()
        updateCallBar()
    }

    private fun syncCallMicPause() {
        callMicLoop?.setPaused(pausedForSheet || pausedForBlocked || isMicMuted || handlingCallUtterance)
    }

    private fun updateCallBar() {
        val ov = overlay ?: return
        if (!isSessionActive) {
            ov.setCallBarState(CallBarState.HIDDEN, showMuteButton = false)
            return
        }
        val micCapable = liveCallMode && hasMicPermission()
        val state = when {
            pausedForBlocked -> CallBarState.PRIVATE_PAUSED
            handlingCallUtterance -> CallBarState.THINKING
            tts?.isSpeaking == true -> CallBarState.SPEAKING
            !micCapable || isMicMuted -> CallBarState.MUTED
            else -> CallBarState.LISTENING
        }
        ov.setCallBarState(state, showMuteButton = micCapable && !pausedForBlocked)
    }

    private fun speakDirect(hint: Hint, onDone: (() -> Unit)? = null) {
        val engineTts = tts
        hindiTtsAvailable = engineTts?.hindiVoiceAvailable ?: true
        if (!speakHints || engineTts == null) {
            onDone?.invoke()
            return
        }
        lastSpokenHint = hint
        engineTts.speak(hint) {
            mainHandler.post {
                updateCallBar()
                onDone?.invoke()
            }
        }
        updateCallBar()
    }

    private val idleNudgeRunnable = Runnable {
        if (!isSessionActive || pausedForBlocked || handlingCallUtterance || !speakHints) return@Runnable
        val engineTts = tts ?: return@Runnable
        val hint = lastSpokenHint ?: return@Runnable
        if (!engineTts.isSpeaking) {
            engineTts.speak(hint) {
                mainHandler.post {
                    updateCallBar()
                    scheduleIdleNudge(IDLE_NUDGE_REPEAT_MS)
                }
            }
            updateCallBar()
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
                updateCallBar()
                if (shouldNudge) {
                    scheduleIdleNudge(IDLE_NUDGE_INITIAL_MS)
                }
            }
        }
        updateCallBar()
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
            updateCallBar()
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
                                updateCallBar()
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
                                updateCallBar()
                            } else {
                                routeMidSessionUtterance(cmd.text)
                            }
                        }
                    }
                } else {
                    handlingCallUtterance = false
                    syncCallMicPause()
                    updateCallBar()
                }
            }
        }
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
                is RouteResult.Refuse -> {
                    overlay?.showSay(result.hint, autoHide = false)
                    speakDirect(result.hint)
                }
                is RouteResult.Unclear -> {
                    speakDirect(result.hint)
                }
            }
            syncCallMicPause()
            updateCallBar()
        }
    }

    private fun scheduleSettle(delayMs: Long) {
        mainHandler.removeCallbacks(settleRunnable)
        mainHandler.postDelayed(settleRunnable, delayMs)
    }

    private fun onScreenSettled() {
        val snapshot = SnapshotCapture.capture(rootInActiveWindow) ?: return
        // Never snapshot Showhow's own window (CHG-002).
        if (snapshot.packageName == packageName) return

        if (BuildConfig.DEBUG && recordTask) {
            CaptureLog.recordScreen(snapshot)
        }

        val debugLogOn = BuildConfig.DEBUG && logSanitized
        val activeEngine = engine?.takeIf { it.isActive }

        if (debugLogOn || activeEngine != null) {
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
            updateCallBar()
        }

        when (decision) {
            is StepDecision.Show -> {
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
                    ov.setCallBarState(CallBarState.HIDDEN, showMuteButton = false)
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
                completeSessionWithVoice()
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
     */
    private fun isMeaningfullyVisible(bounds: Rect4): Boolean {
        if (bounds.isEmpty) return false
        val dm = resources.displayMetrics
        val minTappablePx = (48f * dm.density).toInt()
        val navBarReservePx = (56f * dm.density).toInt()
        val statusBarReservePx = (24f * dm.density).toInt()
        val usableTop = statusBarReservePx
        val usableBottom = (dm.heightPixels - navBarReservePx).coerceAtLeast(usableTop + minTappablePx)
        val visibleTop = bounds.top.coerceAtLeast(usableTop)
        val visibleBottom = bounds.bottom.coerceAtMost(usableBottom)
        return (visibleBottom - visibleTop) >= minTappablePx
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
