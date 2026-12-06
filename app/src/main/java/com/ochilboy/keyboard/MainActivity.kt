package com.ochilboy.keyboard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ochilboy.keyboard.ai.AiClient
import com.ochilboy.keyboard.data.KeyboardSettings
import com.ochilboy.keyboard.data.LanguagePackManager
import com.ochilboy.keyboard.data.SettingsStore
import com.ochilboy.keyboard.model.*
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = SettingsStore(this)
        val packManager = LanguagePackManager(this)
        setContent {
            MaterialTheme {
                SettingsApp(store, packManager)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsApp(store: SettingsStore, packManager: LanguagePackManager) {
    val context = LocalContext.current
    val settings by store.settingsFlow.collectAsState(initial = KeyboardSettings())
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Asosiy", "Qo‘shimcha", "Sun'iy intellekt")

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Oçilboy Keyboard ÖĞŞÇ (v1.1.0)") })
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = { context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
                ) { Text("1. Yoqish") }

                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                        imm.showInputMethodPicker()
                    }
                ) { Text("2. Tanlash") }

                OutlinedButton(
                    onClick = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                ) { Text("🎙") }
            }

            TabRow(selectedTabIndex = selectedTab) {
                tabs.forEachIndexed { i, title ->
                    Tab(selected = selectedTab == i, onClick = { selectedTab = i }, text = { Text(title) })
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (selectedTab) {
                    0 -> MainSettingsTab(settings, store, packManager)
                    1 -> ExtraSettingsTab(settings, store)
                    2 -> AiSettingsTab(settings, store)
                }
            }
        }
    }
}

@Composable
private fun MainSettingsTab(
    settings: KeyboardSettings,
    store: SettingsStore,
    packManager: LanguagePackManager
) {
    val scope = rememberCoroutineScope()
    var downloadable by remember { mutableStateOf(packManager.builtInCatalog) }
    var downloadStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        downloadable = packManager.fetchCatalog()
    }

    Text("Foydalanish tili (Ilova interfeysi)", style = MaterialTheme.typography.titleMedium)
    UiLanguage.entries.forEach { lang ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = settings.uiLanguage == lang,
                onClick = { scope.launch { store.setUiLanguage(lang) } }
            )
            Text(lang.displayName)
        }
    }

    HorizontalDivider()
    Text("O‘zbek yozuv turlari (Standart)", style = MaterialTheme.typography.titleMedium)
    listOf(ScriptMode.UZ_NEW, ScriptMode.UZ_OLD, ScriptMode.UZ_CYR, ScriptMode.UZ_AUTO).forEach { mode ->
        val checked = mode.id in settings.enabledScripts
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(mode.fullName)
            Switch(
                checked = checked,
                onCheckedChange = { isOn ->
                    val next = settings.enabledScripts.toMutableSet()
                    if (isOn) next.add(mode.id) else if (next.size > 1) next.remove(mode.id)
                    scope.launch { store.setEnabledScripts(next) }
                }
            )
        }
    }

    HorizontalDivider()
    Text("Boshqa tillar (Internetdan yuklash)", style = MaterialTheme.typography.titleMedium)
    downloadStatus?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    downloadable.forEach { pack ->
        val isDownloaded = remember(downloadStatus) { packManager.isPackDownloaded(pack.code) }
        val isEnabled = pack.code in settings.enabledScripts
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(pack.name)
                Text("${pack.sizeKb} KB", style = MaterialTheme.typography.bodySmall)
            }
            if (isDownloaded) {
                Switch(
                    checked = isEnabled,
                    onCheckedChange = { isOn ->
                        val next = settings.enabledScripts.toMutableSet()
                        if (isOn) next.add(pack.code) else next.remove(pack.code)
                        scope.launch { store.setEnabledScripts(next) }
                    }
                )
            } else {
                Button(onClick = {
                    downloadStatus = "${pack.name} yuklanmoqda..."
                    scope.launch {
                        packManager.downloadPack(pack)
                            .onSuccess {
                                val next = settings.enabledScripts + pack.code
                                store.setEnabledScripts(next)
                                downloadStatus = "${pack.name} yuklandi va yoqildi!"
                            }
                            .onFailure {
                                downloadStatus = "Yuklash xatosi: ${it.localizedMessage}"
                            }
                    }
                }) { Text("Yuklash") }
            }
        }
    }

    HorizontalDivider()
    Text("Standart tarjima tili: ${settings.targetTranslateLang}", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("English", "Русский", "Türkçe", "O‘zbek").forEach { lang ->
            FilterChip(
                selected = settings.targetTranslateLang == lang,
                onClick = { scope.launch { store.setTranslateLang(lang) } },
                label = { Text(lang) }
            )
        }
    }
}

