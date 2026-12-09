package app.showhow

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import android.os.Bundle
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private var serviceOn by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }

    override fun onResume() {
        super.onResume()
        serviceOn = isServiceEnabled()
    }

    private fun isServiceEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        val me = ComponentName(this, ShowhowService::class.java)
        return enabled?.split(':')?.any { ComponentName.unflattenFromString(it) == me } == true
    }

    @androidx.compose.runtime.Composable
    private fun Screen() {
        Column(Modifier.statusBarsPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Text(
                stringResource(if (serviceOn) R.string.status_on else R.string.status_off),
                style = MaterialTheme.typography.titleLarge,
            )
            Button(onClick = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                Text(stringResource(R.string.open_accessibility_settings))
            }
            Text(stringResource(R.string.restricted_settings_note), style = MaterialTheme.typography.bodyMedium)
            if (BuildConfig.DEBUG) DebugSection()
        }
    }

    @androidx.compose.runtime.Composable
    private fun DebugSection() {
        val prefs = Prefs.get(this)
        var dump by remember { mutableStateOf(prefs.getBoolean(Prefs.KEY_DUMP_TREE, false)) }
        Text(stringResource(R.string.debug_section), style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = dump, onCheckedChange = {
                dump = it
                prefs.edit().putBoolean(Prefs.KEY_DUMP_TREE, it).apply()
            })
            Text(stringResource(R.string.debug_dump_tree))
        }
    }
}
