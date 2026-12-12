package app.showhow

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showhow.model.ModelRegistry
import app.showhow.voice.Recorder
import app.showhow.voice.SttResult
import app.showhow.voice.VoiceRegistry
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Translucent listening & guided-flow sheet over the current app.
 * Own task (see manifest), so finish() returns the user to the app they were in.
 */
class ListenSheetActivity : ComponentActivity() {
    private var micGranted by mutableStateOf(false)
    private var micPermanentlyDenied by mutableStateOf(false)
    private var flows by mutableStateOf<List<Flow>>(emptyList())

    private var pendingStartRecording by mutableStateOf(false)

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        micPermanentlyDenied = !granted && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        if (granted) {
            pendingStartRecording = true
        }
    }

    override fun attachBaseContext(newBase: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            super.attachBaseContext(Prefs.localizedContext(newBase))
        } else {
            super.attachBaseContext(newBase)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        ModelRegistry.init(this)
        micGranted = hasMicPermission()
        flows = FlowAssets.loadAll(this)
        if (SetupActivity.isOnReadyScreen) {
            Toast.makeText(this, getString(R.string.setup_try_it_toast), Toast.LENGTH_SHORT).show()
        }
        setContent { ShowhowTheme { Sheet() } }
    }

    override fun onResume() {
        super.onResume()
        micGranted = hasMicPermission()
        if (micGranted) micPermanentlyDenied = false
        ShowhowService.stopSpeaking()
        ShowhowService.pauseCallMicForSheet(true)
    }

    override fun onPause() {
        ShowhowService.pauseCallMicForSheet(false)
        super.onPause()
    }

    private fun hasMicPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun openAppSettings() {
        startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            ),
        )
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    @Composable
    private fun Sheet() {
        var showServiceOffWarning by remember { mutableStateOf(false) }
        var queryText by remember { mutableStateOf("") }
        var isRecording by remember { mutableStateOf(false) }
        var isTranscribing by remember { mutableStateOf(false) }
        var isRouting by remember { mutableStateOf(false) }
        var heardText by remember { mutableStateOf<String?>(null) }
        var feedbackBanner by remember { mutableStateOf<String?>(null) }
        var feedbackIsError by remember { mutableStateOf(false) }
        var autoRearmCount by remember { mutableIntStateOf(0) }
        val recorder = remember { Recorder() }
        var voiceJob by remember { mutableStateOf<Job?>(null) }
        val scope = rememberCoroutineScope()
        val appName = stringResource(R.string.app_name)
        val refusalMsg = stringResource(R.string.refusal_text, appName)
        val refusalHint = remember(refusalMsg) {
            Hint(hi = refusalMsg, en = refusalMsg)
        }
        val unclearMsg = stringResource(R.string.unclear_text)
        val unclearHint = remember(unclearMsg) {
            Hint(hi = unclearMsg, en = unclearMsg)
        }

        DisposableEffect(Unit) {
            onDispose {
                recorder.requestStop()
                voiceJob?.cancel()
            }
        }

        lateinit var startVoiceCapture: () -> Unit

        fun routeText(rawInput: String, fromVoice: Boolean) {
            val raw = rawInput.trim()
            if (raw.isEmpty() || isRouting) return
            isRouting = true
            feedbackIsError = false
            feedbackBanner = getString(R.string.sheet_thinking)
            scope.launch {
                val router = IntentRouter(
                    flows = flows,
                    resilient = ModelRegistry.newResilient(),
                    refusalHint = refusalHint,
                    unclearHint = unclearHint,
                )
                when (val result = router.route(raw)) {
                    is RouteResult.StartFlow -> {
                        feedbackIsError = false
                        feedbackBanner = getString(R.string.sheet_understood, result.flow.title.textFor(Prefs.currentLang))
                        delay(650L)
                        if (ShowhowService.startFlow(result.flow)) {
                            finish()
                        } else {
                            showServiceOffWarning = true
                            isRouting = false
                        }
                    }
                    is RouteResult.OpenGoal -> {
                        feedbackIsError = false
                        feedbackBanner = getString(R.string.sheet_understood, result.goal)
                        delay(650L)
                        if (ShowhowService.startPlannerGoal(result.goal)) {
                            finish()
                        } else {
                            showServiceOffWarning = true
                            isRouting = false
                        }
                    }
                    is RouteResult.Refuse -> {
                        feedbackIsError = true
                        feedbackBanner = result.hint.textFor(Prefs.currentLang)
                        isRouting = false
                        ShowhowService.speakNow(result.hint)
                    }
                    is RouteResult.Unclear -> {
                        feedbackIsError = true
                        feedbackBanner = result.hint.textFor(Prefs.currentLang)
                        isRouting = false
                        val shouldRearm = fromVoice && autoRearmCount == 0
                        if (shouldRearm) {
                            autoRearmCount += 1
                            // Wait for TTS "say it again" to finish before re-arming mic so Showhow never records itself.
                            var rearmed = false
                            val triggerRearm = {
                                if (!rearmed && !isFinishing) {
                                    rearmed = true
                                    startVoiceCapture()
                                }
                            }
                            ShowhowService.speakNow(result.hint) {
                                runOnUiThread { triggerRearm() }
                            }
                            delay(3_200L)
                            triggerRearm()
                        } else {
                            ShowhowService.speakNow(result.hint)
                        }
                    }
                }
            }
        }

        startVoiceCapture = {
            if (isRecording) {
                recorder.requestStop()
            } else if (!isTranscribing && !isRouting) {
                ShowhowService.stopSpeaking()
                isRecording = true
                heardText = null
                feedbackBanner = null
                feedbackIsError = false
                voiceJob?.cancel()
                voiceJob = scope.launch {
                    val audio = recorder.recordUtterance()
                    isRecording = false
                    if (audio == null) {
                        feedbackIsError = true
                        feedbackBanner = getString(R.string.sheet_stt_error)
                        return@launch
                    }
                    isTranscribing = true
                    val sttResult = try {
                        VoiceRegistry.buildStt(this@ListenSheetActivity)
                            .transcribe(audio, langHint = Prefs.currentLang.bcp47)
                    } finally {
                        audio.clear()
                    }
                    isTranscribing = false
                    when (sttResult) {
                        is SttResult.Ok -> {
                            heardText = sttResult.text
                            routeText(sttResult.text, fromVoice = true)
                        }
                        is SttResult.Error -> {
                            feedbackIsError = true
                            feedbackBanner = getString(R.string.sheet_stt_error)
                        }
                    }
                }
            }
        }

        if (pendingStartRecording && micGranted) {
            pendingStartRecording = false
            startVoiceCapture()
        }

        val infinite = rememberInfiniteTransition(label = "micPulse")
        val pulseScale by infinite.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.12f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 650),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "micScale",
        )

        val status = stringResource(
            when {
                isRecording -> R.string.sheet_speak_prompt
                isTranscribing -> R.string.sheet_transcribing
                ShowhowService.isSessionActive -> R.string.sheet_active_heading
                micGranted -> R.string.sheet_status_ready
                else -> R.string.sheet_status_need_permission
            },
        )
        val micDescription = stringResource(R.string.mic_description)
        // Tapping the dimmed area closes the sheet; taps on the sheet itself are swallowed.
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)).clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    recorder.requestStop()
                    finish()
                },
            ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                Modifier.fillMaxWidth().imePadding().clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = ShowhowColors.IvoryBg,
            ) {
                Column(
                    Modifier
                        .navigationBarsPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(status, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)

                    // Mid-session controls (Spec 04 Section 4): Say it again, Stop, and Mic
                    if (ShowhowService.isSessionActive) {
                        Button(
                            onClick = {
                                ShowhowService.repeatLastHint()
                                finish()
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ShowhowColors.IndigoPrimary,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(
                                stringResource(R.string.sheet_say_again_button),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Button(
                            onClick = {
                                ShowhowService.stopSession()
                                finish()
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ShowhowColors.TealAccent,
                                contentColor = Color.White,
                            ),
                        ) {
                            Text(
                                stringResource(R.string.sheet_stop_button),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    Box(
                        Modifier
                            .size(96.dp)
                            .scale(if (isRecording) pulseScale else 1f)
                            .clip(CircleShape)
                            .background(if (isRecording) ShowhowColors.CoralError else ShowhowColors.IndigoPrimary)
                            .border(3.dp, ShowhowColors.TealBright, CircleShape)
                            .semantics { contentDescription = micDescription }
                            .clickable(role = Role.Button) {
                                if (micGranted) {
                                    autoRearmCount = 0
                                    startVoiceCapture()
                                } else if (micPermanentlyDenied) {
                                    openAppSettings()
                                } else {
                                    askMic.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text(if (isRecording) "⏹" else "🎤", fontSize = 42.sp) }

                    if (!micGranted && micPermanentlyDenied) {
                        Button(onClick = ::openAppSettings) {
                            Text(stringResource(R.string.open_app_settings))
                        }
                    }

                    heardText?.let { said ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = ShowhowColors.TealSoft,
                        ) {
                            Text(
                                text = stringResource(R.string.sheet_you_said, said),
                                modifier = Modifier.padding(14.dp),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = ShowhowColors.TealDark,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = queryText,
                            onValueChange = { queryText = it },
                            placeholder = { Text(stringResource(R.string.sheet_type_placeholder)) },
                            singleLine = true,
                            enabled = !isRouting && !isRecording && !isTranscribing,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { routeText(queryText, fromVoice = false) }),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = { routeText(queryText, fromVoice = false) },
                            enabled = !isRouting && !isRecording && !isTranscribing && queryText.isNotBlank(),
                            modifier = Modifier.heightIn(min = 52.dp),
                        ) {
                            Text(stringResource(R.string.sheet_send))
                        }
                    }

                    feedbackBanner?.let { msg ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = if (feedbackIsError) ShowhowColors.CoralSoft else ShowhowColors.IndigoSoft,
                        ) {
                            Text(
                                text = msg,
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (feedbackIsError) ShowhowColors.CoralError else ShowhowColors.DeepSlate,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    if (!ShowhowService.isSessionActive && flows.isNotEmpty()) {
                        Text(
                            stringResource(R.string.sheet_flows_heading),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        flows.forEach { flow ->
                            Button(
                                onClick = {
                                    if (ShowhowService.startFlow(flow)) {
                                        finish()
                                    } else {
                                        showServiceOffWarning = true
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ShowhowColors.IndigoPrimary,
                                    contentColor = Color.White,
                                ),
                            ) {
                                Text(flow.title.textFor(Prefs.currentLang), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            if (ShowhowService.checkThisScreen()) {
                                finish()
                            } else {
                                showServiceOffWarning = true
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(stringResource(R.string.check_this_screen_button), fontWeight = FontWeight.SemiBold)
                    }

                    TextButton(
                        onClick = {
                            startActivity(Intent(this@ListenSheetActivity, SendsActivity::class.java))
                            finish()
                        },
                    ) {
                        Text(stringResource(R.string.what_sends_button, stringResource(R.string.app_name)))
                    }

                    if (showServiceOffWarning || !ShowhowService.isConnected) {
                        Text(
                            stringResource(R.string.sheet_service_off_guidance, stringResource(R.string.app_name)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                        Button(onClick = ::openAccessibilitySettings) {
                            Text(stringResource(R.string.open_accessibility_settings))
                        }
                    }

                    Text(
                        stringResource(R.string.sheet_tagline, stringResource(R.string.app_name)),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
