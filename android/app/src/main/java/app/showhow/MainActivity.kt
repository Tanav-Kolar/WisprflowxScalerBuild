package app.showhow

import android.content.Intent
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Screen() } } }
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
            Button(onClick = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                Text(stringResource(R.string.open_accessibility_settings))
            }
            OutlinedButton(onClick = { startActivity(Intent(this@MainActivity, SendsActivity::class.java)) }) {
                Text(stringResource(R.string.what_sends_button, appName))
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
    }
}
