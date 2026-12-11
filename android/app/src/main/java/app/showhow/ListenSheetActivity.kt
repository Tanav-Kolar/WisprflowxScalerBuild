package app.showhow

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        micPermanentlyDenied = !granted && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ModelRegistry.init(this)
        micGranted = hasMicPermission()
        flows = FlowAssets.loadAll(this)
        setContent { MaterialTheme { Sheet() } }
    }

    override fun onResume() {
        super.onResume()
        micGranted = hasMicPermission()
        if (micGranted) micPermanentlyDenied = false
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
        var comingSoon by remember { mutableStateOf(false) }
        var showServiceOffWarning by remember { mutableStateOf(false) }
        var queryText by remember { mutableStateOf("") }
        var isRouting by remember { mutableStateOf(false) }
        var feedbackBanner by remember { mutableStateOf<String?>(null) }
        var feedbackIsError by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val appName = stringResource(R.string.app_name)
        val refusalHint = remember(appName) {
            Hint(
                hi = getString(R.string.refusal_hi, appName),
                en = getString(R.string.refusal_en, appName),
            )
        }
        val unclearHint = remember {
            Hint(
                hi = getString(R.string.unclear_hi),
                en = getString(R.string.unclear_en),
            )
        }

        fun submitQuery() {
            val raw = queryText.trim()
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
                        feedbackBanner = getString(R.string.sheet_understood, result.flow.title.hi, result.flow.title.en)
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
                        feedbackBanner = getString(R.string.sheet_understood, result.goal, result.goal)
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
                        feedbackBanner = "${result.hint.hi}\n${result.hint.en}"
                        isRouting = false
                    }
                    is RouteResult.Unclear -> {
                        feedbackIsError = true
                        feedbackBanner = "${result.hint.hi}\n${result.hint.en}"
                        isRouting = false
                    }
                }
            }
        }

        val status = stringResource(
            when {
                comingSoon -> R.string.sheet_coming_soon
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
                onClick = ::finish,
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
                    Box(
                        Modifier.size(96.dp).clip(CircleShape)
                            .background(Color(0xFFFFD600))
                            .border(3.dp, Color.Black, CircleShape)
                            .semantics { contentDescription = micDescription }
                            .clickable(role = Role.Button) {
                                if (micGranted) {
                                    comingSoon = true // NEEDS CLARIFICATION: no speech recognition until Spec 04
                                } else if (micPermanentlyDenied) {
                                    openAppSettings()
                                } else {
                                    askMic.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text("🎤", fontSize = 44.sp) }
                    if (!micGranted && micPermanentlyDenied) {
                        Button(onClick = ::openAppSettings) {
                            Text(stringResource(R.string.open_app_settings))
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
                            enabled = !isRouting,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { submitQuery() }),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = ::submitQuery,
                            enabled = !isRouting && queryText.isNotBlank(),
                            modifier = Modifier.heightIn(min = 52.dp),
                        ) {
                            Text(stringResource(R.string.sheet_send))
                        }
                    }

                    feedbackBanner?.let { msg ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = if (feedbackIsError) Color(0xFFFFEBEE) else Color(0xFFFFF8D6),
                        ) {
                            Text(
                                text = msg,
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (feedbackIsError) MaterialTheme.colorScheme.error else Color.Black,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    if (flows.isNotEmpty()) {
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
                                    containerColor = Color.Black,
                                    contentColor = Color.White,
                                ),
                            ) {
                                Text(flow.title.en, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    if (ShowhowService.isSessionActive) {
                        Button(
                            onClick = {
                                ShowhowService.stopSession()
                                finish()
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFFFD600),
                                contentColor = Color.Black,
                            ),
                        ) {
                            Text(
                                stringResource(R.string.overlay_stop_en),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            )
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
