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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
        Column(Modifier.statusBarsPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Text(
                stringResource(if (ShowhowService.isConnected) R.string.status_on else R.string.status_off),
                style = MaterialTheme.typography.titleLarge,
            )
            Button(onClick = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                Text(stringResource(R.string.open_accessibility_settings))
            }
            Text(
                stringResource(R.string.setup_both_toggles_note, stringResource(R.string.app_name)),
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
    }
}
