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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
                Modifier.fillMaxWidth().clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            ) {
                Column(
                    Modifier.navigationBarsPadding().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(status, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Box(
                        Modifier.size(112.dp).clip(CircleShape)
                            .background(Color(0xFFFFD600))
                            .border(3.dp, Color.Black, CircleShape)
                            .semantics { contentDescription = micDescription }
                            .clickable(role = Role.Button) {
                                if (micGranted) {
                                    comingSoon = true // NEEDS CLARIFICATION: no speech recognition until a later spec
                                } else if (micPermanentlyDenied) {
                                    openAppSettings()
                                } else {
                                    askMic.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text("🎤", fontSize = 52.sp) }
                    if (!micGranted && micPermanentlyDenied) {
                        Button(onClick = ::openAppSettings) {
                            Text(stringResource(R.string.open_app_settings))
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
