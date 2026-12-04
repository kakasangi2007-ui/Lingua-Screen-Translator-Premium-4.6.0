package com.screentranslator.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/** OCR line plus coordinates in the bitmap submitted to the OCR engine. */
data class OcrOverlayLine(val text: String, val bounds: Rect)

/** On-device OCR fallback for additional scripts. Models are downloaded to app-private storage. */
object TesseractOcrEngine {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var api: TessBaseAPI? = null
    private var loadedLanguage: String? = null

    private fun modelCode(language: String): String? = OcrLanguageSupport.tesseractModelCode(language)

    fun ensureModel(context: Context, language: String, callback: (Boolean, String?) -> Unit) =
        ensureModel(context, language, {}, callback)

    fun ensureModel(
        context: Context,
        language: String,
        onProgress: (Int) -> Unit,
        callback: (Boolean, String?) -> Unit
    ) {
        val code = modelCode(language)
        if (code == null) {
            main.post { callback(false, "No Tesseract OCR model is mapped for $language") }
            return
        }
        worker.execute {
            try {
                val tessRoot = File(context.filesDir, "tesseract")
                val tessData = File(tessRoot, "tessdata")
                if (!tessData.exists() && !tessData.mkdirs()) throw IllegalStateException("Cannot create private OCR model directory")
                val model = File(tessData, "$code.traineddata")
                val digestFile = File(tessData, "$code.traineddata.sha256")
                val existingDigest = if (model.exists()) sha256(model) else null
                val recordedDigest = if (digestFile.exists()) digestFile.readText().trim() else null
                val existingIsValid = model.exists() && model.length() >= 100_000L &&
                    (recordedDigest == null || recordedDigest == existingDigest)
                if (!existingIsValid) {
                    val temporary = File(tessData, "$code.traineddata.part")
                    temporary.delete()
                    val modelUrl = URL("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/$code.traineddata")
                    require(modelUrl.host == "raw.githubusercontent.com" && modelUrl.protocol == "https")
                    val connection = modelUrl.openConnection() as HttpURLConnection
                    var announcedSize = -1L
                    try {
                        connection.connectTimeout = 15_000
                        connection.readTimeout = 60_000
                        connection.instanceFollowRedirects = false
                        if (connection.responseCode !in 200..299) throw IllegalStateException("OCR model server returned HTTP ${connection.responseCode}")
                        announcedSize = connection.contentLengthLong
                        if (announcedSize > 100L * 1024L * 1024L) throw IllegalStateException("OCR model exceeds the 100 MB safety limit")
                        connection.inputStream.use { input -> FileOutputStream(temporary).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            var total = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > 100L * 1024L * 1024L) throw IllegalStateException("OCR model exceeds the 100 MB safety limit")
                                output.write(buffer, 0, count)
                                if (announcedSize > 0) {
                                    val percent = ((total * 100L) / announcedSize).toInt().coerceIn(0, 100)
                                    main.post { onProgress(percent) }
                                }
                            }
                            output.fd.sync()
                        } }
                    } finally { connection.disconnect() }
                    if (temporary.length() < 100_000L || (announcedSize > 0 && temporary.length() != announcedSize)) {
                        temporary.delete()
                        throw IllegalStateException("Downloaded OCR model is incomplete")
                    }
                    if (!model.delete() && model.exists()) throw IllegalStateException("Cannot replace damaged OCR model")
                    if (!temporary.renameTo(model)) {
                        temporary.delete()
                        throw IllegalStateException("Cannot finalize OCR model download")
                    }
                    digestFile.writeText(sha256(model))
                    main.post { onProgress(100) }
                } else if (recordedDigest == null) {
                    // Records a local integrity baseline. This detects later corruption but is not a
                    // publisher signature; the initial download is still trusted via HTTPS.
                    digestFile.writeText(existingDigest.orEmpty())
                }
                main.post { callback(true, null) }
            } catch (error: Throwable) {
                main.post { callback(false, error.localizedMessage ?: "OCR model download failed") }
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun recognize(context: Context, bitmap: Bitmap, language: String, callback: (String?, String?) -> Unit) {
        val code = modelCode(language) ?: run { main.post { callback(null, "Unsupported OCR language") }; return }
        worker.execute {
            try {
                val dataPath = File(context.filesDir, "tesseract").absolutePath
                if (api == null || loadedLanguage != code) {
                    api?.recycle()
                    api = TessBaseAPI()
                    if (api?.init(dataPath, code) != true) {
                        api?.recycle()
                        api = null
                        loadedLanguage = null
                        throw IllegalStateException("Could not initialize $code OCR model")
                    }
                    loadedLanguage = code
                    api?.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
                }
                val active = api ?: throw IllegalStateException("OCR engine is not initialized")
                active.setImage(bitmap)
                val text = active.getUTF8Text()?.trim().orEmpty()
                active.clear()
                main.post { callback(text, null) }
            } catch (error: Throwable) {
                main.post { callback(null, error.localizedMessage ?: "Tesseract OCR failed") }
            }
        }
    }

    /** Returns Tesseract line text with hOCR bounding boxes in source-bitmap coordinates. */
    fun recognizeLines(context: Context, bitmap: Bitmap, language: String, callback: (List<OcrOverlayLine>?, String?) -> Unit) {
        val code = modelCode(language) ?: run { main.post { callback(null, "Unsupported OCR language") }; return }
        worker.execute {
            try {
                val dataPath = File(context.filesDir, "tesseract").absolutePath
                if (api == null || loadedLanguage != code) {
                    api?.recycle()
                    api = TessBaseAPI()
                    if (api?.init(dataPath, code) != true) {
                        api?.recycle(); api = null; loadedLanguage = null
                        throw IllegalStateException("Could not initialize $code OCR model")
                    }
                    loadedLanguage = code
                    api?.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
                }
                val active = api ?: throw IllegalStateException("OCR engine is not initialized")
                active.setImage(bitmap)
                val hocr = active.getHOCRText(0).orEmpty()
                val lines = parseHocrLines(hocr)
                active.clear()
                main.post { callback(lines, null) }
            } catch (error: Throwable) {
                main.post { callback(null, error.localizedMessage ?: "Tesseract line OCR failed") }
            }
        }
    }

    internal fun parseHocrLines(hocr: String): List<OcrOverlayLine> {
        val linePattern = Regex("(?is)<span[^>]*class=[\"'][^\"']*ocr_line[^\"']*[\"'][^>]*title=[\"'][^\"']*bbox\\s+(\\d+)\\s+(\\d+)\\s+(\\d+)\\s+(\\d+)[^\"']*[\"'][^>]*>(.*?)</span>\\s*</span>")
        val tagPattern = Regex("<[^>]+>")
        return linePattern.findAll(hocr).mapNotNull { match ->
            val left = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val top = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            val right = match.groupValues[3].toIntOrNull() ?: return@mapNotNull null
            val bottom = match.groupValues[4].toIntOrNull() ?: return@mapNotNull null
            val text = match.groupValues[5].replace(tagPattern, " ")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'")
                .replace(Regex("\\s+"), " ").trim()
            if (text.isBlank() || right <= left || bottom <= top) null
            else OcrOverlayLine(text, Rect(left, top, right, bottom))
        }.toList()
    }

    fun installedModelLanguages(context: Context): List<String> {
        val dataDir = File(context.filesDir, "tesseract/tessdata")
        return OcrLanguageSupport.downloadableLanguages().filter { language ->
            val code = modelCode(language) ?: return@filter false
            val file = File(dataDir, "$code.traineddata")
            file.isFile && file.length() >= 100_000L
        }.sorted()
    }

    fun modelSizeBytes(context: Context, language: String): Long {
        val code = modelCode(language) ?: return 0L
        return File(context.filesDir, "tesseract/tessdata/$code.traineddata").takeIf { it.isFile }?.length() ?: 0L
    }

    fun deleteModel(context: Context, language: String, callback: (Boolean) -> Unit) {
        val code = modelCode(language) ?: run { main.post { callback(false) }; return }
        worker.execute {
            if (loadedLanguage == code) {
                api?.recycle(); api = null; loadedLanguage = null
            }
            val directory = File(context.filesDir, "tesseract/tessdata")
            val model = File(directory, "$code.traineddata")
            val digest = File(directory, "$code.traineddata.sha256")
            val part = File(directory, "$code.traineddata.part")
            val success = (!model.exists() || model.delete()) && (!digest.exists() || digest.delete()) && (!part.exists() || part.delete())
            main.post { callback(success) }
        }
    }

    fun close() {
        worker.execute {
            api?.recycle()
            api = null
            loadedLanguage = null
        }
    }
}