@Composable
private fun ExtraSettingsTab(settings: KeyboardSettings, store: SettingsStore) {
    val scope = rememberCoroutineScope()

    Text("Klaviatura ovozlari", style = MaterialTheme.typography.titleMedium)
    SoundPreset.entries.forEach { preset ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = settings.soundPreset == preset,
                onClick = { scope.launch { store.setSoundPreset(preset) } }
            )
            Text(preset.label)
        }
    }

    Text("Ovoz balandligi: ${(settings.soundVolume * 100).toInt()}%")
    Slider(
        value = settings.soundVolume,
        onValueChange = { v -> scope.launch { store.setSoundVolume(v) } }
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Tebranish (Haptic)")
        Switch(checked = settings.hapticEnabled, onCheckedChange = { scope.launch { store.setHaptic(it) } })
    }

    HorizontalDivider()
    Text("Shrift o‘lchami: ${settings.fontSizeSp.toInt()} sp", style = MaterialTheme.typography.titleMedium)
    Slider(
        value = settings.fontSizeSp,
        valueRange = 12f..28f,
        onValueChange = { v -> scope.launch { store.setFontSize(v) } }
    )

    Text("Tugma balandligi: ${settings.keyHeightDp.toInt()} dp")
    Slider(
        value = settings.keyHeightDp,
        valueRange = 36f..60f,
        onValueChange = { v -> scope.launch { store.setKeyHeight(v) } }
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Raqamlar qatorini (1–0) ko‘rsatish")
        Switch(checked = settings.showNumberRow, onCheckedChange = { scope.launch { store.setShowNumbers(it) } })
    }

    HorizontalDivider()
    Text("Mavzu va kontrast", style = MaterialTheme.typography.titleMedium)
    ThemeMode.entries.forEach { mode ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = settings.themeMode == mode,
                onClick = { scope.launch { store.setThemeMode(mode) } }
            )
            Text(mode.label)
        }
    }

    HorizontalDivider()
    Text("Ovozli kiritish dvigateli", style = MaterialTheme.typography.titleMedium)
    VoiceEngineMode.entries.forEach { mode ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = settings.voiceEngineMode == mode,
                onClick = { scope.launch { store.setVoiceEngine(mode) } }
            )
            Text(mode.label)
        }
    }
}

@Composable
private fun AiSettingsTab(settings: KeyboardSettings, store: SettingsStore) {
    val scope = rememberCoroutineScope()
    val aiClient = remember { AiClient() }

    var geminiKey by remember { mutableStateOf(store.getApiKey(AiProvider.GEMINI)) }
    var openaiKey by remember { mutableStateOf(store.getApiKey(AiProvider.OPENAI)) }
    var testResult by remember { mutableStateOf<String?>(null) }

    Text("Ustuvor AI provayder", style = MaterialTheme.typography.titleMedium)
    AiProvider.entries.forEach { provider ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(
                selected = settings.preferredAi == provider,
                onClick = { scope.launch { store.setPreferredAi(provider) } }
            )
            Text(provider.label)
        }
    }

    HorizontalDivider()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Gemini faol", style = MaterialTheme.typography.titleSmall)
        Switch(checked = settings.geminiEnabled, onCheckedChange = { scope.launch { store.setGeminiEnabled(it) } })
    }
    OutlinedTextField(
        value = geminiKey,
        onValueChange = { geminiKey = it },
        label = { Text("Gemini API kaliti") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            store.saveApiKey(AiProvider.GEMINI, geminiKey)
            testResult = "Gemini kaliti shifrlab saqlandi"
        }) { Text("Saqlash") }
        OutlinedButton(onClick = {
            testResult = "Tekshirilmoqda..."
            scope.launch {
                aiClient.testApiKey(AiProvider.GEMINI, geminiKey)
                    .onSuccess { testResult = "Gemini: $it" }
                    .onFailure { testResult = "Gemini xato: ${it.localizedMessage}" }
            }
        }) { Text("Kalitni tekshirish") }
    }

    HorizontalDivider()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("OpenAI faol", style = MaterialTheme.typography.titleSmall)
        Switch(checked = settings.openaiEnabled, onCheckedChange = { scope.launch { store.setOpenAiEnabled(it) } })
    }
    OutlinedTextField(
        value = openaiKey,
        onValueChange = { openaiKey = it },
        label = { Text("OpenAI API kaliti") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            store.saveApiKey(AiProvider.OPENAI, openaiKey)
            testResult = "OpenAI kaliti shifrlab saqlandi"
        }) { Text("Saqlash") }
        OutlinedButton(onClick = {
            testResult = "Tekshirilmoqda..."
            scope.launch {
                aiClient.testApiKey(AiProvider.OPENAI, openaiKey)
                    .onSuccess { testResult = "OpenAI: $it" }
                    .onFailure { testResult = "OpenAI xato: ${it.localizedMessage}" }
            }
        }) { Text("Kalitni tekshirish") }
    }

    testResult?.let {
        Text(it, color = MaterialTheme.colorScheme.primary)
    }
}
