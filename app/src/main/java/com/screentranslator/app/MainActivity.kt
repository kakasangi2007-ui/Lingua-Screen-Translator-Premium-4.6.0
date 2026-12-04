package com.screentranslator.app

import android.app.Activity
import android.app.AppOpsManager
import android.content.*
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech
import java.util.Locale
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("screen_translator", Context.MODE_PRIVATE) }
    private val linguaViewModel: LinguaViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ScreenTranslatorApp() }
    }

    @Composable
    private fun ScreenTranslatorApp() {
        val context = LocalContext.current
        var ttsReady by remember { mutableStateOf(false) }
        val textToSpeech = remember(context) {
            TextToSpeech(context) { result -> ttsReady = result == TextToSpeech.SUCCESS }
        }
        DisposableEffect(textToSpeech) {
            onDispose { textToSpeech.stop(); textToSpeech.shutdown() }
        }
        var isRunning by remember { mutableStateOf(ScreenTranslationService.running) }
        val settingsRepository = remember(context) { SettingsRepository(context) }
        val database = linguaViewModel.database
        val historyRepository = linguaViewModel.historyRepository
        val glossaryRepository = linguaViewModel.glossaryRepository
        var settingsLoaded by remember { mutableStateOf(false) }
        var autoAppProfilesEnabled by remember { mutableStateOf(prefs.getBoolean("auto_app_profiles", false)) }
        var profilePackage by remember { mutableStateOf("") }
        var appProfiles by remember { mutableStateOf(emptyList<AppProfileEntity>()) }
        var sourceLanguage by remember { mutableStateOf(LanguageCatalog.all.firstOrNull { it.code == prefs.getString("source_language", LanguageCatalog.defaultSource.code) } ?: LanguageCatalog.defaultSource) }
        var targetLanguage by remember { mutableStateOf(LanguageCatalog.all.firstOrNull { it.code == prefs.getString("target_language", LanguageCatalog.defaultTarget.code) } ?: LanguageCatalog.defaultTarget) }
        var recognizedText by remember { mutableStateOf(context.getString(R.string.status_ready)) }
        var translatedText by remember { mutableStateOf(context.getString(R.string.status_start_capture)) }
        var detectedSourceLanguageCode by remember { mutableStateOf<String?>(null) }
        var statusText by remember { mutableStateOf("") }
        var manualTranslating by remember { mutableStateOf(false) }
        var sourceExpanded by remember { mutableStateOf(false) }
        var targetExpanded by remember { mutableStateOf(false) }
        var saveHistory by remember { mutableStateOf(prefs.getBoolean("save_history", true)) }
        var overlayEnabled by remember { mutableStateOf(prefs.getBoolean("overlay", false)) }
        var themeMode by remember {
            mutableStateOf(
                prefs.getString(
                    "theme_mode",
                    if (prefs.contains("dark_theme")) {
                        if (prefs.getBoolean("dark_theme", false)) "dark" else "light"
                    } else "system"
                ) ?: "system"
            )
        }
        val darkTheme = when (themeMode) {
            "dark" -> true
            "light" -> false
            else -> isSystemInDarkTheme()
        }
        var historyQuery by remember { mutableStateOf("") }
        var languageQuery by remember { mutableStateOf("") }
        var favoritesOnly by remember { mutableStateOf(false) }
        var historyCurrentPairOnly by remember { mutableStateOf(false) }
        val favorites = remember { mutableStateListOf<String>().apply { addAll(prefs.getStringSet("favorites", emptySet()) ?: emptySet()) } }
        var selectedMode by remember { mutableStateOf(prefs.getString("translation_mode", "smart") ?: "smart") }
        var intervalMs by remember { mutableLongStateOf(prefs.getLong("interval_ms", 1500L)) }
        var engineMode by remember { mutableStateOf(prefs.getString("engine_mode", "auto") ?: "auto") }
        var onlineEndpoint by remember { mutableStateOf(prefs.getString("online_endpoint", "") ?: "") }
        var allowOnlineTranslation by remember { mutableStateOf(prefs.getBoolean("allow_online_translation", false)) }
        var autoDetectSource by remember { mutableStateOf(prefs.getBoolean("auto_detect_source", false)) }
        var onlineProviderId by remember { mutableStateOf(prefs.getString("online_provider", "libretranslate") ?: "libretranslate") }
        // API keys are deliberately session-only and are never written to SharedPreferences.
        var onlineApiKey by remember { mutableStateOf("") }
        var overlayTextScale by remember { mutableFloatStateOf(prefs.getFloat("overlay_text_scale", 1f)) }
        var overlayOpacity by remember { mutableFloatStateOf(prefs.getFloat("overlay_opacity", 0.92f)) }
        var bubbleSizeDp by remember { mutableFloatStateOf(prefs.getFloat("bubble_size_dp", 58f)) }
        var glossarySource by remember { mutableStateOf("") }
        var glossaryTarget by remember { mutableStateOf("") }
        var glossaryEntries by remember { mutableStateOf(GlossaryStore.all(context)) }
        var installedOcrModels by remember { mutableStateOf(TesseractOcrEngine.installedModelLanguages(context)) }
        var ocrDownloadProgress by remember { mutableIntStateOf(-1) }

        val history = remember { mutableStateListOf<String>().apply { addAll(readHistory().take(500)) } }
        val currentSaveHistory by rememberUpdatedState(saveHistory)

        LaunchedEffect(sourceLanguage.code) { detectedSourceLanguageCode = null }

        LaunchedEffect(settingsRepository) {
            settingsRepository.migrateLegacy(prefs)
            settingsRepository.settings.collect { config ->
                sourceLanguage = LanguageCatalog.all.firstOrNull { it.code == config.sourceLanguage } ?: LanguageCatalog.defaultSource
                targetLanguage = LanguageCatalog.all.firstOrNull { it.code == config.targetLanguage } ?: LanguageCatalog.defaultTarget
                themeMode = config.themeMode
                saveHistory = config.saveHistory
                overlayEnabled = config.overlayEnabled
                selectedMode = config.translationMode
                intervalMs = config.intervalMs
                engineMode = config.engineMode
                onlineEndpoint = config.onlineEndpoint
                allowOnlineTranslation = config.allowOnline
                autoDetectSource = config.autoDetectSource
                onlineProviderId = config.onlineProvider
                overlayTextScale = config.overlayTextScale
                overlayOpacity = config.overlayOpacity
                bubbleSizeDp = config.bubbleSizeDp
                autoAppProfilesEnabled = config.autoAppProfiles
                settingsLoaded = true
            }
        }

        LaunchedEffect(settingsLoaded, sourceLanguage.code, targetLanguage.code, themeMode, saveHistory,
            overlayEnabled, selectedMode, intervalMs, engineMode, onlineEndpoint, allowOnlineTranslation,
            autoDetectSource, onlineProviderId, overlayTextScale, overlayOpacity, bubbleSizeDp, autoAppProfilesEnabled) {
            if (settingsLoaded) {
                settingsRepository.save(
                    SettingsSnapshot(sourceLanguage.code, targetLanguage.code, themeMode, saveHistory,
                        overlayEnabled, selectedMode, intervalMs, engineMode, onlineEndpoint,
                        allowOnlineTranslation, autoDetectSource, onlineProviderId, overlayTextScale,
                        overlayOpacity, bubbleSizeDp, autoAppProfilesEnabled)
                )
                if (ScreenTranslationService.running) {
                    val update = Intent(context, ScreenTranslationService::class.java).apply {
                        action = ScreenTranslationService.ACTION_UPDATE_SETTINGS
                        putExtra(ScreenTranslationService.EXTRA_SOURCE, sourceLanguage.code)
                        putExtra(ScreenTranslationService.EXTRA_TARGET, targetLanguage.code)
                        putExtra(ScreenTranslationService.EXTRA_ENGINE_MODE, engineMode)
                        putExtra(ScreenTranslationService.EXTRA_ONLINE_ENDPOINT, if (allowOnlineTranslation) onlineEndpoint else "")
                        putExtra(ScreenTranslationService.EXTRA_ONLINE_API_KEY, onlineApiKey)
                        putExtra(ScreenTranslationService.EXTRA_PROVIDER_ID, onlineProviderId)
                        putExtra(ScreenTranslationService.EXTRA_ALLOW_ONLINE, allowOnlineTranslation)
                        putExtra(ScreenTranslationService.EXTRA_AUTO_DETECT, autoDetectSource)
                        putExtra(ScreenTranslationService.EXTRA_OVERLAY_TEXT_SCALE, overlayTextScale)
                        putExtra(ScreenTranslationService.EXTRA_OVERLAY_OPACITY, overlayOpacity)
                        putExtra(ScreenTranslationService.EXTRA_BUBBLE_SIZE_DP, bubbleSizeDp)
                        putExtra(ScreenTranslationService.EXTRA_TRANSLATION_MODE, selectedMode)
                        putExtra(ScreenTranslationService.EXTRA_INTERVAL_MS, intervalMs)
                        putExtra(ScreenTranslationService.EXTRA_OVERLAY, overlayEnabled)
                        putExtra(ScreenTranslationService.EXTRA_AUTO_APP_PROFILES, autoAppProfilesEnabled)
                    }
                    runCatching { context.startService(update) }
                }
            }
        }

        LaunchedEffect(historyRepository) {
            historyRepository.migrateLegacy(readHistory(), prefs.getStringSet("favorites", emptySet()) ?: emptySet())
            historyRepository.observe().collect { rows ->
                history.clear()
                val mappedRows = rows.map { row ->
                    listOf(row.sourceText, row.translatedText, row.createdAt.toString(), row.sourceLanguage, row.targetLanguage).joinToString("\u001f")
                }
                history.addAll(mappedRows)
                favorites.clear()
                favorites.addAll(rows.filter { it.isFavorite }.map { row ->
                    listOf(row.sourceText, row.translatedText, row.createdAt.toString(), row.sourceLanguage, row.targetLanguage).joinToString("\u001f")
                })
            }
        }
        LaunchedEffect(database) {
            database.appProfileDao().observeAll().collect { appProfiles = it }
        }
        LaunchedEffect(glossaryRepository) {
            GlossaryStore.migrateLegacy(context)
            glossaryRepository.migrateLegacy(GlossaryStore.all(context))
            glossaryRepository.observe().collect { entries ->
                glossaryEntries = entries.map { GlossaryStore.Entry(it.sourceText, it.targetText, it.sourceLanguage, it.targetLanguage, it.appPackage) }
            }
        }

        val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) lifecycleScope.launch {
                statusText = "Preparing image for OCR…"
                val bitmap = withContext(Dispatchers.IO) {
                    runCatching { ImageDecodeUtils.decodeForOcr(context, uri) }.getOrNull()
                }
                if (bitmap == null) {
                    statusText = "Could not decode image. Try a smaller or different image."
                } else if (autoDetectSource) {
                    statusText = "Detecting OCR script and language locally…"
                    AutomaticOcrEngine.recognize(context, bitmap) { result, error ->
                        bitmap.recycle()
                        if (result == null) statusText = "Automatic image OCR failed: ${error ?: "no text recognized"}"
                        else {
                            recognizedText = result.text
                            statusText = "Image OCR completed • script score ${"%.2f".format(result.scriptScore)}"
                            LanguageIdentification.getClient().identifyLanguage(result.text)
                                .addOnSuccessListener { detected ->
                                    val normalized = detected.substringBefore('-').lowercase()
                                    detectedSourceLanguageCode = normalized.takeIf { code -> code != "und" && code != targetLanguage.code && LanguageCatalog.all.any { it.code == code } }
                                    if (detectedSourceLanguageCode != null) statusText = "Detected source language: $detectedSourceLanguageCode"
                                }
                        }
                    }
                } else if (OcrLanguageSupport.requiresDownloadableModel(sourceLanguage.code)) {
                    statusText = "Preparing local OCR model…"
                    TesseractOcrEngine.ensureModel(context, sourceLanguage.code) { ready, modelError ->
                        if (!ready) {
                            bitmap.recycle()
                            statusText = "OCR model unavailable: ${modelError ?: "download failed"}"
                        } else TesseractOcrEngine.recognize(context, bitmap, sourceLanguage.code) { text, error ->
                            bitmap.recycle()
                            if (text != null) { recognizedText = text; detectedSourceLanguageCode = null; statusText = "Image OCR completed locally" }
                            else statusText = "Image OCR failed: ${error ?: "unknown error"}"
                        }
                    }
                } else if (!OcrLanguageSupport.isSupported(sourceLanguage.code)) {
                    bitmap.recycle()
                    statusText = "Image OCR is not available for ${sourceLanguage.nativeName} in this build"
                } else {
                    val imageRecognizer = when (sourceLanguage.code) {
                        "zh" -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                        "hi", "mr" -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
                        "ja" -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                        "ko" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
                        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    }
                    imageRecognizer.process(InputImage.fromBitmap(bitmap, 0))
                        .addOnSuccessListener { result ->
                            recognizedText = result.text
                            detectedSourceLanguageCode = null
                            statusText = if (result.text.isBlank()) "No text detected" else "Image OCR completed locally"
                        }
                        .addOnFailureListener { statusText = "Image OCR failed: ${it.localizedMessage}" }
                        .addOnCompleteListener { imageRecognizer.close(); bitmap.recycle() }
                }
            }
        }

        val cameraResultLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val data = result.data
                val sourceText = data?.getStringExtra(LiveCameraActivity.EXTRA_TEXT).orEmpty()
                val translated = data?.getStringExtra(LiveCameraActivity.EXTRA_TRANSLATED).orEmpty()
                if (sourceText.isNotBlank()) recognizedText = sourceText
                if (translated.isNotBlank()) translatedText = translated
                detectedSourceLanguageCode = sourceLanguage.code
                statusText = if (translated.isNotBlank()) "Live camera translation completed locally" else "Camera text returned"
                if (saveHistory && sourceText.isNotBlank() && translated.isNotBlank()) {
                    val createdAt = System.currentTimeMillis()
                    history.add(0, listOf(sourceText, translated, createdAt.toString(), sourceLanguage.code, targetLanguage.code).joinToString("\u001f"))
                    while (history.size > 500) history.removeAt(history.lastIndex)
                    saveHistory(history)
                    linguaViewModel.addHistory(sourceText, translated, sourceLanguage.code, targetLanguage.code, "camera")
                }
            }
        }
        val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) cameraResultLauncher.launch(Intent(context, LiveCameraActivity::class.java).putExtra(LiveCameraActivity.EXTRA_SOURCE, sourceLanguage.code).putExtra(LiveCameraActivity.EXTRA_TARGET, targetLanguage.code))
            else statusText = "Camera permission was not granted"
        }
        val launchLiveCamera: () -> Unit = {
            if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                cameraResultLauncher.launch(Intent(context, LiveCameraActivity::class.java)
                    .putExtra(LiveCameraActivity.EXTRA_SOURCE, sourceLanguage.code)
                    .putExtra(LiveCameraActivity.EXTRA_TARGET, targetLanguage.code))
            } else cameraPermissionLauncher.launch(android.Manifest.permission.CAMERA)
        }

        DisposableEffect(Unit) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    when (intent?.action) {
                        ScreenTranslationService.RESULT_ACTION -> {
                            val source = intent.getStringExtra(ScreenTranslationService.EXTRA_SOURCE) ?: ""
                            val translated = intent.getStringExtra("translated") ?: ""
                            val actualSourceLanguage = intent.getStringExtra(ScreenTranslationService.EXTRA_SOURCE_LANGUAGE) ?: sourceLanguage.code
                            val actualTargetLanguage = intent.getStringExtra(ScreenTranslationService.EXTRA_TARGET_LANGUAGE) ?: targetLanguage.code
                            recognizedText = source
                            translatedText = translated
                            detectedSourceLanguageCode = actualSourceLanguage
                            if (currentSaveHistory && source.isNotBlank() && translated.isNotBlank()) {
                                val entry = "$source\u001f$translated\u001f${System.currentTimeMillis()}\u001f$actualSourceLanguage\u001f$actualTargetLanguage"
                                history.removeAll { old ->
                                    val fields = old.split('\u001f', limit = 2)
                                    fields.getOrNull(0) == source && fields.getOrNull(1) == translated
                                }
                                history.add(0, entry)
                                while (history.size > 500) history.removeAt(history.lastIndex)
                                saveHistory(history)
                                linguaViewModel.addHistory(source, translated, actualSourceLanguage, actualTargetLanguage, "screen")
                            }
                        }
                        ScreenTranslationService.STATUS_ACTION -> {
                            statusText = intent.getStringExtra("status") ?: ""
                            isRunning = ScreenTranslationService.running || statusText.contains("running", ignoreCase = true)
                            if (statusText.contains("stopped", ignoreCase = true) || statusText.contains("failed", ignoreCase = true)) isRunning = false
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(ScreenTranslationService.RESULT_ACTION)
                addAction(ScreenTranslationService.STATUS_ACTION)
            }
            LocalBroadcastManager.getInstance(context).registerReceiver(receiver, filter)
            onDispose { LocalBroadcastManager.getInstance(context).unregisterReceiver(receiver) }
        }

        val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                isRunning = false
                val intent = Intent(context, ScreenTranslationService::class.java).apply {
                    putExtra(ScreenTranslationService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(ScreenTranslationService.EXTRA_DATA, result.data)
                    putExtra(ScreenTranslationService.EXTRA_SOURCE, sourceLanguage.code)
                    putExtra(ScreenTranslationService.EXTRA_TARGET, targetLanguage.code)
                    putExtra(ScreenTranslationService.EXTRA_AUTO_DETECT, autoDetectSource)
                    putExtra(ScreenTranslationService.EXTRA_PROVIDER_ID, onlineProviderId)
                    putExtra(ScreenTranslationService.EXTRA_ALLOW_ONLINE, allowOnlineTranslation)
                    putExtra(ScreenTranslationService.EXTRA_INTERVAL_MS, intervalMs)
                    putExtra(ScreenTranslationService.EXTRA_OVERLAY, overlayEnabled)
                    putExtra(ScreenTranslationService.EXTRA_ENGINE_MODE, engineMode)
                    putExtra(ScreenTranslationService.EXTRA_ONLINE_ENDPOINT, if (allowOnlineTranslation) onlineEndpoint else "")
                    putExtra(ScreenTranslationService.EXTRA_ONLINE_API_KEY, onlineApiKey)
                    putExtra(ScreenTranslationService.EXTRA_OVERLAY_TEXT_SCALE, overlayTextScale)
                    putExtra(ScreenTranslationService.EXTRA_OVERLAY_OPACITY, overlayOpacity)
                    putExtra(ScreenTranslationService.EXTRA_BUBBLE_SIZE_DP, bubbleSizeDp)
                    putExtra(ScreenTranslationService.EXTRA_TRANSLATION_MODE, selectedMode)
                    putExtra(ScreenTranslationService.EXTRA_AUTO_APP_PROFILES, autoAppProfilesEnabled)
                }
                ContextCompat.startForegroundService(context, intent)
                statusText = "Starting screen capture…"
            } else statusText = "Screen capture cancelled"
        }
        val launchProjection: () -> Unit = {
            val manager = context.getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(manager.createScreenCaptureIntent())
        }
        val overlayPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            overlayEnabled = Build.VERSION.SDK_INT >= 23 && Settings.canDrawOverlays(context)
            prefs.edit().putBoolean("overlay", overlayEnabled).apply()
            if (overlayEnabled) launchProjection() else statusText = "Overlay permission was not granted"
        }
        val usageAccessLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            @Suppress("DEPRECATION")
            val allowed = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
            autoAppProfilesEnabled = allowed
            prefs.edit().putBoolean("auto_app_profiles", allowed).apply()
            statusText = if (allowed) "Automatic app profiles enabled" else "Usage access was not granted"
        }
        val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (overlayEnabled && Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(context)) {
                overlayPermission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
            } else launchProjection()
        }
        val startCapture: () -> Unit = {
            if (!OcrLanguageSupport.isSupported(sourceLanguage.code)) {
                statusText = "OCR for ${sourceLanguage.nativeName} is not available in this build. Choose a language using a supported OCR script."
            } else if (sourceLanguage.code == targetLanguage.code) {
                statusText = "Choose two different languages first"
            } else if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            } else if (overlayEnabled && Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(context)) {
                overlayPermission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
            } else launchProjection()
        }

        val downloadModels: () -> Unit = {
            if (sourceLanguage.code == targetLanguage.code) {
                statusText = "Choose two different languages first"
            } else {
                statusText = "Downloading offline translation model…"
                val modelTranslator = Translation.getClient(
                    TranslatorOptions.Builder().setSourceLanguage(sourceLanguage.code).setTargetLanguage(targetLanguage.code).build()
                )
                modelTranslator.downloadModelIfNeeded()
                    .addOnSuccessListener { statusText = "Offline model is ready"; modelTranslator.close() }
                    .addOnFailureListener { statusText = "Model download failed: ${it.localizedMessage ?: "check your connection"}"; modelTranslator.close() }
            }
        }

        val bg = if (darkTheme) Color(0xFF090817) else Color(0xFFF6F4FC)
        val panel = if (darkTheme) Color(0xFF151329) else Color.White
        val panel2 = if (darkTheme) Color(0xFF211D3D) else Color(0xFFEDE9FA)
        val textPrimary = if (darkTheme) Color(0xFFF8F6FF) else Color(0xFF211B36)
        val textSecondary = if (darkTheme) Color(0xFFAAA4C4) else Color(0xFF716987)
        val accent = Color(0xFF8B5CF6)
        val mint = Color(0xFF35D6B0)
        var selectedTab by remember { mutableIntStateOf(0) }

        MaterialTheme(colorScheme = if (darkTheme) darkColorScheme(
            primary = accent, secondary = mint, tertiary = Color(0xFFB78CFF), background = bg, surface = panel,
            onBackground = Color(0xFFF8F6FF), onSurface = Color(0xFFF8F6FF), onSurfaceVariant = Color(0xFFAAA4C4)
        ) else lightColorScheme(
            primary = accent, secondary = mint, tertiary = Color(0xFF7651D8), background = bg, surface = panel,
            onBackground = textPrimary, onSurface = textPrimary, onSurfaceVariant = Color(0xFF716987)
        )) {
            val localeLanguage = Locale.getDefault().language.lowercase()
            val isPersian = localeLanguage == "fa"
            val appLayoutDirection = if (localeLanguage in setOf("fa", "ar", "he", "ur")) LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalLayoutDirection provides appLayoutDirection) {
            Scaffold(
                containerColor = bg,
                bottomBar = {
                    NavigationBar(
                        containerColor = if (darkTheme) Color(0xFF100D20) else Color.White,
                        contentColor = textPrimary,
                        tonalElevation = 10.dp
                    ) {
                        NavigationBarItem(selected = selectedTab == 0, onClick = { selectedTab = 0 }, icon = { Icon(Icons.Default.Home, null) }, label = { Text(stringResource(R.string.nav_home)) })
                        NavigationBarItem(selected = selectedTab == 1, onClick = { selectedTab = 1 }, icon = { Icon(Icons.Default.Language, null) }, label = { Text(stringResource(R.string.nav_languages)) })
                        NavigationBarItem(selected = selectedTab == 2, onClick = { selectedTab = 2 }, icon = { Icon(Icons.Default.History, null) }, label = { Text(stringResource(R.string.nav_history)) })
                        NavigationBarItem(selected = selectedTab == 3, onClick = { selectedTab = 3 }, icon = { Icon(Icons.Default.Tune, null) }, label = { Text(stringResource(R.string.nav_settings)) })
                    }
                }
            ) { padding ->
                Column(
                    Modifier.fillMaxSize().background(Brush.verticalGradient(if (darkTheme) listOf(Color(0xFF21133F), bg, Color(0xFF090817)) else listOf(Color(0xFFEDE7FF), bg, Color(0xFFF6F4FC))))
                        .padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
                ) {
                    Spacer(Modifier.height(18.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = RoundedCornerShape(16.dp), color = Color(0xFF38206F), modifier = Modifier.size(48.dp)) {
                            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Translate, null, tint = accent, modifier = Modifier.size(25.dp)) }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("LINGUA PREMIUM", color = textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Black, letterSpacing = 1.1.sp)
                            Text(if (isPersian) "مترجم هوشمند صفحه  •  ۴.۶.۰" else "SMART SCREEN TRANSLATOR  •  4.6.0", color = Color(0xFFAAA0CE), fontSize = 9.sp, letterSpacing = 1.0.sp)
                        }
                        Surface(shape = RoundedCornerShape(50), color = if (isRunning) Color(0xFF153D37) else Color(0xFF202B42)) {
                            Row(Modifier.padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).background(if (isRunning) mint else Color(0xFF71809D), RoundedCornerShape(50)))
                                Spacer(Modifier.width(7.dp)); Text(if (isRunning) "LIVE" else "READY", color = if (isRunning) mint else Color(0xFFAFBCD4), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Spacer(Modifier.height(26.dp))

                    if (selectedTab == 0) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(26.dp),
                            color = Color.Transparent
                        ) {
                            Box(
                                Modifier.background(
                                    Brush.linearGradient(
                                        if (darkTheme) listOf(Color(0xFF45218A), Color(0xFF22204E), Color(0xFF123C53))
                                        else listOf(Color(0xFFDCD0FF), Color(0xFFE6E2FF), Color(0xFFD5F6F0))
                                    )
                                ).padding(20.dp)
                            ) {
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Surface(shape = RoundedCornerShape(50), color = Color(0x3320D6B0)) {
                                            Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Default.AutoAwesome, null, tint = if (darkTheme) mint else Color(0xFF087D69), modifier = Modifier.size(14.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(if (isPersian) "ترجمه هوشمند صفحه" else "SMART SCREEN TRANSLATION", color = if (darkTheme) Color.White else Color(0xFF24304A), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                                            }
                                        }
                                        Spacer(Modifier.weight(1f))
                                        Icon(Icons.Default.Translate, null, tint = if (darkTheme) Color(0xFFD8CCFF) else Color(0xFF6342B5), modifier = Modifier.size(30.dp))
                                    }
                                    Spacer(Modifier.height(17.dp))
                                    Text(if (isPersian) "صفحه‌ات را" else "Your screen,", color = if (darkTheme) Color.White else Color(0xFF211B36), fontSize = 29.sp, fontWeight = FontWeight.Bold)
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (isPersian) "بفهم و ترجمه کن." else "understood.", color = if (darkTheme) Color(0xFFD3B8FF) else Color(0xFF6843C2), fontSize = 29.sp, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.width(7.dp)); Icon(Icons.Default.AutoAwesome, null, tint = if (darkTheme) mint else Color(0xFF078D78), modifier = Modifier.size(21.dp))
                                    }
                                    Spacer(Modifier.height(7.dp))
                                    Text(if (isPersian) "متن برنامه‌ها را در لحظه شناسایی و ترجمه کن." else "Translate text from any app in real time.", color = if (darkTheme) Color(0xFFD2CBE8) else Color(0xFF514A69), fontSize = 12.sp)
                                }
                            }
                        }
                        Spacer(Modifier.height(18.dp))

                        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = panel) {
                            Column(Modifier.padding(18.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (isPersian) "زبان‌های ترجمه" else "TRANSLATION PAIR", color = textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                                    Spacer(Modifier.weight(1f)); Icon(Icons.Default.SwapHoriz, null, tint = accent)
                                }
                                Spacer(Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    LanguageCard(Modifier.weight(1f), "FROM", sourceLanguage, sourceExpanded, { sourceExpanded = it }, { sourceLanguage = it; sourceExpanded = false; prefs.edit().putString("source_language", it.code).apply() }, darkTheme)
                                    IconButton(onClick = {
                                        val previousSource = sourceLanguage
                                        sourceLanguage = targetLanguage
                                        targetLanguage = previousSource
                                        prefs.edit().putString("source_language", sourceLanguage.code).putString("target_language", targetLanguage.code).apply()
                                    }) { Icon(Icons.Default.SwapHoriz, "Swap languages", tint = Color(0xFF9B8AC7), modifier = Modifier.size(20.dp)) }
                                    LanguageCard(Modifier.weight(1f), "TO", targetLanguage, targetExpanded, { targetExpanded = it }, { targetLanguage = it; targetExpanded = false; prefs.edit().putString("target_language", it.code).apply() }, darkTheme)
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = panel) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(if (isPersian) "حالت ترجمه" else "TRANSLATION MODE", color = textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                                val modeRows = listOf(
                                    listOf("gaming" to "Gaming", "reading" to "Reading", "smart" to "Smart"),
                                    listOf("saver" to "Battery saver", "quality" to "High quality", "bilingual" to "Bilingual")
                                )
                                modeRows.forEach { modes ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                        modes.forEach { (mode, label) ->
                                            FilterChip(selected = selectedMode == mode, onClick = {
                                                selectedMode = mode
                                                val newInterval = when (mode) { "gaming" -> 900L; "reading" -> 3000L; "saver" -> 5000L; "quality" -> 750L; else -> 1500L }
                                                intervalMs = newInterval
                                                prefs.edit().putString("translation_mode", mode).putLong("interval_ms", newInterval).apply()
                                            }, label = { Text(label, fontSize = 11.sp) })
                                        }
                                    }
                                }
                                Text("Mode adjusts capture frequency. High Quality uses more processing; Battery Saver reduces capture frequency. Bilingual keeps original and translation together in the app.", color = textSecondary, fontSize = 11.sp, lineHeight = 16.sp)
                            }
                        }
                        if (!OcrLanguageSupport.isSupported(sourceLanguage.code)) {
                            Spacer(Modifier.height(8.dp))
                            Text("OCR limitation: the current text recognizer does not support ${sourceLanguage.nativeName}. Translation support does not mean screen-text recognition is available.", color = if (darkTheme) Color(0xFFFFC078) else Color(0xFF9A5A00), fontSize = 12.sp, lineHeight = 17.sp)
                        }
                        Spacer(Modifier.height(14.dp))

                        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = panel2) {
                            Column(Modifier.padding(18.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("LIVE TRANSLATION", color = textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                                        Text(if (isRunning) "Listening to your screen" else "Ready when you are", color = textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    Surface(shape = RoundedCornerShape(14.dp), color = Color(0xFF24365B)) { Icon(Icons.Default.GraphicEq, null, tint = mint, modifier = Modifier.padding(11.dp).size(23.dp)) }
                                }
                                Spacer(Modifier.height(17.dp))
                                Text(if (isPersian) "متن شناسایی‌شده • قابل ویرایش" else "DETECTED TEXT • EDITABLE", color = mint, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                Spacer(Modifier.height(6.dp))
                                OutlinedTextField(value = recognizedText, onValueChange = { recognizedText = it; detectedSourceLanguageCode = null }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 6, placeholder = { Text("Recognized text appears here. You can correct it before translating.") })
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { imagePicker.launch("image/*") }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Image, null); Spacer(Modifier.width(6.dp)); Text("Translate image") }
                                    OutlinedButton(onClick = { launchLiveCamera() }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.CameraAlt, null); Spacer(Modifier.width(6.dp)); Text("Live camera") }
                                    OutlinedButton(onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        recognizedText = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                        detectedSourceLanguageCode = null
                                        statusText = if (recognizedText.isBlank()) "Clipboard is empty" else "Text pasted from clipboard"
                                        if (autoDetectSource && recognizedText.length >= 12) {
                                            LanguageIdentification.getClient().identifyLanguage(recognizedText)
                                                .addOnSuccessListener { detected ->
                                                    val normalized = detected.substringBefore('-').lowercase()
                                                    if (normalized != "und" && normalized != targetLanguage.code && LanguageCatalog.all.any { it.code == normalized }) {
                                                        detectedSourceLanguageCode = normalized
                                                        statusText = "Clipboard language detected: $normalized"
                                                    }
                                                }
                                        }
                                    }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.ContentPaste, null); Spacer(Modifier.width(6.dp)); Text("Paste text") }
                                }
                                OutlinedButton(
                                    onClick = {
                                        val phrase = recognizedText.trim()
                                        if (phrase.isBlank()) {
                                            statusText = "Enter text before translating"
                                        } else {
                                            manualTranslating = true
                                            val selectedSource = sourceLanguage.code
                                            val startTranslation: (String) -> Unit = { actualSource ->
                                                if (actualSource == targetLanguage.code) {
                                                    manualTranslating = false
                                                    statusText = "Detected source and target languages are the same"
                                                } else {
                                                    detectedSourceLanguageCode = actualSource
                                                    val offlineClient = if (engineMode == "online") null else Translation.getClient(
                                                        TranslatorOptions.Builder().setSourceLanguage(actualSource).setTargetLanguage(targetLanguage.code).build()
                                                    )
                                                    val runTranslation: () -> Unit = {
                                                        GlossaryTranslationPipeline.translate(context, phrase, actualSource, targetLanguage.code,
                                                            runCatching { TranslationRoutingPolicy.Mode.valueOf(engineMode.uppercase()) }.getOrDefault(TranslationRoutingPolicy.Mode.AUTO),
                                                            if (allowOnlineTranslation) onlineEndpoint else "", onlineApiKey, offlineClient,
                                                            onlineProviderId, allowOnlineTranslation, requestGroup = "manual") { result, error ->
                                                            manualTranslating = false
                                                            if (result != null) {
                                                                translatedText = result.text
                                                                statusText = "Translation completed • $actualSource → ${targetLanguage.code}"
                                                                if (saveHistory) {
                                                                    val createdAt = System.currentTimeMillis()
                                                                    history.add(0, listOf(phrase, result.text, createdAt.toString(), actualSource, targetLanguage.code).joinToString("\u001f"))
                                                                    while (history.size > 500) history.removeAt(history.lastIndex)
                                                                    saveHistory(history)
                                                                    linguaViewModel.addHistory(phrase, result.text, actualSource, targetLanguage.code, "manual")
                                                                }
                                                            } else statusText = error?.localizedMessage ?: "Translation failed"
                                                            offlineClient?.close()
                                                        }
                                                    }
                                                    if (offlineClient == null) runTranslation() else offlineClient.downloadModelIfNeeded().addOnSuccessListener { runTranslation() }.addOnFailureListener {
                                                        if (engineMode == "auto") runTranslation() else { manualTranslating = false; statusText = it.localizedMessage ?: "Offline model download failed"; offlineClient.close() }
                                                    }
                                                }
                                            }
                                            val knownSource = if (autoDetectSource) detectedSourceLanguageCode else null
                                            if (knownSource != null) startTranslation(knownSource)
                                            else if (autoDetectSource && phrase.length >= 12) {
                                                LanguageIdentification.getClient().identifyLanguage(phrase)
                                                    .addOnSuccessListener { detected ->
                                                        val normalized = detected.substringBefore('-').lowercase()
                                                        val actual = normalized.takeIf { it != "und" && it != targetLanguage.code && LanguageCatalog.all.any { language -> language.code == it } } ?: selectedSource
                                                        startTranslation(actual)
                                                    }
                                                    .addOnFailureListener { startTranslation(selectedSource) }
                                            } else startTranslation(selectedSource)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(), enabled = !manualTranslating,
                                    shape = RoundedCornerShape(12.dp)
                                ) { Icon(Icons.Default.Translate, null); Spacer(Modifier.width(7.dp)); Text(if (manualTranslating) "Translating…" else "Translate edited text") }
                                HorizontalDivider(Modifier.padding(vertical = 14.dp), color = Color(0xFF2A3957))
                                Text(if (isPersian) "ترجمه" else "TRANSLATION", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                Spacer(Modifier.height(6.dp))
                                Text(translatedText, color = textPrimary, fontSize = 17.sp, lineHeight = 25.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(14.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { copyText(context, translatedText) }, modifier = Modifier.weight(1f), enabled = translatedText.isNotBlank(), shape = RoundedCornerShape(12.dp)) { Icon(Icons.Default.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy") }
                                    OutlinedButton(onClick = { shareText(context, translatedText) }, modifier = Modifier.weight(1f), enabled = translatedText.isNotBlank(), shape = RoundedCornerShape(12.dp)) { Icon(Icons.Default.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Share") }
                                    OutlinedButton(onClick = {
                                        textToSpeech.language = Locale.forLanguageTag(targetLanguage.code)
                                        textToSpeech.speak(translatedText, TextToSpeech.QUEUE_FLUSH, null, "screen_translation")
                                    }, modifier = Modifier.weight(1f), enabled = translatedText.isNotBlank() && ttsReady, shape = RoundedCornerShape(12.dp)) { Icon(Icons.Default.VolumeUp, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Listen") }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = {
                                if (isRunning) {
                                    context.stopService(Intent(context, ScreenTranslationService::class.java)); isRunning = false
                                    statusText = "Screen capture stopped"
                                } else startCapture()
                            },
                            modifier = Modifier.fillMaxWidth().height(58.dp), shape = RoundedCornerShape(17.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = if (isRunning) Color(0xFFB94765) else Color(0xFF8B5CF6))
                        ) {
                            Icon(if (isRunning) Icons.Default.Stop else Icons.Default.PlayArrow, null)
                            Spacer(Modifier.width(9.dp)); Text(if (isRunning) "Stop live translation" else "Start live translation", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                        if (statusText.isNotBlank()) { Spacer(Modifier.height(9.dp)); Text(statusText, color = textSecondary, fontSize = 12.sp) }
                        Spacer(Modifier.height(15.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FeatureTile(Modifier.weight(1f), Icons.Default.FlashOn, "Quick capture", "Tap to translate", accent)
                            FeatureTile(Modifier.weight(1f), Icons.Default.Security, "On-device OCR", "Local text detection", mint)
                        }
                        Spacer(Modifier.height(22.dp))
                        Text("PRIVATE BY DESIGN", color = Color(0xFF7284A6), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                        Spacer(Modifier.height(5.dp))
                        Text("OCR and on-device translation run locally after the required language model is available. Screen capture is handled by Android MediaProjection.", color = textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                    } else if (selectedTab == 1) {
                        Text("Language library", color = textPrimary, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        Text("Translation support and OCR availability are listed separately.", color = textSecondary, fontSize = 13.sp)
                        Spacer(Modifier.height(14.dp))
                        OutlinedTextField(value = languageQuery, onValueChange = { languageQuery = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search languages") }, leadingIcon = { Icon(Icons.Default.Search, null) })
                        Spacer(Modifier.height(10.dp))
                        LanguageCatalog.all.filter { it.name.contains(languageQuery, true) || it.nativeName.contains(languageQuery, true) || it.code.contains(languageQuery, true) }.forEach { language ->
                            val ocrAvailable = OcrLanguageSupport.isSupported(language.code)
                            Surface(Modifier.fillMaxWidth().padding(bottom = 7.dp), color = panel, shape = RoundedCornerShape(14.dp)) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(language.nativeName, color = textPrimary, fontWeight = FontWeight.SemiBold)
                                        Text("${language.name} • ${language.code}", color = textSecondary, fontSize = 11.sp)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("Translation", color = mint, fontSize = 10.sp)
                                        Text(if (ocrAvailable) "OCR available" else "OCR unavailable", color = if (ocrAvailable) mint else textSecondary, fontSize = 10.sp)
                                        if (OcrLanguageSupport.requiresDownloadableModel(language.code)) Text("Model downloads on first use", color = textSecondary, fontSize = 9.sp)
                                    }
                                }
                            }
                        }
                        OutlinedButton(onClick = downloadModels, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.CloudDownload, null); Spacer(Modifier.width(8.dp)); Text("Download current translation pair") }
                    } else if (selectedTab == 2) {
                        Text(if (isPersian) "تاریخچه ترجمه‌ها" else "Your history", color = textPrimary, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        Text(if (isPersian) "متن‌هایی که اخیراً ترجمه کرده‌ای" else "Recently translated text", color = textSecondary, fontSize = 13.sp)
                        Spacer(Modifier.height(14.dp))
                        OutlinedTextField(
                            value = historyQuery, onValueChange = { historyQuery = it },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            placeholder = { Text("Search history") }, leadingIcon = { Icon(Icons.Default.Search, null) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = !favoritesOnly && !historyCurrentPairOnly, onClick = { favoritesOnly = false; historyCurrentPairOnly = false }, label = { Text("All") })
                            FilterChip(selected = historyCurrentPairOnly, onClick = { historyCurrentPairOnly = !historyCurrentPairOnly; favoritesOnly = false }, label = { Text("Current pair") })
                            FilterChip(selected = favoritesOnly, onClick = { favoritesOnly = !favoritesOnly; historyCurrentPairOnly = false }, label = { Text("Favorites") }, leadingIcon = { Icon(Icons.Default.Star, null, modifier = Modifier.size(16.dp)) })
                        }
                        Spacer(Modifier.height(8.dp))
                        val visibleHistory = history.filter { entry ->
                            val fields = entry.split('\u001f')
                            entry.contains(historyQuery, ignoreCase = true) &&
                                (!favoritesOnly || entry in favorites) &&
                                (!historyCurrentPairOnly || (fields.getOrNull(3) == sourceLanguage.code && fields.getOrNull(4) == targetLanguage.code))
                        }
                        if (visibleHistory.isEmpty()) {
                            EmptyState("No translations yet", "Your saved translations will appear here.", Icons.Default.History)
                        } else {
                            visibleHistory.forEach { entry ->
                                val parts = entry.split('\u001f', limit = 5)
                                Surface(Modifier.fillMaxWidth().padding(bottom = 10.dp), color = panel, shape = RoundedCornerShape(18.dp)) {
                                    Column(Modifier.padding(16.dp)) {
                                        Text(parts.getOrElse(0) { "" }, color = if (darkTheme) Color(0xFFB7C5DF) else Color(0xFF65738E), fontSize = 13.sp, lineHeight = 19.sp)
                                        Spacer(Modifier.height(8.dp)); Text(parts.getOrElse(1) { "" }, color = textPrimary, fontSize = 15.sp, lineHeight = 22.sp)
                                        parts.getOrNull(2)?.toLongOrNull()?.let { timestamp -> Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(timestamp)), color = textSecondary, fontSize = 10.sp) }
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                            IconButton(onClick = {
                                                val item = entry
                                                val nowFavorite = if (item in favorites) { favorites.remove(item); false } else { favorites.add(item); true }
                                                prefs.edit().putStringSet("favorites", favorites.toSet()).apply()
                                                val favoriteFields = item.split('\u001f')
                                                if (favoriteFields.size >= 2) linguaViewModel.setFavorite(favoriteFields[0], favoriteFields[1], nowFavorite)
                                            }) { Icon(Icons.Default.Star, "Favorite", tint = if (entry in favorites) Color(0xFFFFC45B) else textSecondary) }
                                            IconButton(onClick = { copyText(context, parts.getOrElse(1) { "" }) }) { Icon(Icons.Default.ContentCopy, "Copy", tint = accent) }
                                            IconButton(onClick = {
                                                history.remove(entry); favorites.remove(entry); saveHistory(history); prefs.edit().putStringSet("favorites", favorites.toSet()).apply()
                                                val fields = entry.split('\u001f')
                                                if (fields.size >= 2) linguaViewModel.deleteHistory(fields[0], fields[1])
                                            }) { Icon(Icons.Default.Delete, "Delete", tint = textSecondary) }
                                        }
                                    }
                                }
                            }
                            OutlinedButton(onClick = {
                                val csv = buildString {
                                    appendLine("source,translation,timestamp,source_language,target_language")
                                    history.forEach { item ->
                                        val fields = item.split('\u001f')
                                        val cells = (0..4).map { fields.getOrElse(it) { "" } }
                                        appendLine(cells.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" })
                                    }
                                }
                                shareText(context, csv)
                            }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Share, null); Spacer(Modifier.width(8.dp)); Text("Export history as CSV") }
                            OutlinedButton(onClick = {
                                history.clear(); favorites.clear(); prefs.edit().remove("history").remove("favorites").apply()
                                linguaViewModel.clearHistory()
                            }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.DeleteSweep, null); Spacer(Modifier.width(8.dp)); Text("Clear history") }
                        }
                    } else {
                        Text(if (isPersian) "تنظیمات" else "Preferences", color = textPrimary, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        Text(if (isPersian) "لینگوا را مطابق نیازت تنظیم کن" else "Make Lingua work your way", color = textSecondary, fontSize = 13.sp)
                        Spacer(Modifier.height(18.dp))
                        Surface(Modifier.fillMaxWidth(), color = panel, shape = RoundedCornerShape(20.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
                                Text("APPEARANCE & PRIVACY", color = textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                                Text("Appearance", color = textPrimary, fontWeight = FontWeight.Medium)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (mode, label) ->
                                        FilterChip(
                                            selected = themeMode == mode,
                                            onClick = { themeMode = mode; prefs.edit().putString("theme_mode", mode).remove("dark_theme").apply() },
                                            label = { Text(label) }
                                        )
                                    }
                                }
                                SettingSwitch("Save local history", "Keep recent translations on this device", saveHistory) { checked -> saveHistory = checked; prefs.edit().putBoolean("save_history", checked).apply(); if (!checked) { history.clear(); favorites.clear(); prefs.edit().remove("history").remove("favorites").apply(); linguaViewModel.clearHistory() } }
                                HorizontalDivider(color = if (darkTheme) Color(0xFF2A3957) else Color(0xFFD8E0EE))
                                Text("CAPTURE PERFORMANCE", color = textSecondary, fontWeight = FontWeight.SemiBold)
                                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    listOf(500L to "Fast", 1500L to "Balanced", 3000L to "Saver").forEach { (ms, label) ->
                                        FilterChip(selected = intervalMs == ms, onClick = { intervalMs = ms; prefs.edit().putLong("interval_ms", ms).apply() }, label = { Text(label) })
                                    }
                                }
                                HorizontalDivider(color = Color(0xFF2A3957))
                                SettingSwitch("Floating overlay", "Show translation controls over other apps", overlayEnabled) { checked ->
                                    overlayEnabled = checked; prefs.edit().putBoolean("overlay", checked).apply()
                                    if (checked && Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(context)) overlayPermission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                                }
                                Text("Overlay text size", color = textPrimary, fontWeight = FontWeight.Medium)
                                Slider(value = overlayTextScale, onValueChange = { overlayTextScale = it; prefs.edit().putFloat("overlay_text_scale", it).apply() }, valueRange = 0.75f..1.5f)
                                Text("Overlay opacity", color = textPrimary, fontWeight = FontWeight.Medium)
                                Slider(value = overlayOpacity, onValueChange = { overlayOpacity = it; prefs.edit().putFloat("overlay_opacity", it).apply() }, valueRange = 0.35f..1f)
                                Text("Floating bubble size", color = textPrimary, fontWeight = FontWeight.Medium)
                                Slider(value = bubbleSizeDp, onValueChange = { bubbleSizeDp = it; prefs.edit().putFloat("bubble_size_dp", it).apply() }, valueRange = 46f..76f)
                                HorizontalDivider(color = if (darkTheme) Color(0xFF2A3957) else Color(0xFFD8E0EE))
                                Text("TRANSLATION ENGINE", color = textSecondary, fontWeight = FontWeight.SemiBold)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                    listOf("auto" to "Smart", "offline" to "Offline", "online" to "Online").forEach { (value, label) ->
                                        FilterChip(selected = engineMode == value, onClick = { engineMode = value; prefs.edit().putString("engine_mode", value).apply() }, label = { Text(label) })
                                    }
                                }
                                SettingSwitch(
                                    "Detect source language automatically",
                                    "Evaluates multiple on-device OCR scripts, then identifies the language from recognized text. Uses more processing power; installed OCR models determine script coverage.",
                                    autoDetectSource
                                ) { checked -> autoDetectSource = checked; prefs.edit().putBoolean("auto_detect_source", checked).apply() }
                                SettingSwitch(
                                    "Allow online translation",
                                    "When enabled, recognized text may be sent to the HTTPS provider configured below. Disabled by default.",
                                    allowOnlineTranslation
                                ) { checked ->
                                    allowOnlineTranslation = checked
                                    prefs.edit().putBoolean("allow_online_translation", checked).apply()
                                }
                                Text("ONLINE PROVIDER", color = textSecondary, fontWeight = FontWeight.SemiBold)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("libretranslate" to "LibreTranslate", "mymemory" to "MyMemory").forEach { (id, label) ->
                                        FilterChip(selected = onlineProviderId == id, onClick = { onlineProviderId = id; prefs.edit().putString("online_provider", id).apply() }, label = { Text(label) })
                                    }
                                }
                                if (onlineProviderId == "mymemory") Text("MyMemory sends text to its fixed HTTPS service when online consent is enabled. Availability and rate limits are controlled by that provider.", color = textSecondary, fontSize = 11.sp)
                                OutlinedTextField(
                                    value = onlineEndpoint,
                                    onValueChange = { onlineEndpoint = it; prefs.edit().putString("online_endpoint", it).apply() },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = onlineProviderId == "libretranslate",
                                    singleLine = true,
                                    label = { Text("Online API endpoint") },
                                    placeholder = { Text("https://your-server/translate") },
                                    supportingText = { Text("Used by LibreTranslate. MyMemory uses its built-in HTTPS endpoint. Online transmission also requires the opt-in switch above.") }
                                )
                                OutlinedTextField(
                                    value = onlineApiKey,
                                    onValueChange = { onlineApiKey = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = onlineProviderId == "libretranslate",
                                    singleLine = true,
                                    label = { Text("API key (optional)") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done)
                                )
                                Text(
                                    when (engineMode) {
                                        "online" -> if (allowOnlineTranslation) "Online mode sends recognized screen text to the selected provider. No offline fallback is used." else "Online mode is blocked until you explicitly enable online translation above."
                                        "offline" -> "Offline mode keeps translation on this device. No screen text is sent to a translation server."
                                        else -> if (allowOnlineTranslation) "Smart mode may send recognized text to the selected provider and falls back to the downloaded offline model." else "Smart mode stays on-device because online translation consent is disabled."
                                    },
                                    color = textSecondary, fontSize = 12.sp, lineHeight = 17.sp
                                )
                                OutlinedButton(onClick = downloadModels, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.CloudDownload, null); Spacer(Modifier.width(8.dp)); Text("Download offline language model") }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Surface(Modifier.fillMaxWidth(), color = panel, shape = RoundedCornerShape(20.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                Text("INSTALLED OCR MODELS", color = textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                                Text("Download a model by choosing its language and using the download button above. Models are stored in app-private storage.", color = textSecondary, fontSize = 12.sp)
                                if (installedOcrModels.isEmpty()) Text("No downloadable OCR models installed", color = textSecondary, fontSize = 12.sp)
                                installedOcrModels.forEach { languageCode ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(LanguageCatalog.all.firstOrNull { it.code == languageCode }?.nativeName ?: languageCode, color = textPrimary)
                                            Text("${TesseractOcrEngine.modelSizeBytes(context, languageCode) / (1024 * 1024)} MB", color = textSecondary, fontSize = 11.sp)
                                        }
                                        TextButton(onClick = {
                                            TesseractOcrEngine.deleteModel(context, languageCode) { success ->
                                                installedOcrModels = TesseractOcrEngine.installedModelLanguages(context)
                                                statusText = if (success) "OCR model deleted" else "Could not delete OCR model"
                                            }
                                        }, enabled = !isRunning) { Icon(Icons.Default.Delete, null); Text("Delete") }
                                    }
                                }
                                OutlinedButton(onClick = {
                                    if (!OcrLanguageSupport.requiresDownloadableModel(sourceLanguage.code)) statusText = "The selected OCR language does not require a downloadable Tesseract model"
                                    else {
                                        statusText = "Downloading OCR model for ${sourceLanguage.nativeName}…"
                                        ocrDownloadProgress = 0
                                        TesseractOcrEngine.ensureModel(context, sourceLanguage.code, { progress -> ocrDownloadProgress = progress }) { ready, error ->
                                            installedOcrModels = TesseractOcrEngine.installedModelLanguages(context)
                                            ocrDownloadProgress = -1
                                            statusText = if (ready) "OCR model ready" else "OCR model download failed: ${error ?: "unknown error"}"
                                        }
                                    }
                                }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.CloudDownload, null); Spacer(Modifier.width(6.dp)); Text("Download selected OCR model") }
                                if (ocrDownloadProgress >= 0) {
                                    LinearProgressIndicator(progress = ocrDownloadProgress / 100f, modifier = Modifier.fillMaxWidth())
                                    Text("Downloading OCR model: $ocrDownloadProgress%", color = textSecondary, fontSize = 11.sp)
                                }
                                OutlinedButton(onClick = { installedOcrModels = TesseractOcrEngine.installedModelLanguages(context) }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(6.dp)); Text("Refresh model list") }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Surface(Modifier.fillMaxWidth(), color = panel, shape = RoundedCornerShape(20.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                Text("PERSONAL GLOSSARY", color = textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                                Text("Phrase-level rules can replace terms inside a sentence. Entries are stored locally and matched by the selected language pair.", color = textSecondary, fontSize = 12.sp)
                                OutlinedTextField(value = glossarySource, onValueChange = { glossarySource = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Original phrase") })
                                OutlinedTextField(value = glossaryTarget, onValueChange = { glossaryTarget = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Preferred translation") })
                                Button(onClick = {
                                    if (GlossaryStore.put(context, glossarySource, glossaryTarget, sourceLanguage.code, targetLanguage.code)) {
                                        val sourcePhrase = glossarySource.trim(); val targetPhrase = glossaryTarget.trim()
                                        linguaViewModel.saveGlossary(GlossaryEntity(sourceText = sourcePhrase, targetText = targetPhrase,
                                            sourceLanguage = sourceLanguage.code, targetLanguage = targetLanguage.code))
                                        glossaryEntries = GlossaryStore.all(context); glossarySource = ""; glossaryTarget = ""
                                        statusText = "Glossary entry saved locally for ${sourceLanguage.code} → ${targetLanguage.code}"
                                    } else statusText = "Enter both phrases"
                                }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Add glossary entry") }
                                glossaryEntries.forEach { entry ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) { Text(entry.source, color = textPrimary, fontWeight = FontWeight.Medium); Text(entry.target, color = textSecondary, fontSize = 12.sp) }
                                        IconButton(onClick = {
                                            GlossaryStore.remove(context, entry.source)
                                            linguaViewModel.removeGlossary(entry.source)
                                            glossaryEntries = GlossaryStore.all(context)
                                        }) { Icon(Icons.Default.Delete, "Remove glossary entry", tint = textSecondary) }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Surface(Modifier.fillMaxWidth(), color = panel, shape = RoundedCornerShape(20.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                Text("PER-APP PROFILES", color = textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                                Text("Save language, mode and overlay preferences for a package. Automatic switching reads the foreground package name through Android Usage Access; it does not read screen content or message text.", color = textSecondary, fontSize = 12.sp)
                                SettingSwitch("Automatically apply app profiles", "Requires the Android Usage Access permission", autoAppProfilesEnabled) { enabled ->
                                    if (enabled) usageAccessLauncher.launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                                    else {
                                        autoAppProfilesEnabled = false
                                        prefs.edit().putBoolean("auto_app_profiles", false).apply()
                                    }
                                }
                                OutlinedTextField(value = profilePackage, onValueChange = { profilePackage = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Android package name") }, placeholder = { Text("com.example.app") })
                                Button(onClick = {
                                    val packageName = profilePackage.trim()
                                    if (packageName.isBlank() || !packageName.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))) statusText = "Enter a valid Android package name"
                                    else {
                                        linguaViewModel.saveProfile(AppProfileEntity(
                                            packageName = packageName,
                                            sourceLanguage = sourceLanguage.code,
                                            targetLanguage = targetLanguage.code,
                                            translationMode = selectedMode,
                                            overlayEnabled = overlayEnabled,
                                            engineMode = engineMode,
                                            onlineProvider = onlineProviderId,
                                            onlineEndpoint = onlineEndpoint,
                                            allowOnline = allowOnlineTranslation,
                                            autoDetectSource = autoDetectSource,
                                            overlayTextScale = overlayTextScale,
                                            overlayOpacity = overlayOpacity,
                                            bubbleSizeDp = bubbleSizeDp,
                                            intervalMs = intervalMs
                                        ))
                                        statusText = "App profile saved"
                                    }
                                }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Save, null); Spacer(Modifier.width(6.dp)); Text("Save current settings for this app") }
                                appProfiles.forEach { profile ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(profile.packageName, color = textPrimary, fontWeight = FontWeight.Medium)
                                            Text("${profile.sourceLanguage} → ${profile.targetLanguage} • ${profile.translationMode}", color = textSecondary, fontSize = 11.sp)
                                        }
                                        TextButton(onClick = {
                                            sourceLanguage = LanguageCatalog.all.firstOrNull { it.code == profile.sourceLanguage } ?: sourceLanguage
                                            targetLanguage = LanguageCatalog.all.firstOrNull { it.code == profile.targetLanguage } ?: targetLanguage
                                            selectedMode = profile.translationMode
                                            overlayEnabled = profile.overlayEnabled
                                            engineMode = profile.engineMode
                                            onlineProviderId = profile.onlineProvider
                                            onlineEndpoint = profile.onlineEndpoint
                                            allowOnlineTranslation = profile.allowOnline
                                            autoDetectSource = profile.autoDetectSource
                                            overlayTextScale = profile.overlayTextScale
                                            overlayOpacity = profile.overlayOpacity
                                            bubbleSizeDp = profile.bubbleSizeDp
                                            intervalMs = profile.intervalMs
                                            prefs.edit().putString("source_language", profile.sourceLanguage)
                                                .putString("target_language", profile.targetLanguage)
                                                .putString("translation_mode", profile.translationMode)
                                                .putBoolean("overlay", profile.overlayEnabled)
                                                .putString("engine_mode", profile.engineMode)
                                                .putString("online_provider", profile.onlineProvider)
                                                .putString("online_endpoint", profile.onlineEndpoint)
                                                .putBoolean("allow_online_translation", profile.allowOnline)
                                                .putBoolean("auto_detect_source", profile.autoDetectSource)
                                                .putFloat("overlay_text_scale", profile.overlayTextScale)
                                                .putFloat("overlay_opacity", profile.overlayOpacity)
                                                .putFloat("bubble_size_dp", profile.bubbleSizeDp)
                                                .putLong("interval_ms", profile.intervalMs).apply()
                                            profilePackage = profile.packageName
                                            statusText = "Profile settings applied"
                                        }) { Text("Apply") }
                                        IconButton(onClick = { linguaViewModel.removeProfile(profile.packageName) }) { Icon(Icons.Default.Delete, "Delete profile") }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Surface(Modifier.fillMaxWidth(), color = panel, shape = RoundedCornerShape(20.dp)) {
                            Column(Modifier.padding(16.dp)) {
                                Text("ABOUT", color = textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                                Spacer(Modifier.height(8.dp)); Text("Lingua Screen Translator", color = textPrimary, fontWeight = FontWeight.SemiBold)
                                Text("Version 4.6.0 • Hybrid OCR & translation", color = textSecondary, fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        QuickStartGuide(isPersian = isPersian, panel = panel, primary = textPrimary, secondary = textSecondary)
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
            }
        }
    }

    @Composable
    private fun QuickStartGuide(isPersian: Boolean, panel: Color, primary: Color, secondary: Color) {
        var expanded by remember { mutableStateOf(false) }
        Surface(Modifier.fillMaxWidth(), color = panel, shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (isPersian) "راهنمای شروع سریع" else "QUICK START GUIDE", color = primary, fontWeight = FontWeight.Bold)
                        Text(if (isPersian) "مراحل راه‌اندازی، ترجمه و رفع اشکال" else "Setup, translation and troubleshooting", color = secondary, fontSize = 12.sp)
                    }
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) { if (isPersian) "بستن" else "Hide" } else { if (isPersian) "مشاهده" else "Read" })
                    }
                }
                if (expanded) {
                    val steps = if (isPersian) listOf(
                        "۱) زبان مبدأ و مقصد را در صفحه خانه انتخاب کن. اگر متن زبان مبدأ را نمی‌دانی، تشخیص خودکار را روشن کن.",
                        "۲) برای ترجمه آفلاین، موتور Offline را انتخاب و مدل زبان را دانلود کن؛ دانلود مدل به اینترنت نیاز دارد و فضای ذخیره‌سازی مصرف می‌کند.",
                        "۳) برای ترجمه متن عکس، گزینه ترجمه تصویر را بزن. برای دوربین زنده، مجوز Camera لازم است.",
                        "۴) برای ترجمه روی برنامه‌های دیگر، ابتدا مجوز نمایش روی سایر برنامه‌ها را بده، سپس شروع ضبط صفحه را بزن و درخواست سیستمی Android را تأیید کن.",
                        "۵) حباب شناور را می‌توان جابه‌جا کرد. از منوی آن ترجمه را شروع/متوقف کن یا ناحیه‌ای از صفحه را انتخاب کن.",
                        "۶) حالت Online فقط با روشن‌کردن اجازه ارسال متن فعال می‌شود؛ متن تشخیص‌داده‌شده برای سرویس انتخابی فرستاده می‌شود. برای متن خصوصی از Offline استفاده کن.",
                        "۷) اگر ترجمه انجام نشد: اتصال اینترنت/مدل زبان، یکسان نبودن زبان مبدأ و مقصد، پشتیبانی OCR از خط، و مجوزهای Overlay و Screen Capture را بررسی کن.",
                        "محدودیت‌ها: OCR ممکن است متن کوچک، فونت تزئینی یا پس‌زمینه شلوغ را اشتباه بخواند. لایه ترجمه جایگزینی تقریبی است و رابط برنامه دیگر را تغییر نمی‌دهد. محتوای امن‌شده یا DRM ممکن است قابل ضبط نباشد."
                    ) else listOf(
                        "1) Choose source and target languages on Home. Enable auto-detect if you do not know the source language.",
                        "2) For offline translation, select Offline and download the language model. Model downloads need internet and storage space.",
                        "3) Use Translate image for a picture. Live camera translation requires Camera permission.",
                        "4) To translate over other apps, grant Display over other apps, then start screen capture and approve Android's system prompt.",
                        "5) Move the floating bubble as needed. Its menu can start/stop translation or select a screen region.",
                        "6) Online mode sends recognized text to the selected provider only after you enable online consent. Prefer Offline for private text.",
                        "7) If translation fails, check internet/model availability, distinct source and target languages, OCR script support, and Overlay/Screen Capture permissions.",
                        "Limits: OCR can misread tiny, decorative or low-contrast text. Overlay is an approximation, not an edit to the other app. DRM/secure content may block capture."
                    )
                    steps.forEach { Text(it, color = secondary, fontSize = 12.sp, lineHeight = 18.sp) }
                }
            }
        }
    }

    @Composable
    private fun FeatureTile(modifier: Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, tint: Color) {
        Surface(modifier, color = Color(0xFF151329), shape = RoundedCornerShape(17.dp)) {
            Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(23.dp)); Spacer(Modifier.width(9.dp))
                Column { Text(title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold); Text(subtitle, color = Color(0xFFAAA4C4), fontSize = 10.sp) }
            }
        }
    }

    @Composable
    private fun EmptyState(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
        Surface(Modifier.fillMaxWidth(), color = Color(0xFF151329), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, null, tint = Color(0xFFB78CFF), modifier = Modifier.size(34.dp)); Spacer(Modifier.height(10.dp))
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold); Text(subtitle, color = Color(0xFFAAA4C4), fontSize = 12.sp, textAlign = TextAlign.Center)
            }
        }
    }

    @Composable
    private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium); Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp) }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }

    private fun readHistory(): List<String> {
        val stored = prefs.getString("history", "").orEmpty()
        if (stored.startsWith("v2:")) {
            return stored.removePrefix("v2:").split('\n').filter { it.isNotBlank() }.mapNotNull { encoded ->
                runCatching { String(android.util.Base64.decode(encoded, android.util.Base64.NO_WRAP), Charsets.UTF_8) }.getOrNull()
            }
        }
        // Migrate the original plain-text history format to an encoded format that safely stores newlines.
        return stored.split('\n').filter { it.isNotBlank() }.also { legacy -> if (legacy.isNotEmpty()) saveHistory(legacy) }
    }

    private fun saveHistory(history: List<String>) {
        val encoded = history.joinToString("\n") { android.util.Base64.encodeToString(it.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP) }
        prefs.edit().putString("history", "v2:$encoded").apply()
    }

    private fun copyText(context: Context, text: String) { (context.getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("translation", text)) }
    private fun shareText(context: Context, text: String) { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share translation")) }

    @Composable
    private fun LanguageCard(modifier: Modifier, label: String, selected: Language, expanded: Boolean, onExpand: (Boolean) -> Unit, onSelect: (Language) -> Unit, dark: Boolean) {
        var query by remember { mutableStateOf("") }
        Box(modifier) {
            OutlinedButton(onClick = { query = ""; onExpand(true) }, modifier = Modifier.fillMaxWidth().height(74.dp), shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.outlinedButtonColors(containerColor = if (dark) Color(0xFF211D3D) else Color.White)) {
                Column(horizontalAlignment = Alignment.Start) { Text(label, color = if (dark) Color(0xFF7F92B6) else Color(0xFF66779B), fontSize = 10.sp); Spacer(Modifier.height(3.dp)); Text(selected.nativeName, color = if (dark) Color.White else Color(0xFF17233D), fontWeight = FontWeight.SemiBold, maxLines = 1) }
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { onExpand(false) }, modifier = Modifier.background(if (dark) Color(0xFF211D3D) else Color.White).width(240.dp).heightIn(max = 440.dp)) {
                OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp), singleLine = true, placeholder = { Text("Search language") })
                LanguageCatalog.all.filter { it.name.contains(query, true) || it.nativeName.contains(query, true) || it.code.contains(query, true) }.forEach { language ->
                    DropdownMenuItem(text = { Column { Text(language.nativeName, color = if (dark) Color.White else Color(0xFF17233D)); Text("${language.name} • ${language.code} • ${if (OcrLanguageSupport.isSupported(language.code)) "OCR" else "translation only"}", color = if (dark) Color(0xFF91A0BC) else Color(0xFF65738E), fontSize = 10.sp) } }, onClick = { onSelect(language) })
                }
            }
        }
    }

    @Composable
    private fun TextCard(title: String, text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, accent: Color, dark: Boolean) {
        Surface(Modifier.fillMaxWidth().heightIn(min = 118.dp), shape = RoundedCornerShape(18.dp), color = if (dark) Color(0xFF18243F) else Color.White) {
            Column(Modifier.padding(16.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, tint = accent, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(7.dp)); Text(title, color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold) }; Spacer(Modifier.height(12.dp)); Text(text, color = if (dark) Color(0xFFE9EFFA) else Color(0xFF17233D), fontSize = 16.sp, lineHeight = 23.sp) }
        }
    }
}
