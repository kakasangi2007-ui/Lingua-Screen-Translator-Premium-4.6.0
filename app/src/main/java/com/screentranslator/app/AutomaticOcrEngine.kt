package com.screentranslator.app

import android.content.Context
import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import android.graphics.Rect
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Multi-script OCR arbitration. Recognizers are tried sequentially to avoid creating five
 * simultaneous ML Kit pipelines for every screen frame. Tesseract is used only when the
 * best ML Kit result does not confidently match its expected script.
 */
object AutomaticOcrEngine {
    data class Result(val text: String, val lines: List<OcrOverlayLine>?, val scriptScore: Double)

    private data class Candidate(val script: String, val create: () -> TextRecognizer)

    private val candidates = listOf(
        Candidate("latin") { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) },
        Candidate("chinese") { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) },
        Candidate("japanese") { TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()) },
        Candidate("korean") { TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build()) },
        Candidate("devanagari") { TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build()) }
    )

    fun recognize(context: Context, bitmap: Bitmap, callback: (Result?, String?) -> Unit) {
        val image = InputImage.fromBitmap(bitmap, 0)
        var best = Result("", null, 0.0)

        fun tryTesseract(index: Int) {
            val languages = TesseractOcrEngine.installedModelLanguages(context)
            if (index >= languages.size || best.scriptScore >= 0.85) {
                if (best.text.isBlank()) callback(null, "No text recognized by installed OCR models")
                else callback(best, null)
                return
            }
            val language = languages[index]
            TesseractOcrEngine.recognizeLines(context, bitmap, language) { lines, error ->
                val text = lines.orEmpty().joinToString("\n") { it.text }
                if (error == null && text.isNotBlank()) {
                    val script = when (language) {
                        "fa", "ar", "ur" -> "arabic"
                        "ru", "uk", "be", "bg" -> "cyrillic"
                        "he" -> "hebrew"
                        "el" -> "greek"
                        "bn" -> "bengali"
                        "th" -> "thai"
                        "ka" -> "georgian"
                        "gu" -> "gujarati"
                        "pa" -> "gurmukhi"
                        "kn" -> "kannada"
                        "ml" -> "malayalam"
                        "ta" -> "tamil"
                        "te" -> "telugu"
                        else -> "latin"
                    }
                    val score = OcrScriptDetector.score(script, text)
                    if (score > best.scriptScore || (score == best.scriptScore && text.length > best.text.length)) {
                        best = Result(text, lines, score)
                    }
                }
                tryTesseract(index + 1)
            }
        }

        fun tryCandidate(index: Int) {
            if (index >= candidates.size || best.scriptScore >= 0.88) {
                if (best.scriptScore < 0.75) tryTesseract(0)
                else if (best.text.isBlank()) callback(null, "No text recognized by installed OCR models")
                else callback(best, null)
                return
            }
            val candidate = candidates[index]
            val recognizer = candidate.create()
            recognizer.process(image)
                .addOnSuccessListener { recognized ->
                    val score = OcrScriptDetector.score(candidate.script, recognized.text)
                    if (score > best.scriptScore || (score == best.scriptScore && recognized.text.length > best.text.length)) {
                        best = Result(recognized.text, recognized.textBlocks.flatMap { block -> block.lines.mapNotNull { line -> line.boundingBox?.let { OcrOverlayLine(line.text, Rect(it)) } } }, score)
                    }
                }
                .addOnFailureListener { /* A script-specific recognizer may not support this frame. */ }
                .addOnCompleteListener {
                    runCatching { recognizer.close() }
                    tryCandidate(index + 1)
                }
        }

        tryCandidate(0)
    }
}
