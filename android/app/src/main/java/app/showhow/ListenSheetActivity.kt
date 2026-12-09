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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Placeholder listening sheet: translucent bottom sheet over the current app.
 * Own task (see manifest), so finish() returns the user to the app they were in.
 */
class ListenSheetActivity : ComponentActivity() {
    private var micGranted by mutableStateOf(false)
    private var micPermanentlyDenied by mutableStateOf(false)
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        micPermanentlyDenied = !granted && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        micGranted = hasMicPermission()
        if (!micGranted) askMic.launch(Manifest.permission.RECORD_AUDIO)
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

    @Composable
    private fun Sheet() {
        var comingSoon by remember { mutableStateOf(false) }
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
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text(status, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Box(
                        Modifier.size(120.dp).clip(CircleShape)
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
                    ) { Text("🎤", fontSize = 56.sp) }
                    if (!micGranted && micPermanentlyDenied) {
                        Button(onClick = ::openAppSettings) {
                            Text(stringResource(R.string.open_app_settings))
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
