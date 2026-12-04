package com.screentranslator.app

import android.os.Bundle
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean

/** Live, on-device camera OCR + translation. Frames are processed with KEEP_ONLY_LATEST. */
@OptIn(ExperimentalGetImage::class)
class LiveCameraActivity : ComponentActivity() {
    private var cameraProvider: ProcessCameraProvider? = null
    private var analysisExecutor: ExecutorService? = null
    private var recognizer: TextRecognizer? = null
    private var translator: Translator? = null
    private val isBound = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = intent.getStringExtra(EXTRA_SOURCE) ?: "en"
        val target = intent.getStringExtra(EXTRA_TARGET) ?: "fa"
        setContent {
            var recognized by remember { mutableStateOf("") }
            var translated by remember { mutableStateOf("") }
            var status by remember { mutableStateOf("Preparing on-device translation model…") }
            var previewView by remember { mutableStateOf<PreviewView?>(null) }
            var modelReady by remember { mutableStateOf(false) }

            LaunchedEffect(source, target) {
                if (source == target) {
                    status = "Choose different source and target languages before starting live translation."
                } else if (OcrLanguageSupport.requiresDownloadableModel(source) || !OcrLanguageSupport.isSupported(source)) {
                    status = "Live camera OCR is not available for this OCR script in the current build. Use image translation instead."
                } else {
                    translator = Translation.getClient(
                        TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build()
                    )
                    translator?.downloadModelIfNeeded()
                        ?.addOnSuccessListener { modelReady = true; status = "Camera ready • processing stays on this device" }
                        ?.addOnFailureListener { status = "Offline translation model unavailable: ${it.localizedMessage}" }
                    recognizer = createRecognizer(source)
                }
            }

            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Live camera translation", style = MaterialTheme.typography.headlineSmall)
                        Text(status, style = MaterialTheme.typography.bodySmall)
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().height(360.dp),
                            factory = { ctx ->
                                PreviewView(ctx).also { view ->
                                    view.scaleType = PreviewView.ScaleType.FILL_CENTER
                                    previewView = view
                                }
                            },
                            update = { view ->
                                if (modelReady && !isBound.get()) bindCamera(view, source,
                                    onText = { recognized = it },
                                    onTranslation = { translated = it },
                                    onStatus = { status = it })
                            }
                        )
                        Text("Recognized text", style = MaterialTheme.typography.titleMedium)
                        Text(recognized.ifBlank { "Point the camera at readable text." })
                        Text("Translation", style = MaterialTheme.typography.titleMedium)
                        Text(translated.ifBlank { "Translation appears here." })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { setResult(RESULT_OK, intent.putExtra(EXTRA_TEXT, recognized).putExtra(EXTRA_TRANSLATED, translated)); finish() }, enabled = recognized.isNotBlank()) { Text("Use result") }
                            Button(onClick = { finish() }) { Text("Close") }
                        }
                    }
                }
            }
        }
    }

    private fun createRecognizer(language: String): TextRecognizer = when (language) {
        "zh" -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        "hi", "mr" -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        "ja" -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        "ko" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private fun bindCamera(
        previewView: PreviewView,
        source: String,
        onText: (String) -> Unit,
        onTranslation: (String) -> Unit,
        onStatus: (String) -> Unit
    ) {
        if (!isBound.compareAndSet(false, true)) return
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(1280, 720))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                val cameraAnalysisExecutor = Executors.newSingleThreadExecutor()
                analysisExecutor = cameraAnalysisExecutor
                var lastTextFingerprint = ""
                var lastAnalyzedAt = 0L
                analysis.setAnalyzer(cameraAnalysisExecutor) { proxy ->
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastAnalyzedAt < 450L) { proxy.close(); return@setAnalyzer }
                    lastAnalyzedAt = now
                    val mediaImage = proxy.image
                    if (mediaImage == null) { proxy.close(); return@setAnalyzer }
                    val input = InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees)
                    recognizer?.process(input)
                        ?.addOnSuccessListener { result ->
                            val text = result.text.trim()
                            if (text.isNotBlank()) {
                                val fingerprint = ScreenTextFingerprint.of(text)
                                if (fingerprint != lastTextFingerprint) {
                                    lastTextFingerprint = fingerprint
                                    runOnUiThread { onText(text) }
                                    translator?.translate(text)
                                        ?.addOnSuccessListener { output -> runOnUiThread { onTranslation(output); onStatus("Live OCR and on-device translation active") } }
                                        ?.addOnFailureListener { error ->
                                            runCatching { analysisExecutor?.execute { lastTextFingerprint = "" } }
                                            runOnUiThread { onStatus("Translation failed: ${error.localizedMessage}") }
                                        }
                                }
                            }
                        }
                        ?.addOnFailureListener { error ->
                            runCatching { analysisExecutor?.execute { lastTextFingerprint = "" } }
                            runOnUiThread { onStatus("Camera OCR failed: ${error.localizedMessage}") }
                        }
                        ?.addOnCompleteListener { proxy.close() }
                        ?: proxy.close()
                }
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                onStatus("Live camera started • on-device processing")
            } catch (error: Throwable) {
                isBound.set(false)
                onStatus("Could not start camera: ${error.localizedMessage}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onDestroy() {
        runCatching { cameraProvider?.unbindAll() }
        analysisExecutor?.shutdownNow()
        recognizer?.close()
        translator?.close()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SOURCE = "camera_source"
        const val EXTRA_TARGET = "camera_target"
        const val EXTRA_TEXT = "camera_text"
        const val EXTRA_TRANSLATED = "camera_translated"
    }
}
