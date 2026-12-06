package com.ochilboy.keyboard.ime

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.net.Uri
import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.*
import androidx.compose.ui.platform.AbstractComposeView
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.ochilboy.keyboard.MainActivity
import com.ochilboy.keyboard.ai.AiClient
import com.ochilboy.keyboard.audio.SoundEngine
import com.ochilboy.keyboard.audio.VoiceInputManager
import com.ochilboy.keyboard.data.KeyboardSettings
import com.ochilboy.keyboard.data.SettingsStore
import com.ochilboy.keyboard.model.AiProvider
import com.ochilboy.keyboard.model.ClipboardItem
import com.ochilboy.keyboard.model.ScriptMode
import com.ochilboy.keyboard.model.VoiceEngineMode
import com.ochilboy.keyboard.ui.KeyboardScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class OchilboyImeService : InputMethodService(),
    LifecycleOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var settingsStore: SettingsStore
    private lateinit var soundEngine: SoundEngine
    private lateinit var voiceManager: VoiceInputManager
    private lateinit var clipImagesDir: File
    private val aiClient = AiClient()

    private var isNumericField by mutableStateOf(false)
    private var isPasswordField by mutableStateOf(false)
    private var clipboardHistory = mutableStateListOf<ClipboardItem>()
    private var lastUndoSnapshot by mutableStateOf<String?>(null)
    private var statusMessage by mutableStateOf<String?>(null)
    private var isRecordingVoice by mutableStateOf(false)
    private var voiceTranslateMode by mutableStateOf(false)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        settingsStore = SettingsStore(this)
        soundEngine = SoundEngine(this)
        voiceManager = VoiceInputManager(this)
        clipImagesDir = File(filesDir, "clipboard_images").apply { mkdirs() }

        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.addPrimaryClipChangedListener { capturePrimaryClip(cm) }
        capturePrimaryClip(cm)
    }

    private fun capturePrimaryClip(cm: ClipboardManager) {
        val clip = cm.primaryClip ?: return
        if (clip.itemCount == 0) return
        val item = clip.getItemAt(0)
        val mime = clip.description?.getMimeType(0) ?: "text/plain"

        if (item.uri != null && mime.startsWith("image/")) {
            saveClipboardImage(item.uri, mime)
            return
        }

        val text = item.text?.toString()
        if (!text.isNullOrBlank() && clipboardHistory.none { it.imagePath == null && it.text == text }) {
            addClipboardItem(ClipboardItem(id = System.currentTimeMillis(), text = text))
        }
    }

    private fun saveClipboardImage(uri: Uri, mimeType: String) {
        try {
            val ext = if (mimeType.contains("png")) "png" else "jpg"
            val id = System.currentTimeMillis()
            val outFile = File(clipImagesDir, "clip_$id.$ext")
            contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return
            if (outFile.length() > 0) {
                addClipboardItem(
                    ClipboardItem(
                        id = id,
                        text = "Skrinshot / Rasm",
                        imagePath = outFile.absolutePath,
                        mimeType = mimeType
                    )
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun addClipboardItem(item: ClipboardItem) {
        clipboardHistory.add(0, item)
        if (clipboardHistory.size > 25) {
            val lastUnpinned = clipboardHistory.indexOfLast { !it.pinned }
            if (lastUnpinned >= 0) {
                val removed = clipboardHistory.removeAt(lastUnpinned)
                removed.imagePath?.let { File(it).delete() }
            }
        }
    }

    private fun commitClipboardImage(item: ClipboardItem) {
        val path = item.imagePath ?: return
        val file = File(path)
        if (!file.exists()) {
            statusMessage = "Rasm fayli topilmadi"
            return
        }
        val ic = currentInputConnection ?: return
        val editorInfo = currentInputEditorInfo ?: return
        val mimeTypes = EditorInfoCompat.getContentMimeTypes(editorInfo)
        val supportsImage = mimeTypes.any { ClipDescription.compareMimeTypes(it, item.mimeType) || it == "image/*" }
        if (!supportsImage) {
            statusMessage = "Bu maydon rasm/skrinshot qabul qilmaydi"
            return
        }

        try {
            val contentUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val contentInfo = InputContentInfoCompat(
                contentUri,
                ClipDescription("Ochilboy Clipboard Image", arrayOf(item.mimeType)),
                null
            )
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION
            } else 0
            InputConnectionCompat.commitContent(ic, editorInfo, contentInfo, flags, null)
            statusMessage = null
        } catch (e: Exception) {
            statusMessage = "Rasmni qo‘yib bo‘lmadi"
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val inputType = info?.inputType ?: 0
        val klass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION

        isNumericField = klass == InputType.TYPE_CLASS_NUMBER || klass == InputType.TYPE_CLASS_PHONE
        isPasswordField = klass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            ) || (klass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        statusMessage = null
    }

    override fun onCreateInputView(): View {
        val composeView = object : AbstractComposeView(this) {
            @Composable
            override fun Content() {
                val settings by settingsStore.settingsFlow.collectAsState(initial = KeyboardSettings())

                KeyboardScreen(
                    settings = settings,
                    isNumericField = isNumericField,
                    isPasswordField = isPasswordField,
                    clipboardItems = clipboardHistory,
                    undoAvailable = lastUndoSnapshot != null,
                    statusMessage = statusMessage,
                    isRecordingVoice = isRecordingVoice,
                    onKeyCommit = { text ->
                        soundEngine.playKeyFeedback(settings.soundPreset, settings.soundVolume, settings.hapticEnabled)
                        val ic = currentInputConnection ?: return@KeyboardScreen
                        if (!isNumericField && settings.currentScript == ScriptMode.UZ_AUTO) {
                            Transliterator.commitWithAutoConvert(ic, text)
                        } else {
                            ic.commitText(text, 1)
                        }
                    },
                    onBackspace = {
                        soundEngine.playKeyFeedback(settings.soundPreset, settings.soundVolume, settings.hapticEnabled)
                        currentInputConnection?.deleteSurroundingText(1, 0)
                    },
                    onEnter = {
                        soundEngine.playKeyFeedback(settings.soundPreset, settings.soundVolume, settings.hapticEnabled)
                        currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                        currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                    },
                    onCycleScript = {
                        val enabled = ScriptMode.entries.filter { it.id in settings.enabledScripts }
                        if (enabled.isNotEmpty()) {
                            val idx = enabled.indexOf(settings.currentScript)
                            val next = enabled[(idx + 1) % enabled.size]
                            scope.launch { settingsStore.setCurrentScript(next) }
                        }
                    },
                    onCycleTone = {
                        val tones = com.ochilboy.keyboard.model.TextTone.entries
                        val next = tones[(tones.indexOf(settings.textTone) + 1) % tones.size]
                        scope.launch { settingsStore.setTextTone(next) }
                    },
                    onAiTranslate = {
                        runAiOnCurrentText(settings) { provider, key, text ->
                            aiClient.translateText(provider, key, text, settings.targetTranslateLang)
                        }
                    },
                    onAiToneFix = {
                        runAiOnCurrentText(settings) { provider, key, text ->
                            aiClient.applyToneAndFix(provider, key, text, settings.textTone)
                        }
                    },
                    onUndoAi = {
                        val prev = lastUndoSnapshot ?: return@KeyboardScreen
                        replaceAllInputText(prev)
                        lastUndoSnapshot = null
                        statusMessage = "Asl matn qaytarildi"
                    },
                    onToggleVoice = { withTranslate ->
                        handleVoiceToggle(settings, withTranslate)
                    },
                    onPasteImage = { item -> commitClipboardImage(item) },
                    onTogglePinClipboard = { id ->
                        val idx = clipboardHistory.indexOfFirst { it.id == id }
                        if (idx >= 0) {
                            clipboardHistory[idx] = clipboardHistory[idx].copy(pinned = !clipboardHistory[idx].pinned)
                        }
                    },
                    onDeleteClipboard = { id ->
                        val idx = clipboardHistory.indexOfFirst { it.id == id }
                        if (idx >= 0) {
                            clipboardHistory[idx].imagePath?.let { File(it).delete() }
                            clipboardHistory.removeAt(idx)
                        }
                    },
                    onGetCurrentWordPrefix = {
                        val before = currentInputConnection?.getTextBeforeCursor(24, 0)?.toString() ?: ""
                        before.takeLastWhile { !it.isWhitespace() }
                    },
                    onReplaceCurrentWord = { word ->
                        val ic = currentInputConnection ?: return@KeyboardScreen
                        val before = ic.getTextBeforeCursor(24, 0)?.toString() ?: ""
                        val prefix = before.takeLastWhile { !it.isWhitespace() }
                        if (prefix.isNotEmpty()) ic.deleteSurroundingText(prefix.length, 0)
                        ic.commitText("$word ", 1)
                    },
                    onOpenSettings = {
                        val intent = Intent(this@OchilboyImeService, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(intent)
                    }
                )
            }
        }

        composeView.setViewTreeLifecycleOwner(this)
        composeView.setViewTreeSavedStateRegistryOwner(this)
        window?.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }
        return composeView
    }

    private fun resolveActiveAi(settings: KeyboardSettings): Pair<AiProvider, String>? {
        val prefKey = settingsStore.getApiKey(settings.preferredAi)
        val prefEnabled = if (settings.preferredAi == AiProvider.GEMINI) settings.geminiEnabled else settings.openaiEnabled
        if (prefEnabled && prefKey.isNotBlank()) return settings.preferredAi to prefKey

        val alt = if (settings.preferredAi == AiProvider.GEMINI) AiProvider.OPENAI else AiProvider.GEMINI
        val altKey = settingsStore.getApiKey(alt)
        val altEnabled = if (alt == AiProvider.GEMINI) settings.geminiEnabled else settings.openaiEnabled
        if (altEnabled && altKey.isNotBlank()) return alt to altKey
        return null
    }

    private fun runAiOnCurrentText(
        settings: KeyboardSettings,
        action: suspend (AiProvider, String, String) -> Result<String>
    ) {
        if (isPasswordField || isNumericField) return
        val ai = resolveActiveAi(settings)
        if (ai == null) {
            statusMessage = "AI kaliti kiritilmagan (Sozlamalar -> Sun'iy intellekt)"
            return
        }
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1500, 0)?.toString() ?: ""
        val after = ic.getTextAfterCursor(500, 0)?.toString() ?: ""
        val full = before + after
        if (full.isBlank()) {
            statusMessage = "Avval matn kiriting"
            return
        }
        lastUndoSnapshot = full
        statusMessage = "AI ishlamoqda..."
        scope.launch {
            val res = action(ai.first, ai.second, full)
            res.onSuccess { updated ->
                replaceAllInputText(updated)
                statusMessage = "Tayyor (Bekor qilish uchun ↺)"
            }.onFailure { err ->
                statusMessage = "Xato: ${err.localizedMessage ?: "ulanib bo'lmadi"}"
            }
        }
    }

    private fun replaceAllInputText(newText: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(2000, 0)?.length ?: 0
        val after = ic.getTextAfterCursor(2000, 0)?.length ?: 0
        ic.deleteSurroundingText(before, after)
        ic.commitText(newText, 1)
    }

    private fun handleVoiceToggle(settings: KeyboardSettings, withTranslate: Boolean) {
        if (isRecordingVoice) {
            isRecordingVoice = false
            val ai = resolveActiveAi(settings)
            if (settings.voiceEngineMode != VoiceEngineMode.SYSTEM && ai != null) {
                val file = voiceManager.stopAiAudioRecording()
                if (file == null) {
                    statusMessage = "Audio yozilmadi"
                    return
                }
                statusMessage = if (voiceTranslateMode) "AI tarjima qilmoqda..." else "AI matnga aylantirmoqda..."
                scope.launch {
                    val target = if (voiceTranslateMode) settings.targetTranslateLang else null
                    aiClient.transcribeAudio(ai.first, ai.second, file, target)
                        .onSuccess { txt ->
                            currentInputConnection?.commitText("$txt ", 1)
                            statusMessage = null
                        }
                        .onFailure {
                            statusMessage = "AI ovoz xatosi: ${it.localizedMessage}"
                        }
                }
            } else {
                voiceManager.stopSystemSpeechRecognizer()
                statusMessage = null
            }
            return
        }

        voiceTranslateMode = withTranslate
        val ai = resolveActiveAi(settings)
        if (settings.voiceEngineMode != VoiceEngineMode.SYSTEM && ai != null) {
            voiceManager.startAiAudioRecording()
                .onSuccess {
                    isRecordingVoice = true
                    statusMessage = if (withTranslate) "Gapiring (Tarjima: ${settings.targetTranslateLang})..." else "Gapiring (AI)..."
                }
                .onFailure { statusMessage = it.localizedMessage }
        } else {
            isRecordingVoice = true
            statusMessage = "Gapiring (Tizim ovozi)..."
            voiceManager.startSystemSpeechRecognizer(
                onResult = { txt ->
                    isRecordingVoice = false
                    statusMessage = null
                    currentInputConnection?.commitText("$txt ", 1)
                },
                onError = { err ->
                    isRecordingVoice = false
                    statusMessage = err
                }
            )
        }
    }

    override fun onWindowShown() {
        super.onWindowShown()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
    }

    override fun onDestroy() {
        super.onDestroy()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
}
