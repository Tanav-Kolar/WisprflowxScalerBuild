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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showhow.model.ModelRegistry
import app.showhow.model.OnDeviceBackend
import app.showhow.net.Egress
import app.showhow.practice.PracticePayActivity
import app.showhow.voice.OnDeviceStt
import app.showhow.voice.VoiceRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class MainTab(val iconGlyph: String, val labelRes: Int) {
    HOME("⌂", R.string.nav_home),
    ACTIVITY("◷", R.string.nav_activity),
    SETTINGS("⚙", R.string.nav_settings),
}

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

        val bundledFlows = FlowAssets.loadUserFlows(this)
        setContent {
            ShowhowTheme {
                MainShell(bundledFlows = bundledFlows)
            }
        }
    }

    override fun onPause() {
        ShowhowService.stopSpeaking()
        super.onPause()
    }

    @Composable
    private fun MainShell(bundledFlows: List<Flow>) {
        var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
        // In-app Voice Tour step: -1 = inactive, 0..3 = active guided walkthrough step.
        var tourStep by rememberSaveable { mutableIntStateOf(-1) }
        val activeTab = MainTab.entries[selectedTabIndex]
        val appName = stringResource(R.string.app_name)

        val tourTexts = listOf(
            stringResource(R.string.tour_step_1, appName),
            stringResource(R.string.tour_step_2),
            stringResource(R.string.tour_step_3, appName),
            stringResource(R.string.tour_step_4, appName),
        )

        fun speakTourStep(stepIdx: Int) {
            val text = tourTexts.getOrNull(stepIdx) ?: return
            ShowhowService.speakNow(Hint(hi = text, en = text))
        }

        fun goToTourStep(stepIdx: Int) {
            if (stepIdx !in tourTexts.indices) {
                tourStep = -1
                ShowhowService.stopSpeaking()
                return
            }
            tourStep = stepIdx
            selectedTabIndex = when (stepIdx) {
                0, 1 -> MainTab.HOME.ordinal
                2 -> MainTab.ACTIVITY.ordinal
                else -> MainTab.SETTINGS.ordinal
            }
            speakTourStep(stepIdx)
        }

        DisposableEffect(Unit) {
            onDispose { ShowhowService.stopSpeaking() }
        }

        Scaffold(
            containerColor = ShowhowColors.IvoryBg,
            topBar = {
                TopHeader(
                    appName = appName,
                    isConnected = ShowhowService.isConnected,
                    onLanguageClick = {
                        tourStep = -1
                        ShowhowService.stopSpeaking()
                        startActivity(SetupActivity.intent(this@MainActivity, SetupStep.LANGUAGE))
                    },
                )
            },
            bottomBar = {
                Column(modifier = Modifier.navigationBarsPadding()) {
                    if (tourStep in tourTexts.indices) {
                        VoiceTourBanner(
                            stepIndex = tourStep,
                            totalSteps = tourTexts.size,
                            text = tourTexts[tourStep],
                            onReplay = { speakTourStep(tourStep) },
                            onNext = { goToTourStep(tourStep + 1) },
                            onClose = { goToTourStep(-1) },
                        )
                    }
                    NavigationBar(
                        containerColor = ShowhowColors.CardSurface,
                        tonalElevation = 0.dp,
                    ) {
                        MainTab.entries.forEachIndexed { idx, tab ->
                            val selected = idx == selectedTabIndex
                            NavigationBarItem(
                                selected = selected,
                                onClick = { selectedTabIndex = idx },
                                icon = {
                                    Text(
                                        text = tab.iconGlyph,
                                        fontSize = 20.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(tab.labelRes),
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = ShowhowColors.IndigoPrimary,
                                    selectedTextColor = ShowhowColors.IndigoPrimary,
                                    indicatorColor = ShowhowColors.IndigoSoft,
                                    unselectedIconColor = ShowhowColors.MutedSlate,
                                    unselectedTextColor = ShowhowColors.MutedSlate,
                                ),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                when (activeTab) {
                    MainTab.HOME -> HomeTab(
                        appName = appName,
                        bundledFlows = bundledFlows,
                        highlightedStep = tourStep,
                        onStartVoiceTour = { goToTourStep(0) },
                        onOpenActivity = { selectedTabIndex = MainTab.ACTIVITY.ordinal },
                    )
                    MainTab.ACTIVITY -> ActivityTab(
                        appName = appName,
                        highlighted = tourStep == 2,
                    )
                    MainTab.SETTINGS -> SettingsTab(
                        appName = appName,
                        highlighted = tourStep == 3,
                    )
                }
            }
        }
    }

    @Composable
    private fun VoiceTourBanner(
        stepIndex: Int,
        totalSteps: Int,
        text: String,
        onReplay: () -> Unit,
        onNext: () -> Unit,
        onClose: () -> Unit,
    ) {
        Surface(
            color = ShowhowColors.IndigoDark,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = ShowhowColors.TealBright,
                    ) {
                        Text(
                            text = stringResource(R.string.tour_badge, stepIndex + 1, totalSteps),
                            color = ShowhowColors.DeepSlate,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    TextButton(onClick = onClose) {
                        Text(stringResource(R.string.tour_skip), color = Color.White.copy(alpha = 0.85f))
                    }
                }
                Text(
                    text = text,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onReplay,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.tour_replay), color = Color.White)
                    }
                    Button(
                        onClick = onNext,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ShowhowColors.TealBright,
                            contentColor = ShowhowColors.DeepSlate,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(if (stepIndex + 1 < totalSteps) R.string.tour_next else R.string.tour_done),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun TopHeader(
        appName: String,
        isConnected: Boolean,
        onLanguageClick: () -> Unit,
    ) {
        Surface(
            color = ShowhowColors.CardSurface,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, ShowhowColors.CardBorder),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = appName,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = ShowhowColors.DeepSlate,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (isConnected) ShowhowColors.TealAccent else ShowhowColors.CoralError),
                        )
                        Text(
                            text = stringResource(if (isConnected) R.string.status_on else R.string.status_off),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isConnected) ShowhowColors.TealDark else ShowhowColors.CoralError,
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = ShowhowColors.IndigoSoft,
                    border = BorderStroke(1.dp, ShowhowColors.IndigoPrimary.copy(alpha = 0.25f)),
                    modifier = Modifier.clickable(onClick = onLanguageClick),
                ) {
                    Text(
                        text = "${Prefs.currentLang.nativeLabel} ▾",
                        color = ShowhowColors.IndigoDark,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }

    @Composable
    private fun HomeTab(
        appName: String,
        bundledFlows: List<Flow>,
        highlightedStep: Int,
        onStartVoiceTour: () -> Unit,
        onOpenActivity: () -> Unit,
    ) {
        val isConnected = ShowhowService.isConnected
        val recent = ActionLog.entries.firstOrNull()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Hero Companion Card
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = ShowhowColors.IndigoPrimary,
                border = if (highlightedStep == 0) BorderStroke(3.dp, ShowhowColors.TealBright) else null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(if (isConnected) R.string.home_ready_title else R.string.home_paused_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Text(
                        text = if (isConnected) {
                            stringResource(R.string.home_ready_body)
                        } else {
                            stringResource(R.string.home_paused_body, appName)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.9f),
                    )
                    Button(
                        onClick = {
                            if (isConnected) {
                                startActivity(Intent(this@MainActivity, ListenSheetActivity::class.java))
                            } else {
                                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ShowhowColors.TealBright,
                            contentColor = ShowhowColors.DeepSlate,
                        ),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp),
                    ) {
                        Text(
                            text = if (isConnected) {
                                stringResource(R.string.home_ask_now, appName)
                            } else {
                                stringResource(R.string.open_accessibility_settings)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    OutlinedButton(
                        onClick = onStartVoiceTour,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.home_voice_tour_btn, appName),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // Safe Payment Practice Card (Spec 07 proactive family/elder entry point)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = ShowhowColors.CardSurface,
                border = BorderStroke(1.5.dp, ShowhowColors.IndigoPrimary.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = ShowhowColors.AmberSoft,
                    ) {
                        Text(
                            text = stringResource(R.string.home_practice_badge),
                            color = ShowhowColors.AmberWarn,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.home_practice_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = ShowhowColors.DeepSlate,
                    )
                    Text(
                        text = stringResource(R.string.home_practice_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ShowhowColors.MutedSlate,
                    )
                    Button(
                        onClick = {
                            startActivity(
                                PracticePayActivity.intent(
                                    context = this@MainActivity,
                                    mode = PracticeOfferMode.LEARN,
                                ),
                            )
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ShowhowColors.IndigoPrimary,
                            contentColor = Color.White,
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.home_practice_btn),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            // Quick Offline Guides
            if (bundledFlows.isNotEmpty()) {
                SectionCard(
                    title = stringResource(R.string.home_offline_title),
                    subtitle = stringResource(R.string.home_offline_subtitle),
                    highlighted = highlightedStep == 1,
                ) {
                    bundledFlows.forEachIndexed { index, flow ->
                        if (index > 0) HorizontalDivider(color = ShowhowColors.CardBorder)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (ShowhowService.startFlow(flow)) {
                                        moveTaskToBack(true)
                                    }
                                }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = flow.title.textFor(Prefs.currentLang),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ShowhowColors.DeepSlate,
                                )
                                Text(
                                    text = stringResource(R.string.home_offline_meta, flow.steps.size),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ShowhowColors.MutedSlate,
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = ShowhowColors.TealSoft,
                            ) {
                                Text(
                                    text = stringResource(R.string.home_start_btn),
                                    color = ShowhowColors.TealDark,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Latest Activity Preview Card
            SectionCard(
                title = stringResource(R.string.home_last_task_title),
                trailingAction = if (ActionLog.entries.isNotEmpty()) {
                    {
                        TextButton(onClick = onOpenActivity) {
                            Text(
                                stringResource(R.string.home_see_all, ActionLog.entries.size),
                                color = ShowhowColors.IndigoPrimary,
                            )
                        }
                    }
                } else {
                    null
                },
            ) {
                if (recent == null) {
                    Text(
                        text = stringResource(R.string.home_no_tasks, appName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ShowhowColors.MutedSlate,
                    )
                } else {
                    ActionEntryCompactRow(entry = recent)
                }
            }

            // Read-Only Privacy Guarantee Card
            SectionCard(title = stringResource(R.string.home_privacy_title)) {
                Text(
                    text = stringResource(R.string.home_privacy_body, appName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = ShowhowColors.MutedSlate,
                )
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = { startActivity(Intent(this@MainActivity, SendsActivity::class.java)) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.what_sends_button, appName),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }

    @Composable
    private fun ActivityTab(appName: String, highlighted: Boolean) {
        val entries = ActionLog.entries
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.activity_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = ShowhowColors.DeepSlate,
                    )
                    Text(
                        text = stringResource(R.string.activity_subtitle, appName),
                        style = MaterialTheme.typography.bodySmall,
                        color = ShowhowColors.MutedSlate,
                    )
                }
                if (entries.isNotEmpty()) {
                    TextButton(onClick = { ActionLog.clear() }) {
                        Text(stringResource(R.string.activity_clear), color = ShowhowColors.CoralError)
                    }
                }
            }

            if (entries.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ShowhowColors.CardSurface,
                    border = BorderStroke(
                        width = if (highlighted) 3.dp else 1.dp,
                        color = if (highlighted) ShowhowColors.TealAccent else ShowhowColors.CardBorder,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("◷", fontSize = 32.sp, color = ShowhowColors.IndigoPrimary)
                        Text(
                            text = stringResource(R.string.activity_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = ShowhowColors.DeepSlate,
                        )
                        Text(
                            text = stringResource(R.string.activity_empty_body, appName),
                            style = MaterialTheme.typography.bodyMedium,
                            color = ShowhowColors.MutedSlate,
                        )
                    }
                }
            } else {
                entries.forEachIndexed { idx, entry ->
                    ActionEntryCard(entry = entry, highlighted = highlighted && idx == 0)
                }
            }

            OutlinedButton(
                onClick = { startActivity(Intent(this@MainActivity, SendsActivity::class.java)) },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.activity_inspect_btn,
                        stringResource(R.string.what_sends_button, appName),
                    ),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }

    @Composable
    private fun ActionEntryCompactRow(entry: ActionEntry) {
        val modeText = stringResource(
            if (entry.mode == ActionMode.OFFLINE_FLOW) R.string.mode_offline else R.string.mode_ai,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = ShowhowColors.DeepSlate,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        R.string.activity_steps_meta,
                        formatTime(entry.startedAtMs),
                        entry.stepHints.size,
                        modeText,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = ShowhowColors.MutedSlate,
                )
            }
            OutcomePill(entry.outcome)
        }
    }

    @Composable
    private fun ActionEntryCard(entry: ActionEntry, highlighted: Boolean = false) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = ShowhowColors.CardSurface,
            border = BorderStroke(
                width = if (highlighted) 3.dp else 1.dp,
                color = if (highlighted) ShowhowColors.TealAccent else ShowhowColors.CardBorder,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ActionEntryCompactRow(entry = entry)
                if (entry.stepHints.isNotEmpty()) {
                    HorizontalDivider(color = ShowhowColors.CardBorder)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        entry.stepHints.forEachIndexed { idx, hint ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    text = "${idx + 1}.",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = ShowhowColors.IndigoPrimary,
                                )
                                Text(
                                    text = hint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ShowhowColors.DeepSlate,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun OutcomePill(outcome: ActionOutcome) {
        val (bg, fg, labelRes) = when (outcome) {
            ActionOutcome.COMPLETED -> Triple(ShowhowColors.TealSoft, ShowhowColors.TealDark, R.string.outcome_completed)
            ActionOutcome.ACTIVE -> Triple(ShowhowColors.IndigoSoft, ShowhowColors.IndigoDark, R.string.outcome_active)
            ActionOutcome.BLOCKED -> Triple(ShowhowColors.CoralSoft, ShowhowColors.CoralError, R.string.outcome_blocked)
            ActionOutcome.ENDED_EARLY -> Triple(ShowhowColors.AmberSoft, ShowhowColors.AmberWarn, R.string.outcome_ended_early)
            ActionOutcome.STOPPED -> Triple(ShowhowColors.IvoryBg, ShowhowColors.MutedSlate, R.string.outcome_stopped)
        }
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = bg,
        ) {
            Text(
                text = stringResource(labelRes),
                color = fg,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }

    @Composable
    private fun SettingsTab(appName: String, highlighted: Boolean) {
        var showDebug by rememberSaveable { mutableStateOf(false) }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = ShowhowColors.DeepSlate,
            )

            // Voice & Language Card
            SectionCard(
                title = stringResource(R.string.settings_voice_section),
                highlighted = highlighted,
            ) {
                SettingToggleRow(
                    title = stringResource(R.string.main_speak_hints),
                    subtitle = stringResource(R.string.settings_speak_sub, Prefs.currentLang.nativeLabel),
                    checked = ShowhowService.speakHints,
                    onCheckedChange = { Prefs.setSpeakHints(this@MainActivity, it) },
                )
                HorizontalDivider(color = ShowhowColors.CardBorder)
                SettingToggleRow(
                    title = stringResource(R.string.main_live_call_mode),
                    subtitle = stringResource(R.string.settings_live_call_sub),
                    checked = ShowhowService.liveCallMode,
                    onCheckedChange = { Prefs.setLiveCallMode(this@MainActivity, it) },
                )
                HorizontalDivider(color = ShowhowColors.CardBorder)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { startActivity(SetupActivity.intent(this@MainActivity, SetupStep.LANGUAGE)) }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_lang_label),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = ShowhowColors.DeepSlate,
                        )
                        Text(
                            text = "${Prefs.currentLang.nativeLabel} (${Prefs.currentLang.englishName})",
                            style = MaterialTheme.typography.bodySmall,
                            color = ShowhowColors.MutedSlate,
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_change_btn),
                        color = ShowhowColors.IndigoPrimary,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (!ShowhowService.hindiTtsAvailable) {
                    Text(
                        text = stringResource(R.string.main_hindi_tts_missing),
                        style = MaterialTheme.typography.bodySmall,
                        color = ShowhowColors.CoralError,
                    )
                }
            }

            // Permissions & Transparency Card
            SectionCard(title = stringResource(R.string.settings_perm_section)) {
                OutlinedButton(
                    onClick = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.open_accessibility_settings), fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = { startActivity(Intent(this@MainActivity, SendsActivity::class.java)) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.what_sends_button, appName), fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = { startActivity(SetupActivity.intent(this@MainActivity, SetupStep.LANGUAGE)) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.main_setup_button), fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = stringResource(R.string.setup_both_toggles_note, appName),
                    style = MaterialTheme.typography.bodySmall,
                    color = ShowhowColors.MutedSlate,
                )
                Text(
                    text = stringResource(R.string.restricted_settings_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = ShowhowColors.MutedSlate,
                )
            }

            // Collapsible Developer Tools (Debug builds only)
            if (BuildConfig.DEBUG) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ShowhowColors.CardSurface,
                    border = BorderStroke(1.dp, ShowhowColors.CardBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showDebug = !showDebug },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.debug_section),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = ShowhowColors.DeepSlate,
                            )
                            Text(
                                text = if (showDebug) "Hide ▴" else "Expand ▾",
                                color = ShowhowColors.IndigoPrimary,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (showDebug) {
                            HorizontalDivider(color = ShowhowColors.CardBorder)
                            DebugSection()
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SectionCard(
        title: String,
        subtitle: String? = null,
        highlighted: Boolean = false,
        trailingAction: (@Composable () -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = ShowhowColors.CardSurface,
            border = BorderStroke(
                width = if (highlighted) 3.dp else 1.dp,
                color = if (highlighted) ShowhowColors.TealAccent else ShowhowColors.CardBorder,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = ShowhowColors.DeepSlate,
                        )
                        if (subtitle != null) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = ShowhowColors.MutedSlate,
                            )
                        }
                    }
                    trailingAction?.invoke()
                }
                content()
            }
        }
    }

    @Composable
    private fun SettingToggleRow(
        title: String,
        subtitle: String,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = ShowhowColors.DeepSlate,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = ShowhowColors.MutedSlate,
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = ShowhowColors.TealAccent,
                ),
            )
        }
    }

    @Composable
    private fun DebugSection() {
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

    private fun formatTime(atMs: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(atMs))
}
