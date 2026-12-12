package app.showhow

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.showhow.model.ModelRegistry
import app.showhow.model.OnDeviceBackend
import app.showhow.net.Egress
import app.showhow.voice.OnDeviceStt
import app.showhow.voice.VoiceRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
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

        val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val setupStep = SetupRouter.entryStep(
            serviceConnected = ShowhowService.isConnected,
            micGranted = micGranted,
            hasSavedLanguage = Prefs.hasSavedLanguage(this),
        )
        if (setupStep != null) {
            startActivity(SetupActivity.intent(this, setupStep))
            finish()
            return
        }

        setContent {
            ShowhowTheme {
                Surface(Modifier.fillMaxSize(), color = ShowhowColors.IvoryBg) { Screen() }
            }
        }
    }

    @Composable
    private fun Screen() {
        val appName = stringResource(R.string.app_name)
        Column(
            Modifier
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(appName, style = MaterialTheme.typography.headlineMedium)
            Text(
                stringResource(if (ShowhowService.isConnected) R.string.status_on else R.string.status_off),
                style = MaterialTheme.typography.titleLarge,
            )
            Button(onClick = { startActivity(SetupActivity.intent(this@MainActivity, SetupStep.LANGUAGE)) }) {
                Text(stringResource(R.string.main_setup_button))
            }
            OutlinedButton(onClick = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                Text(stringResource(R.string.open_accessibility_settings))
            }
            OutlinedButton(onClick = { startActivity(Intent(this@MainActivity, SendsActivity::class.java)) }) {
                Text(stringResource(R.string.what_sends_button, appName))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Switch(
                    checked = ShowhowService.speakHints,
                    onCheckedChange = { Prefs.setSpeakHints(this@MainActivity, it) },
                )
                Text(stringResource(R.string.main_speak_hints))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Switch(
                    checked = ShowhowService.liveCallMode,
                    onCheckedChange = { Prefs.setLiveCallMode(this@MainActivity, it) },
                )
                Text(stringResource(R.string.main_live_call_mode))
            }
            if (!ShowhowService.hindiTtsAvailable) {
                Text(
                    stringResource(R.string.main_hindi_tts_missing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                stringResource(R.string.setup_both_toggles_note, appName),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(stringResource(R.string.restricted_settings_note), style = MaterialTheme.typography.bodyMedium)
            if (BuildConfig.DEBUG) DebugSection()
        }
    }

    @Composable
    private fun DebugSection() {
        Text(stringResource(R.string.debug_section), style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(
                checked = ShowhowService.dumpTree,
                onCheckedChange = { ShowhowService.dumpTree = it },
            )
            Text(stringResource(R.string.debug_dump_tree))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(
                checked = ShowhowService.logSanitized,
                onCheckedChange = { ShowhowService.logSanitized = it },
            )
            Text(stringResource(R.string.debug_log_sanitized))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(
                checked = ShowhowService.recordTask,
                onCheckedChange = { ShowhowService.setRecording(it) },
            )
            Text(stringResource(R.string.debug_record_task))
        }
        OutlinedTextField(
            value = ShowhowService.recordGoal,
            onValueChange = { ShowhowService.recordGoal = it },
            label = { Text(stringResource(R.string.debug_record_goal)) },
            singleLine = true,
            enabled = !ShowhowService.recordTask,
            modifier = Modifier.fillMaxWidth(),
        )

        var serverUrl by remember { mutableStateOf(Egress.baseUrl) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) { ModelRegistry.refreshProviders() }
        }
        OutlinedTextField(
            value = serverUrl,
            onValueChange = {
                serverUrl = it
                Egress.baseUrl = it
            },
            label = { Text(stringResource(R.string.debug_server_url)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.debug_model_picker), style = MaterialTheme.typography.titleSmall)
            OutlinedButton(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { ModelRegistry.refreshProviders() }
                    }
                },
            ) {
                Text(stringResource(R.string.debug_model_refresh))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = ModelRegistry.selectedId == ModelRegistry.AUTO_ID,
                onClick = { ModelRegistry.select(ModelRegistry.AUTO_ID) },
                label = { Text(stringResource(R.string.debug_model_auto)) },
            )
            ModelRegistry.serverProviders.forEach { p ->
                val id = "server:${p.name}"
                FilterChip(
                    selected = ModelRegistry.selectedId == id,
                    onClick = { ModelRegistry.select(id) },
                    label = { Text("${p.name} (${p.model})") },
                )
            }
            val onDeviceOk = ModelRegistry.onDeviceAvailable()
            FilterChip(
                selected = ModelRegistry.selectedId == OnDeviceBackend.ID,
                onClick = { if (onDeviceOk) ModelRegistry.select(OnDeviceBackend.ID) },
                enabled = onDeviceOk,
                label = {
                    val suffix = if (onDeviceOk) "" else " — ${ModelRegistry.onDeviceUnavailableReason()}"
                    Text("${stringResource(R.string.debug_model_ondevice)}$suffix")
                },
            )
        }

        Text(stringResource(R.string.debug_stt_picker), style = MaterialTheme.typography.titleSmall)
        val onDeviceSttOk = remember { OnDeviceStt.isAvailable(this@MainActivity) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = VoiceRegistry.selectedSttId == VoiceRegistry.SERVER_SARVAM,
                onClick = { VoiceRegistry.selectStt(VoiceRegistry.SERVER_SARVAM) },
                label = { Text(stringResource(R.string.debug_stt_server)) },
            )
            FilterChip(
                selected = VoiceRegistry.selectedSttId == VoiceRegistry.ON_DEVICE,
                onClick = { if (onDeviceSttOk) VoiceRegistry.selectStt(VoiceRegistry.ON_DEVICE) },
                enabled = onDeviceSttOk,
                label = { Text(stringResource(R.string.debug_stt_ondevice)) },
            )
        }
    }
}
