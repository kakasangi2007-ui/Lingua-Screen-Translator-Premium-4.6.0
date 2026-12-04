
package com.screentranslator.app

import android.app.*
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.DisplayMetrics
import android.view.*
import android.widget.TextView
import android.widget.LinearLayout
import android.widget.PopupWindow
import androidx.core.app.NotificationCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions

class ScreenTranslationService : Service() {

    companion object {
        const val RESULT_ACTION = "com.screentranslator.RESULT"
        const val STATUS_ACTION = "com.screentranslator.STATUS"
        const val ACTION_STOP = "com.screentranslator.STOP"
        const val ACTION_DOWNLOAD = "com.screentranslator.DOWNLOAD"
        const val ACTION_UPDATE_SETTINGS = "com.screentranslator.UPDATE_SETTINGS"
        const val EXTRA_AUTO_APP_PROFILES = "autoAppProfiles"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "data"
        const val EXTRA_SOURCE = "source"
        const val EXTRA_TARGET = "target"
        const val EXTRA_SOURCE_LANGUAGE = "sourceLanguage"
        const val EXTRA_TARGET_LANGUAGE = "targetLanguage"
        const val EXTRA_INTERVAL_MS = "intervalMs"
        const val EXTRA_OVERLAY = "overlay"
        const val EXTRA_ENGINE_MODE = "engineMode"
        const val EXTRA_ONLINE_ENDPOINT = "onlineEndpoint"
        const val EXTRA_ONLINE_API_KEY = "onlineApiKey"
        const val EXTRA_OVERLAY_TEXT_SCALE = "overlayTextScale"
        const val EXTRA_OVERLAY_OPACITY = "overlayOpacity"
        const val EXTRA_BUBBLE_SIZE_DP = "bubbleSizeDp"
        const val EXTRA_TRANSLATION_MODE = "translationMode"
        const val EXTRA_AUTO_DETECT = "autoDetectSource"
        const val EXTRA_PROVIDER_ID = "providerId"
        const val EXTRA_ALLOW_ONLINE = "allowOnline"
        private const val CHANNEL_ID = "screen_translation"
        private const val NOTIFICATION_ID = 1001
        @Volatile var running: Boolean = false
            private set
    }

    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var translator: Translator? = null
    private val offlineTranslatorPool = mutableMapOf<String, Translator>()
    private var engineMode: TranslationRoutingPolicy.Mode = TranslationRoutingPolicy.Mode.AUTO
    private var onlineEndpoint: String = ""
    private var onlineApiKey: String = ""
    private var sourceLanguageCode: String = TranslateLanguage.ENGLISH
    private var configuredSourceLanguageCode: String = TranslateLanguage.ENGLISH
    private var targetLanguageCode: String = TranslateLanguage.PERSIAN
    private var translatorSourceLanguageCode: String = TranslateLanguage.ENGLISH
    private var overlayTextScale = 1f
    private var overlayOpacity = 0.92f
    private var bubbleSizeDp = 58f
    private var translationMode = "smart"
    private var autoDetectSource = false
    private var onlineProviderId = "libretranslate"
    private var allowOnlineTranslation = false
    private var autoAppProfilesEnabled = false
    @Volatile private var lastProfilePackage: String? = null
    private var profilePollRunnable: Runnable? = null
    private val profileExecutor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "lingua-profile-worker") }
    private val profileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var recognizer: TextRecognizer =
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private var overlayBubble: TextView? = null
    private var quickMenu: PopupWindow? = null
    private var selectionOverlay: View? = null
    private var captureRegion: Rect? = null
    private val lineOverlays = mutableListOf<TextView>()

    private var overlayGeneration = 0
    private var captureWidth = 1
    private var captureHeight = 1
    private var displayWidth = 1
    private var displayHeight = 1
    private var displayListener: DisplayManager.DisplayListener? = null

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var processing = false
    private val frameExecutor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "lingua-frame-worker").apply { priority = Thread.NORM_PRIORITY - 1 } }
    // Invalidates asynchronous OCR/translation callbacks from a previous capture session.
    private var captureSessionGeneration = 0
    private var lastSourceFingerprint: String? = null
    private var lastLineOverlayFingerprint: String? = null
    // Fingerprint of sampled original-frame pixels; avoids repeating OCR on unchanged screens.
    private var lastCapturedFrameFingerprint: String? = null
    private var captureRunnable: Runnable? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        if (intent?.action == ACTION_STOP) {
            publishStatus("Screen capture stopped")
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_UPDATE_SETTINGS) {
            val oldSource = sourceLanguageCode
            val oldTarget = targetLanguageCode
            val oldMode = engineMode
            sourceLanguageCode = intent.getStringExtra(EXTRA_SOURCE) ?: sourceLanguageCode
            configuredSourceLanguageCode = sourceLanguageCode
            targetLanguageCode = intent.getStringExtra(EXTRA_TARGET) ?: targetLanguageCode
            engineMode = runCatching { TranslationRoutingPolicy.Mode.valueOf(intent.getStringExtra(EXTRA_ENGINE_MODE)?.uppercase() ?: engineMode.name) }.getOrDefault(engineMode)
            onlineEndpoint = intent.getStringExtra(EXTRA_ONLINE_ENDPOINT).orEmpty()
            onlineApiKey = intent.getStringExtra(EXTRA_ONLINE_API_KEY).orEmpty()
            onlineProviderId = intent.getStringExtra(EXTRA_PROVIDER_ID) ?: onlineProviderId
            allowOnlineTranslation = intent.getBooleanExtra(EXTRA_ALLOW_ONLINE, allowOnlineTranslation)
            autoDetectSource = intent.getBooleanExtra(EXTRA_AUTO_DETECT, autoDetectSource)
            autoAppProfilesEnabled = intent.getBooleanExtra(EXTRA_AUTO_APP_PROFILES, autoAppProfilesEnabled)
            overlayTextScale = intent.getFloatExtra(EXTRA_OVERLAY_TEXT_SCALE, overlayTextScale).coerceIn(0.75f, 1.5f)
            overlayOpacity = intent.getFloatExtra(EXTRA_OVERLAY_OPACITY, overlayOpacity).coerceIn(0.35f, 1f)
            bubbleSizeDp = intent.getFloatExtra(EXTRA_BUBBLE_SIZE_DP, bubbleSizeDp).coerceIn(46f, 76f)
            translationMode = intent.getStringExtra(EXTRA_TRANSLATION_MODE) ?: translationMode
            val interval = intent.getLongExtra(EXTRA_INTERVAL_MS, 1500L).coerceIn(500L, 5000L)
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
            if (oldSource != sourceLanguageCode || oldTarget != targetLanguageCode || oldMode != engineMode) {
                captureSessionGeneration++
                processing = false
                lastSourceFingerprint = null
                lastLineOverlayFingerprint = null
                lastCapturedFrameFingerprint = null
                captureRunnable?.let { handler.removeCallbacks(it) }
                captureRunnable = null
                virtualDisplay?.release(); virtualDisplay = null
                imageReader?.close(); imageReader = null
                offlineTranslatorPool.values.forEach { runCatching { it.close() } }
                offlineTranslatorPool.clear(); translator = null
                startCapture(sourceLanguageCode, targetLanguageCode, interval)
            } else {
                captureRunnable?.let { handler.removeCallbacks(it) }
                captureRunnable = null
                val projectionActive = projection != null
                if (projectionActive) {
                    val runnable = object : Runnable {
                        override fun run() {
                            if (projection == null) return
                            if (!processing) processFrame()
                            handler.postDelayed(this, interval)
                        }
                    }
                    captureRunnable = runnable
                    handler.post(runnable)
                }
                hideOverlay()
                if (intent.getBooleanExtra(EXTRA_OVERLAY, overlayBubble != null)) showOverlay()
            }
            scheduleProfileMonitor()
            publishStatus("Settings updated")
            return START_STICKY
        }

        running = true
        createChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0

        val data = if (intent?.hasExtra(EXTRA_DATA) == true) {
            if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_DATA)
            }
        } else {
            null
        }

        val source = intent?.getStringExtra(EXTRA_SOURCE)
            ?: TranslateLanguage.ENGLISH

        val target = intent?.getStringExtra(EXTRA_TARGET)
            ?: TranslateLanguage.PERSIAN

        engineMode = runCatching { TranslationRoutingPolicy.Mode.valueOf(intent?.getStringExtra(EXTRA_ENGINE_MODE)?.uppercase() ?: "AUTO") }.getOrDefault(TranslationRoutingPolicy.Mode.AUTO)
        onlineEndpoint = intent?.getStringExtra(EXTRA_ONLINE_ENDPOINT).orEmpty()
        onlineApiKey = intent?.getStringExtra(EXTRA_ONLINE_API_KEY).orEmpty()
        overlayTextScale = intent?.getFloatExtra(EXTRA_OVERLAY_TEXT_SCALE, 1f)?.coerceIn(0.75f, 1.5f) ?: 1f
        overlayOpacity = intent?.getFloatExtra(EXTRA_OVERLAY_OPACITY, 0.92f)?.coerceIn(0.35f, 1f) ?: 0.92f
        bubbleSizeDp = intent?.getFloatExtra(EXTRA_BUBBLE_SIZE_DP, 58f)?.coerceIn(46f, 76f) ?: 58f
        translationMode = intent?.getStringExtra(EXTRA_TRANSLATION_MODE) ?: "smart"
        autoDetectSource = intent?.getBooleanExtra(EXTRA_AUTO_DETECT, false) ?: false
        onlineProviderId = intent?.getStringExtra(EXTRA_PROVIDER_ID) ?: "libretranslate"
        allowOnlineTranslation = intent?.getBooleanExtra(EXTRA_ALLOW_ONLINE, false) ?: false
        autoAppProfilesEnabled = intent?.getBooleanExtra(EXTRA_AUTO_APP_PROFILES, false) ?: false
        // Refresh the foreground notification after the selected processing mode is known.
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())

        val interval = intent?.getLongExtra(
            EXTRA_INTERVAL_MS,
            1500L
        )?.coerceIn(500L, 5000L) ?: 1500L

        if (data == null || resultCode == 0) {
            publishStatus("Missing MediaProjection permission")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        stopExistingCapture()

        val manager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        projection = manager.getMediaProjection(resultCode, data)

        projectionCallback = object : MediaProjection.Callback() {
            override fun onStop() {
                projection = null
                publishStatus("Screen capture stopped")
                stopSelf()
            }
        }
        projection?.registerCallback(projectionCallback!!, handler)

        if (intent?.getBooleanExtra(EXTRA_OVERLAY, false) == true) {
            showOverlay()
        }

        sourceLanguageCode = source
        configuredSourceLanguageCode = source
        targetLanguageCode = target
        startCapture(source, target, interval)
        scheduleProfileMonitor()

        return START_NOT_STICKY
    }

    private fun startCapture(
        source: String,
        target: String,
        intervalMs: Long
    ) {

        publishStatus("Preparing models...")

        val metrics = DisplayMetrics()
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)

        // Preserve the display aspect ratio when limiting capture resolution.
        val captureSize = CaptureResolutionPolicy.fit(metrics.widthPixels, metrics.heightPixels)
        val width = captureSize.width
        val height = captureSize.height

        captureWidth = width
        captureHeight = height
        displayWidth = metrics.widthPixels
        displayHeight = metrics.heightPixels
        registerDisplayListener()

        recognizer.close()

        recognizer = createRecognizer(source)

        imageReader = ImageReader.newInstance(
            width,
            height,
            PixelFormat.RGBA_8888,
            2
        )

        virtualDisplay = projection?.createVirtualDisplay(
            "ScreenTranslator",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader!!.surface,
            null,
            handler
        )

        offlineTranslatorPool.values.forEach { runCatching { it.close() } }
        offlineTranslatorPool.clear()
        translatorSourceLanguageCode = source
        translator = if (engineMode == TranslationRoutingPolicy.Mode.ONLINE) null else Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build()
        ).also { offlineTranslatorPool["$source->$target"] = it }

        captureRunnable?.let { handler.removeCallbacks(it) }
        val runnable = object : Runnable {
            override fun run() {
                if (projection == null) return
                if (!processing) processFrame()
                handler.postDelayed(this, intervalMs)
            }
        }
        captureRunnable = runnable
        val beginCapture: () -> Unit = {
            val validOnlineEndpoint = allowOnlineTranslation && TranslationRoutingPolicy.isValidProvider(onlineProviderId, onlineEndpoint)
            when {
                engineMode == TranslationRoutingPolicy.Mode.ONLINE -> {
                    if (!validOnlineEndpoint) {
                        publishStatus("Online mode needs a valid provider configuration")
                        stopSelf()
                    } else {
                        publishStatus("Capture running; recognized text will be sent to $onlineProviderId")
                        handler.post(runnable)
                    }
                }
                engineMode == TranslationRoutingPolicy.Mode.AUTO && validOnlineEndpoint -> {
                    // Do not block a working online engine while the offline fallback model downloads.
                    publishStatus("Capture running; Smart mode is using the configured online endpoint while offline fallback prepares")
                    translator?.downloadModelIfNeeded()?.addOnFailureListener {
                        publishStatus("Online translation remains available; offline fallback model could not be prepared")
                    }
                    handler.post(runnable)
                }
                else -> {
                    translator?.downloadModelIfNeeded()
                        ?.addOnSuccessListener {
                            if (projection != null) {
                                publishStatus("Capture running offline")
                                handler.post(runnable)
                            }
                        }
                        ?.addOnFailureListener {
                            publishStatus("Offline model download failed")
                            captureRunnable?.let { handler.removeCallbacks(it) }
                            captureRunnable = null
                            stopSelf()
                        } ?: run {
                            publishStatus("Offline translator is unavailable")
                            stopSelf()
                        }
                }
            }
        }
        if (OcrLanguageSupport.requiresDownloadableModel(source) && !autoDetectSource) {
            publishStatus("Downloading on-device OCR model for $source…")
            TesseractOcrEngine.ensureModel(this, source) { ready, error ->
                if (ready && projection != null) beginCapture()
                else {
                    publishStatus("OCR model unavailable: ${error ?: "unknown error"}")
                    stopSelf()
                }
            }
        } else beginCapture()
    }

    private fun hasUsageStatsAccess(): Boolean = runCatching {
        val appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName) == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    private fun scheduleProfileMonitor() {
        profilePollRunnable?.let { handler.removeCallbacks(it) }
        profilePollRunnable = null
        lastProfilePackage = null
        if (!autoAppProfilesEnabled || !hasUsageStatsAccess() || projection == null) return
        val runnable = object : Runnable {
            override fun run() {
                if (projection == null || !autoAppProfilesEnabled) return
                profileExecutor.execute {
                    val foregroundPackage = findForegroundPackage()
                    if (!foregroundPackage.isNullOrBlank() && foregroundPackage != lastProfilePackage) {
                        lastProfilePackage = foregroundPackage
                        profileScope.launch {
                            val profile = runCatching { LinguaDatabase.get(this@ScreenTranslationService).appProfileDao().find(foregroundPackage) }.getOrNull()
                            handler.post { applyAppProfile(foregroundPackage, profile) }
                        }
                    }
                }
                handler.postDelayed(this, 3000L)
            }
        }
        profilePollRunnable = runnable
        handler.post(runnable)
    }

    private fun findForegroundPackage(): String? = runCatching {
        val manager = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = manager.queryEvents(now - 15_000L, now)
        val event = UsageEvents.Event()
        var latest: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val resumed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                @Suppress("DEPRECATION")
                event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
            }
            if (resumed && event.packageName != packageName) latest = event.packageName
        }
        latest
    }.getOrNull()

    private fun applyAppProfile(packageName: String, profile: AppProfileEntity?) {
        if (projection == null) return
        val prefs = getSharedPreferences("screen_translator", MODE_PRIVATE)
        val newSource = profile?.sourceLanguage ?: prefs.getString("source_language", TranslateLanguage.ENGLISH) ?: TranslateLanguage.ENGLISH
        val newTarget = profile?.targetLanguage ?: prefs.getString("target_language", TranslateLanguage.PERSIAN) ?: TranslateLanguage.PERSIAN
        val newMode = profile?.translationMode ?: prefs.getString("translation_mode", "smart") ?: "smart"
        val newOverlay = profile?.overlayEnabled ?: prefs.getBoolean("overlay", false)
        val oldAutoDetect = autoDetectSource
        val newInterval = profile?.intervalMs ?: when (newMode) { "gaming" -> 900L; "reading" -> 3000L; "saver" -> 5000L; "quality" -> 750L; else -> 1500L }
        val newEngineMode = profile?.engineMode?.let { runCatching { TranslationRoutingPolicy.Mode.valueOf(it.uppercase()) }.getOrNull() }
            ?: engineMode
        val newProvider = profile?.onlineProvider ?: onlineProviderId
        val newEndpoint = profile?.onlineEndpoint ?: onlineEndpoint
        val newAllowOnline = profile?.allowOnline ?: allowOnlineTranslation
        val newAutoDetect = profile?.autoDetectSource ?: autoDetectSource
        overlayTextScale = profile?.overlayTextScale ?: overlayTextScale
        overlayOpacity = profile?.overlayOpacity ?: overlayOpacity
        bubbleSizeDp = profile?.bubbleSizeDp ?: bubbleSizeDp
        engineMode = newEngineMode
        onlineProviderId = newProvider
        onlineEndpoint = newEndpoint
        allowOnlineTranslation = newAllowOnline
        autoDetectSource = newAutoDetect
        val restart = newSource != configuredSourceLanguageCode || newTarget != targetLanguageCode || newAutoDetect != oldAutoDetect
        configuredSourceLanguageCode = newSource
        sourceLanguageCode = newSource
        targetLanguageCode = newTarget
        translationMode = newMode
        if (restart) {
            captureSessionGeneration++
            processing = false
            lastSourceFingerprint = null
            lastLineOverlayFingerprint = null
            lastCapturedFrameFingerprint = null
            TranslationRouter.cancelGroup("screen:")
            TranslationRouter.cancelGroup("overlay:")
            captureRunnable?.let { handler.removeCallbacks(it) }
            captureRunnable = null
            virtualDisplay?.release(); virtualDisplay = null
            imageReader?.close(); imageReader = null
            offlineTranslatorPool.values.forEach { runCatching { it.close() } }
            offlineTranslatorPool.clear(); translator = null
            startCapture(newSource, newTarget, newInterval)
        } else {
            captureRunnable?.let { handler.removeCallbacks(it) }
            val runnable = object : Runnable {
                override fun run() {
                    if (projection == null) return
                    if (!processing) processFrame()
                    handler.postDelayed(this, newInterval)
                }
            }
            captureRunnable = runnable
            handler.post(runnable)
        }
        hideOverlay()
        if (newOverlay) showOverlay()
        publishStatus(if (profile == null) "Restored default translation settings for $packageName" else "Applied translation profile for $packageName")
    }

    private fun registerDisplayListener() {
        if (displayListener != null) return
        val manager = getSystemService(DISPLAY_SERVICE) as DisplayManager
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == android.view.Display.DEFAULT_DISPLAY) {
                    handler.postDelayed({ recreateCaptureForDisplayChange() }, 250L)
                }
            }
        }
        displayListener = listener
        manager.registerDisplayListener(listener, handler)
    }

    private fun recreateCaptureForDisplayChange() {
        val activeProjection = projection ?: return
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        if (metrics.widthPixels == displayWidth && metrics.heightPixels == displayHeight) return

        captureSessionGeneration++
        processing = false
        lastSourceFingerprint = null
        lastLineOverlayFingerprint = null
        lastCapturedFrameFingerprint = null
        clearLineOverlays()
        removeSelectionOverlay()
        captureRegion = null

        displayWidth = metrics.widthPixels
        displayHeight = metrics.heightPixels
        val size = CaptureResolutionPolicy.fit(displayWidth, displayHeight)
        captureWidth = size.width
        captureHeight = size.height
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
        virtualDisplay = activeProjection.createVirtualDisplay(
            "ScreenTranslator", captureWidth, captureHeight, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader!!.surface, null, handler
        )
        publishStatus("Display changed; screen capture was resized and recalibrated")
    }

    private fun processFrame(activeTranslator: Translator? = translator) {
        if (processing) return
        val frameGeneration = captureSessionGeneration
        val image = imageReader?.acquireLatestImage() ?: return
        processing = true
        val selected = captureRegion?.let { Rect(it) }
        val frameWidth = displayWidth
        val frameHeight = displayHeight

        // Copying pixels, cropping and hashing are deliberately kept off the main thread.
        frameExecutor.execute {
            var frameBitmap: Bitmap? = null
            var fingerprint: String? = null
            var failure: Throwable? = null
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val packedWidth = plane.rowStride / plane.pixelStride
                val temp = Bitmap.createBitmap(packedWidth, image.height, Bitmap.Config.ARGB_8888)
                buffer.rewind()
                temp.copyPixelsFromBuffer(buffer)
                val cropped = if (image.width == temp.width && image.height == temp.height) temp
                    else Bitmap.createBitmap(temp, 0, 0, image.width, image.height).also { temp.recycle() }
                frameBitmap = if (selected != null) {
                    val left = (selected.left.toFloat() * cropped.width / frameWidth).toInt().coerceIn(0, cropped.width - 1)
                    val top = (selected.top.toFloat() * cropped.height / frameHeight).toInt().coerceIn(0, cropped.height - 1)
                    val right = (selected.right.toFloat() * cropped.width / frameWidth).toInt().coerceIn(left + 1, cropped.width)
                    val bottom = (selected.bottom.toFloat() * cropped.height / frameHeight).toInt().coerceIn(top + 1, cropped.height)
                    Bitmap.createBitmap(cropped, left, top, right - left, bottom - top).also { regionBitmap ->
                        if (regionBitmap !== cropped) cropped.recycle()
                    }
                } else cropped
                fingerprint = fingerprintFrame(frameBitmap!!, selected)
            } catch (error: Throwable) {
                failure = error
            } finally {
                image.close()
            }
            handler.post {
                if (frameGeneration != captureSessionGeneration) {
                    frameBitmap?.recycle()
                    processing = false
                    return@post
                }
                if (failure != null || frameBitmap == null) {
                    frameBitmap?.recycle()
                    lastCapturedFrameFingerprint = null
                    publishStatus("Frame processing failed: ${failure?.localizedMessage ?: "unknown error"}")
                    processing = false
                    return@post
                }
                if (fingerprint != null && fingerprint == lastCapturedFrameFingerprint) {
                    frameBitmap?.recycle()
                    processing = false
                    return@post
                }
                if (fingerprint != null) lastCapturedFrameFingerprint = fingerprint
                runOcrOnFrame(frameBitmap!!, activeTranslator, frameGeneration, selected)
            }
        }
    }

    private fun createRecognizer(language: String): TextRecognizer = when (language) {
        TranslateLanguage.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        TranslateLanguage.HINDI, TranslateLanguage.MARATHI -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        TranslateLanguage.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        TranslateLanguage.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private fun runOcrOnFrame(
        frameBitmap: Bitmap,
        activeTranslator: Translator?,
        frameGeneration: Int,
        selectedRegion: Rect?
    ) {
        if (autoDetectSource) {
            AutomaticOcrEngine.recognize(this, frameBitmap) { result, error ->
                frameBitmap.recycle()
                if (frameGeneration != captureSessionGeneration) return@recognize
                if (result == null) {
                    lastCapturedFrameFingerprint = null
                    publishStatus("Automatic OCR failed: ${error ?: "no text recognized"}")
                    processing = false
                } else processRecognizedText(result.text, activeTranslator, frameGeneration, result.lines, selectedRegion)
            }
            return
        }
        if (OcrLanguageSupport.requiresDownloadableModel(configuredSourceLanguageCode)) {
            TesseractOcrEngine.recognizeLines(this, frameBitmap, configuredSourceLanguageCode) { lines, error ->
                frameBitmap.recycle()
                if (frameGeneration != captureSessionGeneration) return@recognizeLines
                if (error != null) {
                    lastCapturedFrameFingerprint = null
                    publishStatus("OCR failed: $error")
                    processing = false
                } else {
                    val safeLines = lines.orEmpty()
                    processRecognizedText(safeLines.joinToString("\n") { it.text }, activeTranslator, frameGeneration, safeLines, selectedRegion)
                }
            }
        } else {
            recognizer.process(InputImage.fromBitmap(frameBitmap, 0))
                .addOnSuccessListener { result ->
                    frameBitmap.recycle()
                    if (frameGeneration != captureSessionGeneration) return@addOnSuccessListener
                    processRecognizedText(result.text, activeTranslator, frameGeneration,
                        result.textBlocks.flatMap { block -> block.lines.mapNotNull { line -> line.boundingBox?.let { OcrOverlayLine(line.text, Rect(it)) } } }, selectedRegion)
                }
                .addOnFailureListener { error ->
                    frameBitmap.recycle()
                    if (frameGeneration != captureSessionGeneration) return@addOnFailureListener
                    lastCapturedFrameFingerprint = null
                    publishStatus("OCR failed: ${error.localizedMessage ?: "unknown error"}")
                    processing = false
                }
        }
    }

    private fun fingerprintFrame(bitmap: Bitmap, region: Rect?): String? = runCatching {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        digest.update("${bitmap.width}x${bitmap.height}:${region?.flattenToString().orEmpty()}".toByteArray())
        // Sample the original frame on a regular grid rather than shrinking it to 128x128;
        // row-wise reads avoid one JNI call per sampled pixel.
        val step = if (bitmap.width.toLong() * bitmap.height > 2_000_000L) 3 else 2
        val row = IntArray(bitmap.width)
        var y = 0
        while (y < bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            var x = 0
            while (x < bitmap.width) {
                val color = row[x]
                digest.update(((color shr 16) and 0xff).toByte())
                digest.update(((color shr 8) and 0xff).toByte())
                digest.update((color and 0xff).toByte())
                x += step
            }
            y += step
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun fingerprintLines(lines: List<OcrOverlayLine>, region: Rect?): String =
        ScreenTextFingerprint.of(buildString {
            append(region?.flattenToString().orEmpty())
            lines.forEach { line ->
                append('|').append(line.text)
                val box = line.bounds
                append('@').append(box.left).append(',').append(box.top)
                    .append(',').append(box.right).append(',').append(box.bottom)
            }
        })

    private fun processRecognizedText(
        sourceTextRaw: String,
        activeTranslator: Translator?,
        frameGeneration: Int = captureSessionGeneration,
        recognizedLines: List<OcrOverlayLine>? = null,
        selectedRegion: Rect? = captureRegion
    ) {
        val sourceText = sourceTextRaw.trim()
        if (sourceText.isEmpty()) {
            clearLineOverlays()
            processing = false
            return
        }
        val continueWithLanguage: (String) -> Unit = { detectedSource ->
            if (frameGeneration == captureSessionGeneration) {
                val chosen = detectedSource.takeIf { it != "und" && it != targetLanguageCode && LanguageCatalog.all.any { lang -> lang.code == it } }
                    ?: configuredSourceLanguageCode
                ensureTranslatorForSource(chosen, frameGeneration) { resolvedTranslator ->
                    if (frameGeneration != captureSessionGeneration) return@ensureTranslatorForSource
                    if (recognizedLines != null && overlayBubble != null) {
                        val lineFingerprint = fingerprintLines(recognizedLines, selectedRegion)
                        if (lineFingerprint != lastLineOverlayFingerprint) {
                            lastLineOverlayFingerprint = lineFingerprint
                            showLineTranslations(recognizedLines, selectedRegion, chosen, resolvedTranslator)
                        }
                    }
                    val matchingTranslator = resolvedTranslator ?: activeTranslator?.takeIf { translatorSourceLanguageCode == chosen }
                    translateRecognized(sourceText, chosen, matchingTranslator, frameGeneration)
                }
            }
        }
        if (autoDetectSource && sourceText.length >= 12) {
            LanguageIdentification.getClient().identifyLanguage(sourceText)
                .addOnSuccessListener { detected ->
                    val normalized = detected.substringBefore('-').lowercase()
                    continueWithLanguage(if (detected == "und") sourceLanguageCode else normalized)
                }
                .addOnFailureListener { continueWithLanguage(configuredSourceLanguageCode) }
        } else continueWithLanguage(configuredSourceLanguageCode)
    }

    private fun ensureTranslatorForSource(
        source: String,
        frameGeneration: Int,
        callback: (Translator?) -> Unit
    ) {
        if (engineMode == TranslationRoutingPolicy.Mode.ONLINE) {
            callback(null)
            return
        }
        val poolKey = "$source->$targetLanguageCode"
        val pooled = offlineTranslatorPool[poolKey]
        if (pooled != null) {
            translator = pooled
            translatorSourceLanguageCode = source
            callback(pooled)
            return
        }
        val candidate = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(targetLanguageCode).build()
        )
        candidate.downloadModelIfNeeded()
            .addOnSuccessListener {
                if (frameGeneration != captureSessionGeneration) {
                    candidate.close()
                    callback(null)
                } else {
                    offlineTranslatorPool[poolKey] = candidate
                    translator = candidate
                    translatorSourceLanguageCode = source
                    callback(candidate)
                }
            }
            .addOnFailureListener {
                candidate.close()
                publishStatus("Offline model unavailable for detected language $source")
                callback(null)
            }
    }

    private fun translateRecognized(
        sourceText: String,
        detectedSource: String,
        activeTranslator: Translator?,
        frameGeneration: Int
    ) {
        val fingerprint = "$detectedSource:${ScreenTextFingerprint.of(sourceText)}"
        if (fingerprint == lastSourceFingerprint) { processing = false; return }
        val selectedTranslator = activeTranslator
        val translateNow: () -> Unit = {
            GlossaryTranslationPipeline.translate(
                context = this,
                text = sourceText,
                source = detectedSource,
                target = targetLanguageCode,
                mode = engineMode,
                endpoint = onlineEndpoint,
                apiKey = onlineApiKey,
                offlineTranslator = selectedTranslator,
                providerId = onlineProviderId,
                allowOnline = allowOnlineTranslation,
                appPackage = lastProfilePackage ?: "*",
                requestGroup = "screen:$frameGeneration"
            ) { translation, error ->
                if (frameGeneration != captureSessionGeneration) return@translate
                if (translation != null) {
                    sourceLanguageCode = detectedSource
                    lastSourceFingerprint = fingerprint
                    publish(sourceText, translation.text)
                    publishStatus("Translated using ${translation.engine} engine (${detectedSource})")
                } else {
                    lastCapturedFrameFingerprint = null
                    publishStatus("Translation failed; same screen will be retried: ${error?.localizedMessage ?: "unknown error"}")
                }
                processing = false
            }
        }
        translateNow()
    }

    private fun publish(source: String, translated: String) {

        val intent = Intent(RESULT_ACTION)
            .putExtra(EXTRA_SOURCE, source)
            .putExtra("translated", translated)
            .putExtra(EXTRA_SOURCE_LANGUAGE, sourceLanguageCode)
            .putExtra(EXTRA_TARGET_LANGUAGE, targetLanguageCode)

        LocalBroadcastManager.getInstance(this)
            .sendBroadcast(intent)
    }

    private fun publishStatus(message: String) {

        val intent = Intent(STATUS_ACTION)
            .putExtra("status", message)

        LocalBroadcastManager.getInstance(this)
            .sendBroadcast(intent)
    }

    private fun showOverlay() {

        if (
            Build.VERSION.SDK_INT >= 23 &&
            !android.provider.Settings.canDrawOverlays(this)
        ) {
            publishStatus("Overlay permission is disabled")
            return
        }

        if (overlayBubble != null) return

        val wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val params = WindowManager.LayoutParams(
            dp(bubbleSizeDp.toInt()),
            dp(bubbleSizeDp.toInt()),
            if (Build.VERSION.SDK_INT >= 26)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = getSharedPreferences("screen_translator", MODE_PRIVATE).getInt("bubble_x", dp(18))
            y = getSharedPreferences("screen_translator", MODE_PRIVATE).getInt("bubble_y", dp(260))
        }

        val bubble = TextView(this).apply {
            text = "文\nA"
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD

            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                colors = intArrayOf(
                    0xFF7795FF.toInt(),
                    0xFF5268D9.toInt()
                )
                setStroke(dp(2), 0xFFB9C8FF.toInt())
            }

            alpha = overlayOpacity
            elevation = dp(10).toFloat()
        }

        bubble.setOnTouchListener(object : View.OnTouchListener {

            private var downX = 0f
            private var downY = 0f
            private var startX = 0
            private var startY = 0
            private var moved = false
            private var longPressTriggered = false
            private val longPressAction = Runnable {
                longPressTriggered = true
                showRegionSelection()
            }

            override fun onTouch(
                v: View,
                event: MotionEvent
            ): Boolean {

                when (event.action) {

                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY

                        startX = params.x
                        startY = params.y

                        moved = false
                        longPressTriggered = false
                        handler.removeCallbacks(longPressAction)
                        handler.postDelayed(longPressAction, 650L)
                        return true
                    }

                    MotionEvent.ACTION_MOVE -> {

                        val dx = (event.rawX - downX).toInt()
                        val dy = (event.rawY - downY).toInt()

                        if (
                            kotlin.math.abs(dx) +
                            kotlin.math.abs(dy) > dp(5)
                        ) {
                            moved = true
                            handler.removeCallbacks(longPressAction)
                        }

                        params.x = startX + dx
                        params.y = startY + dy

                        try {
                            wm.updateViewLayout(v, params)
                        } catch (_: Exception) {
                        }

                        return true
                    }

                    MotionEvent.ACTION_UP -> {
                        handler.removeCallbacks(longPressAction)
                        getSharedPreferences("screen_translator", MODE_PRIVATE).edit()
                            .putInt("bubble_x", params.x).putInt("bubble_y", params.y).apply()
                        if (!moved && !longPressTriggered) showBubbleQuickMenu()
                        return true
                    }
                }

                return true
            }
        })

        overlayBubble = bubble

        try {
            wm.addView(bubble, params)
        } catch (_: Exception) {
            overlayBubble = null
        }
    }

    private fun showBubbleQuickMenu() {
        val bubble = overlayBubble ?: return
        quickMenu?.dismiss()
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(0xF01A2540.toInt())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0xFF5268D9.toInt())
            }
            elevation = dp(12).toFloat()
        }
        fun addAction(label: String, action: () -> Unit) {
            val item = TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(0xFFFFFFFF.toInt())
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setOnClickListener { quickMenu?.dismiss(); quickMenu = null; action() }
            }
            menu.addView(item, LinearLayout.LayoutParams(dp(220), dp(48)))
        }
        addAction("Translate screen now") {
            if (!processing) processFrame() else publishStatus("Please wait for the current translation")
        }
        addAction("Select screen region") { showRegionSelection() }
        addAction("Hide translation overlays") { clearLineOverlays() }
        addAction("Stop screen translation") { publishStatus("Screen capture stopped"); stopSelf() }
        val location = IntArray(2)
        bubble.getLocationOnScreen(location)
        quickMenu = PopupWindow(menu, dp(236), WindowManager.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            elevation = dp(12).toFloat()
            setBackgroundDrawable(GradientDrawable().apply { setColor(0xF01A2540.toInt()); cornerRadius = dp(14).toFloat() })
            try { showAtLocation(bubble, Gravity.TOP or Gravity.START, location[0], location[1] + bubble.height) }
            catch (_: Exception) { dismiss(); quickMenu = null }
        }
    }

    private fun showRegionSelection() {
        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this)) {
            publishStatus("Allow overlay permission to select a screen region")
            return
        }
        if (selectionOverlay != null) return
        clearLineOverlays()
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = object : View(this) {
            private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF79A0FF.toInt(); style = Paint.Style.STROKE; strokeWidth = dp(3).toFloat() }
            private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = dp(16).toFloat(); typeface = android.graphics.Typeface.DEFAULT_BOLD }
            private var startX = 0f
            private var startY = 0f
            private var endX = 0f
            private var endY = 0f
            private var selecting = false
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                canvas.drawColor(0x66000000)
                if (selecting) {
                    val rect = Rect(kotlin.math.min(startX, endX).toInt(), kotlin.math.min(startY, endY).toInt(), kotlin.math.max(startX, endX).toInt(), kotlin.math.max(startY, endY).toInt())
                    val clearPaint = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR) }
                    canvas.drawRect(rect, clearPaint)
                    canvas.drawRect(rect, borderPaint)
                } else {
                    canvas.drawText("Drag to select text area • tap to cancel", dp(18).toFloat(), dp(80).toFloat(), labelPaint)
                }
            }
            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> { startX = event.x; startY = event.y; endX = startX; endY = startY; selecting = true; invalidate(); return true }
                    MotionEvent.ACTION_MOVE -> { endX = event.x; endY = event.y; invalidate(); return true }
                    MotionEvent.ACTION_UP -> {
                        endX = event.x; endY = event.y
                        val rect = Rect(kotlin.math.min(startX, endX).toInt(), kotlin.math.min(startY, endY).toInt(), kotlin.math.max(startX, endX).toInt(), kotlin.math.max(startY, endY).toInt())
                        removeSelectionOverlay()
                        if (rect.width() >= dp(40) && rect.height() >= dp(30)) {
                            captureRegion = rect
                            publishStatus("Screen region selected. Tap the bubble to translate it; long-press to change region.")
                        } else {
                            captureRegion = null
                            publishStatus("Region selection cancelled; full screen is selected")
                        }
                        return true
                    }
                }
                return true
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        selectionOverlay = view
        try {
            wm.addView(view, params)
            publishStatus("Drag across the screen to select a translation region")
        } catch (_: Exception) {
            selectionOverlay = null
            publishStatus("Could not open region selector")
        }
    }

    private fun removeSelectionOverlay() {
        selectionOverlay?.let { view ->
            try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(view) } catch (_: Exception) { }
        }
        selectionOverlay = null
    }

    private fun showLineTranslations(
        lines: List<OcrOverlayLine>,
        region: Rect?,
        detectedSource: String,
        lineTranslator: Translator?
    ) {

        if (overlayBubble == null) return

        TranslationRouter.cancelGroup("overlay:")
        val generation = ++overlayGeneration

        clearLineOverlays()

        val wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val metrics = DisplayMetrics()

        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager)
            .defaultDisplay.getRealMetrics(metrics)

        val sx = metrics.widthPixels.toFloat() /
            captureWidth.toFloat()

        val sy = metrics.heightPixels.toFloat() /
            captureHeight.toFloat()

        val occupied = mutableListOf<Rect>()
        lines.take(12).forEach { line ->

            val bounds = line.bounds

            if (line.text.isBlank()) return@forEach

            GlossaryTranslationPipeline.translate(
                context = this,
                text = line.text,
                source = detectedSource,
                target = targetLanguageCode,
                mode = engineMode,
                endpoint = onlineEndpoint,
                apiKey = onlineApiKey,
                offlineTranslator = lineTranslator,
                providerId = onlineProviderId,
                allowOnline = allowOnlineTranslation,
                appPackage = lastProfilePackage ?: "*",
                requestGroup = "overlay:$generation"
            ) { translation, error ->
                    val translated = translation?.text.orEmpty()
                    if (translated.isBlank()) {
                        if (generation == overlayGeneration && error != null) {
                            lastLineOverlayFingerprint = null
                            lastCapturedFrameFingerprint = null
                        }
                        return@translate
                    }
                    if (generation != overlayGeneration || overlayBubble == null) return@translate

                    // Region coordinates are in display pixels; convert them back to capture pixels.
                    val regionOffsetX = (region?.left ?: 0) * captureWidth.toFloat() / metrics.widthPixels.toFloat()
                    val regionOffsetY = (region?.top ?: 0) * captureHeight.toFloat() / metrics.heightPixels.toFloat()
                    val sourceLeft = bounds.left + regionOffsetX
                    val sourceTop = bounds.top + regionOffsetY
                    val width = (bounds.width() * sx).toInt().coerceIn(dp(48), metrics.widthPixels)
                    val height = (bounds.height() * sy).toInt().coerceIn(if (translationMode == "bilingual") dp(48) else dp(22), if (translationMode == "bilingual") dp(160) else dp(96))
                    val label = TextView(this).apply {
                        text = translated
                        textSize = ((bounds.height() * sy / resources.displayMetrics.scaledDensity * 0.72f) * overlayTextScale).coerceIn(9f, 24f)
                        setTextColor(0xFFFFFFFF.toInt())
                        maxLines = if (translationMode == "bilingual") 4 else 3
                        gravity = Gravity.CENTER_VERTICAL
                        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                        setPadding(dp(3), dp(1), dp(3), dp(1))
                        // Opaque backing masks the source glyphs; exact background matching is app-dependent.
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(7).toFloat()
                            setColor(android.graphics.Color.argb((overlayOpacity * 255).toInt(), 32, 27, 62))
                            setStroke(dp(1), android.graphics.Color.argb(70, 180, 155, 255))
                        }
                        elevation = dp(5).toFloat()
                    }

                    val bilingualText = "$translated\n${line.text}"
                    var showingOriginalOnly = false
                    label.text = if (translationMode == "bilingual") bilingualText else translated
                    label.setOnClickListener {
                        showingOriginalOnly = !showingOriginalOnly
                        label.text = if (showingOriginalOnly) line.text
                            else if (translationMode == "bilingual") bilingualText else translated
                    }
                    label.setOnLongClickListener {
                        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("translation", translated))
                        true
                    }
                    var proposedX = (sourceLeft * sx).toInt().coerceIn(0, (metrics.widthPixels - width).coerceAtLeast(0))
                    var proposedY = (sourceTop * sy).toInt().coerceIn(0, (metrics.heightPixels - height).coerceAtLeast(0))
                    var candidateRect = Rect(proposedX, proposedY, proposedX + width, proposedY + height)
                    val maxY = (metrics.heightPixels - height).coerceAtLeast(0)
                    val maxX = (metrics.widthPixels - width).coerceAtLeast(0)
                    var placed = !occupied.any { Rect.intersects(it, candidateRect) }
                    // Search downward, then upward, then nearby horizontal lanes. Never
                    // knowingly stack two translated labels on top of one another.
                    val step = height + dp(5)
                    var offset = 1
                    while (!placed && offset * step <= metrics.heightPixels) {
                        val downY = (proposedY + offset * step).coerceAtMost(maxY)
                        val down = Rect(proposedX, downY, proposedX + width, downY + height)
                        if (!occupied.any { Rect.intersects(it, down) }) {
                            proposedY = downY; candidateRect = down; placed = true; break
                        }
                        val upY = (proposedY - offset * step).coerceAtLeast(0)
                        val up = Rect(proposedX, upY, proposedX + width, upY + height)
                        if (!occupied.any { Rect.intersects(it, up) }) {
                            proposedY = upY; candidateRect = up; placed = true; break
                        }
                        offset++
                    }
                    if (!placed) {
                        val sideX = if (proposedX + width + dp(8) <= metrics.widthPixels) proposedX + width / 3 else (proposedX - width / 3).coerceAtLeast(0)
                        val side = Rect(sideX.coerceAtMost(maxX), proposedY, sideX.coerceAtMost(maxX) + width, proposedY + height)
                        if (!occupied.any { Rect.intersects(it, side) }) {
                            proposedX = side.left; candidateRect = side; placed = true
                        }
                    }
                    if (!placed) return@translate
                    occupied += candidateRect
                    val params = WindowManager.LayoutParams(
                        width,
                        height,
                        if (Build.VERSION.SDK_INT >= 26)
                            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        else
                            @Suppress("DEPRECATION")
                            WindowManager.LayoutParams.TYPE_PHONE,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT
                    ).apply {

                        gravity = Gravity.TOP or Gravity.START

                        x = proposedX
                        y = proposedY
                    }

                    try {
                        wm.addView(label, params)
                        lineOverlays.add(label)
                    } catch (_: Exception) {
                    }
            }
        }
    }

    private fun clearLineOverlays() {

        val wm = getSystemService(WINDOW_SERVICE) as WindowManager

        lineOverlays.toList().forEach { view ->
            try {
                wm.removeView(view)
            } catch (_: Exception) {
            }
        }

        lineOverlays.clear()
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun hideOverlay() {

        quickMenu?.dismiss()
        quickMenu = null
        overlayGeneration++

        clearLineOverlays()

        overlayBubble?.let {
            try {
                (getSystemService(WINDOW_SERVICE) as WindowManager)
                    .removeView(it)
            } catch (_: Exception) {
            }
        }

        overlayBubble = null
    }

    private fun createChannel() {

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Screen Translation",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Live OCR and translation service"
            setSound(null, null)
        }

        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    private fun notificationPrivacyText(): String = when {
        engineMode == TranslationRoutingPolicy.Mode.OFFLINE -> "OCR and translation are processed on this device"
        engineMode == TranslationRoutingPolicy.Mode.ONLINE && !allowOnlineTranslation -> "Online mode is blocked because online consent is disabled"
        engineMode == TranslationRoutingPolicy.Mode.ONLINE && (!allowOnlineTranslation || !TranslationRoutingPolicy.isValidProvider(onlineProviderId, onlineEndpoint)) -> "Online mode selected, but provider configuration is invalid; no online request will be sent"
        engineMode == TranslationRoutingPolicy.Mode.ONLINE -> "Recognized text is sent to your configured online provider"
        allowOnlineTranslation && TranslationRoutingPolicy.isValidProvider(onlineProviderId, onlineEndpoint) -> "Smart mode may send recognized text to your configured provider"
        else -> "No online translation endpoint is enabled; translation stays on-device"
    }

    private fun buildNotification(): Notification {

        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, ScreenTranslationService::class.java)
                .setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        val openIntent = PendingIntent.getActivity(
            this,
            1,
            packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Screen Translator is running")
            .setContentText(notificationPrivacyText())
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                android.R.drawable.ic_delete,
                "Stop",
                stopIntent
            )
            .build()
    }

    private fun stopExistingCapture() {

        profilePollRunnable?.let { handler.removeCallbacks(it) }
        profilePollRunnable = null
        lastProfilePackage = null
        displayListener?.let { listener ->
            runCatching { (getSystemService(DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(listener) }
        }
        displayListener = null
        captureSessionGeneration++
        TranslationRouter.cancelGroup("screen:")
        TranslationRouter.cancelGroup("overlay:")
        captureRunnable?.let { handler.removeCallbacks(it) }
        captureRunnable = null
        handler.removeCallbacksAndMessages(null)
        processing = false
        lastSourceFingerprint = null
        lastLineOverlayFingerprint = null
        lastCapturedFrameFingerprint = null
        quickMenu?.dismiss()
        quickMenu = null
        hideOverlay()
        removeSelectionOverlay()
        captureRegion = null

        virtualDisplay?.release()
        virtualDisplay = null

        imageReader?.close()
        imageReader = null

        projection?.let { activeProjection ->
            projectionCallback?.let { callback ->
                try { activeProjection.unregisterCallback(callback) } catch (_: Exception) { }
            }
            try { activeProjection.stop() } catch (_: Exception) { }
        }
        projectionCallback = null
        projection = null
    }

    override fun onDestroy() {

        running = false
        stopExistingCapture()
        frameExecutor.shutdownNow()
        profileExecutor.shutdownNow()
        profileScope.cancel()

        offlineTranslatorPool.values.forEach { runCatching { it.close() } }
        offlineTranslatorPool.clear()
        translator = null
        onlineApiKey = ""

        recognizer.close()
        TesseractOcrEngine.close()

        hideOverlay()
        stopForeground(STOP_FOREGROUND_REMOVE)

        super.onDestroy()
    }
}
