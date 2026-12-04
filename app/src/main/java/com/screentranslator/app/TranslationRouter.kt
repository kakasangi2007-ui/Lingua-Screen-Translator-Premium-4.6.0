package com.screentranslator.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import com.google.mlkit.nl.translate.Translator
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.LinkedHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Translation router with bounded result caching and in-flight request coalescing.
 * The caller controls privacy by passing an endpoint only after user opt-in.
 * Remote requests are HTTPS-only and redirects are disabled to avoid forwarding
 * recognized text or API keys to a different host.
 */
object TranslationRouter {
    data class Result(val text: String, val engine: String)

    private const val MAX_RESPONSE_CHARS = 2 *  1024 * 1024
    private const val CACHE_CAPACITY = 200
    private const val CACHE_TTL_MS = 5 * 60 * 1000L
    private const val MAX_INPUT_CHARS = 20_000
    private data class CacheEntry(val result: Result, val storedAtMs: Long)
    private data class CallbackRegistration(val group: String?, val callback: (Result?, Throwable?) -> Unit)
    private val lock = Any()
    private val networkExecutor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cache = object : LinkedHashMap<String, CacheEntry>(CACHE_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean = size > CACHE_CAPACITY
    }
    private val inFlight = mutableMapOf<String, MutableList<CallbackRegistration>>()
    private val networkFutures = mutableMapOf<String, Future<*>>()

    fun translate(
        context: Context,
        text: String,
        source: String,
        target: String,
        mode: TranslationRoutingPolicy.Mode,
        endpoint: String,
        apiKey: String,
        offlineTranslator: Translator?,
        providerId: String = "libretranslate",
        allowOnline: Boolean = false,
        requestGroup: String? = null,
        callback: (Result?, Throwable?) -> Unit
    ) {
        val normalizedText = text.trim()
        if (normalizedText.isEmpty()) {
            mainHandler.post { callback(null, IllegalArgumentException("There is no text to translate.")) }
            return
        }
        if (normalizedText.length > MAX_INPUT_CHARS) {
            mainHandler.post { callback(null, IllegalArgumentException("Text is too long to translate in one request. Select a smaller region.")) }
            return
        }
        val cleanEndpoint = endpoint.trim()
        val networkAvailable = isNetworkAvailable(context)
        val validEndpoint = TranslationRoutingPolicy.isValidProvider(providerId, cleanEndpoint)
        val requestOnline = allowOnline && TranslationRoutingPolicy.shouldAttemptOnline(mode, cleanEndpoint, networkAvailable, providerId)
        val canUseOnline = allowOnline && validEndpoint && (providerId.equals("mymemory", true) || apiKey.length <= 512) && networkAvailable
        if (mode == TranslationRoutingPolicy.Mode.ONLINE && !allowOnline) {
            mainHandler.post { callback(null, IllegalStateException("Online translation is disabled until you explicitly enable consent in Settings.")) }
            return
        }
        if (requestOnline && !canUseOnline && mode == TranslationRoutingPolicy.Mode.ONLINE) {
            mainHandler.post { callback(null, IllegalStateException("Online mode requires consent, a valid provider configuration and an internet connection.")) }
            return
        }

        val effectiveEngine = if (requestOnline && canUseOnline) "online" else "offline"
        val key = cacheKey(normalizedText, source, target, effectiveEngine, if (effectiveEngine == "online") "$providerId:$cleanEndpoint" else "", apiKey)
        var cached: Result? = null
        var shouldStart = false
        synchronized(lock) {
            val entry = cache[key]
            if (entry != null && System.currentTimeMillis() - entry.storedAtMs <= CACHE_TTL_MS) {
                cached = entry.result
            } else if (entry != null) {
                cache.remove(key)
            }
            if (cached == null) {
                val waiting = inFlight[key]
                val registration = CallbackRegistration(requestGroup, callback)
                if (waiting != null) waiting += registration
                else { inFlight[key] = mutableListOf(registration); shouldStart = true }
            }
        }
        if (cached != null) { mainHandler.post { callback(cached, null) }; return }
        if (!shouldStart) return

        if (requestOnline && canUseOnline) {
            val future = networkExecutor.submit {
                try {
                    val configuredCandidates = buildList {
                        if (providerId.equals("mymemory", true)) add("mymemory")
                        else if (TranslationRoutingPolicy.isValidHttpsEndpoint(cleanEndpoint)) add("libretranslate")
                        add("mymemory")
                        if (TranslationRoutingPolicy.isValidHttpsEndpoint(cleanEndpoint)) add("libretranslate")
                    }.distinct()
                    val orderedCandidates = if (mode == TranslationRoutingPolicy.Mode.AUTO)
                        listOf(TranslationProviderScorer.choose(providerId, configuredCandidates)) + configuredCandidates
                            .filterNot { it.equals(TranslationProviderScorer.choose(providerId, configuredCandidates), true) }
                    else listOf(providerId)
                    var actualProvider = orderedCandidates.first()
                    var translated: String? = null
                    var lastError: Throwable? = null
                    for (candidate in orderedCandidates) {
                        val startedAt = System.nanoTime()
                        try {
                            translated = requestOnlineProvider(candidate, cleanEndpoint, normalizedText, source, target, apiKey)
                            TranslationProviderScorer.record(candidate, true, (System.nanoTime() - startedAt) / 1_000_000L)
                            actualProvider = candidate
                            break
                        } catch (providerError: Throwable) {
                            TranslationProviderScorer.record(candidate, false, (System.nanoTime() - startedAt) / 1_000_000L)
                            lastError = providerError
                            if (mode != TranslationRoutingPolicy.Mode.AUTO) throw providerError
                        }
                    }
                    val finalText = translated ?: throw (lastError ?: IllegalStateException("No configured translation provider is available"))
                    complete(key, Result(finalText, "Online • $actualProvider"), null)
                } catch (error: Throwable) {
                    if (mode == TranslationRoutingPolicy.Mode.AUTO && offlineTranslator != null) {
                        translateOffline(offlineTranslator, normalizedText) { result, offlineError ->
                            if (result != null) complete(key, result, null, cacheResult = false) else complete(key, null, offlineError ?: error)
                        }
                    } else complete(key, null, error)
                }
            }
            synchronized(lock) {
                if (inFlight.containsKey(key)) networkFutures[key] = future else future.cancel(true)
            }
        } else {
            translateOffline(offlineTranslator, normalizedText) { result, error -> complete(key, result, error) }
        }
    }

    private fun complete(key: String, result: Result?, error: Throwable?, cacheResult: Boolean = true) {
        val callbacks = synchronized(lock) {
            if (result != null && cacheResult) cache[key] = CacheEntry(result, System.currentTimeMillis())
            networkFutures.remove(key)
            inFlight.remove(key)?.toList().orEmpty()
        }
        mainHandler.post { callbacks.forEach { registration -> runCatching { registration.callback(result, error) } } }
    }

    private fun translateOffline(translator: Translator?, text: String, callback: (Result?, Throwable?) -> Unit) {
        if (translator == null) { callback(null, IllegalStateException("Offline translation model is not ready.")); return }
        translator.translate(text).addOnSuccessListener { callback(Result(it, "Offline"), null) }
            .addOnFailureListener { callback(null, it) }
    }

    private fun isValidEndpoint(value: String): Boolean = TranslationRoutingPolicy.isValidHttpsEndpoint(value)

    private fun requestOnlineProvider(providerId: String, endpoint: String, text: String, source: String, target: String, apiKey: String): String =
        when (providerId.lowercase()) {
            "mymemory" -> requestMyMemory(text, source, target)
            else -> requestLibreTranslate(endpoint, text, source, target, apiKey)
        }

    /** MyMemory uses a fixed HTTPS host; user-controlled URLs are never accepted for this provider. */
    private fun requestMyMemory(text: String, source: String, target: String): String {
        require(text.length <= 5_000) { "MyMemory supports up to 5,000 characters per routed request." }
        if (text.length > 500) {
            val chunks = splitForMyMemory(text, 450)
            return chunks.joinToString("") { requestMyMemoryChunk(it, source, target) }
        }
        return requestMyMemoryChunk(text, source, target)
    }

    internal fun splitForMyMemory(text: String, maxChars: Int): List<String> =
        MyMemoryChunker.split(text, maxChars)

    private fun requestMyMemoryChunk(text: String, source: String, target: String): String {
        val langPair = java.net.URLEncoder.encode("$source|$target", "UTF-8")
        val query = java.net.URLEncoder.encode(text, "UTF-8")
        val url = URL("https://api.mymemory.translated.net/get?q=$query&langpair=$langPair")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = 12_000; readTimeout = 20_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IllegalStateException("MyMemory returned HTTP $status")
            val body = connection.inputStream.use { stream ->
                val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
                val output = StringBuilder(); val buffer = CharArray(2048)
                while (true) { val count = reader.read(buffer); if (count < 0) break
                    if (output.length + count > MAX_RESPONSE_CHARS) throw IllegalStateException("Online translation response is too large.")
                    output.append(buffer, 0, count)
                }; output.toString()
            }
            val root = JSONObject(body)
            if (root.optInt("responseStatus", 200) !in 200..299) throw IllegalStateException("MyMemory could not translate this language pair or request")
            return root.optJSONObject("responseData")?.optString("translatedText").orEmpty().takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("MyMemory returned an empty translation")
        } finally { connection.disconnect() }
    }

    private fun requestLibreTranslate(endpoint: String, text: String, source: String, target: String, apiKey: String): String {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 12_000; readTimeout = 20_000; doOutput = true
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val payload = JSONObject().put("q", text).put("source", source).put("target", target).put("format", "text")
            if (apiKey.isNotBlank()) payload.put("api_key", apiKey)
            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val status = connection.responseCode
            if (status !in 200..299) {
                val errorBody = connection.errorStream?.use { stream ->
                    val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
                    val output = StringBuilder()
                    val buffer = CharArray(128)
                    while (output.length < 512) {
                        val count = reader.read(buffer, 0, minOf(buffer.size, 512 - output.length))
                        if (count < 0) break
                        output.append(buffer, 0, count)
                    }
                    output.toString()
                }.orEmpty()
                throw IllegalStateException(if (status in 300..399) "Online service redirects are blocked for privacy."
                    else "Online translation service returned HTTP $status ${errorBody.take(160)}")
            }
            val response = connection.inputStream.use { stream ->
                val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
                val output = StringBuilder(); val buffer = CharArray(4096)
                while (true) {
                    val count = reader.read(buffer); if (count < 0) break
                    if (output.length + count > MAX_RESPONSE_CHARS) throw IllegalStateException("Online translation response is too large.")
                    output.append(buffer, 0, count)
                }
                output.toString()
            }
            val translated = JSONObject(response).optString("translatedText")
            if (translated.isBlank()) throw IllegalStateException("Online service returned an empty translation")
            return translated
        } finally { connection.disconnect() }
    }

    private fun cacheKey(text: String, source: String, target: String, engine: String, endpoint: String, apiKey: String): String =
        sha256(listOf(text, source, target, engine, endpoint, sha256(apiKey)).joinToString("\u001f"))

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun isNetworkAvailable(context: Context): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Drops stale listeners and interrupts obsolete network work for a request group prefix. */
    fun cancelGroup(prefix: String) {
        synchronized(lock) {
            val iterator = inFlight.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                entry.value.removeAll { registration -> registration.group?.startsWith(prefix) == true }
                if (entry.value.isEmpty()) {
                    iterator.remove()
                    networkFutures.remove(entry.key)?.cancel(true)
                }
            }
        }
    }

    internal fun clearCacheForTests() = synchronized(lock) {
        cache.clear()
        networkFutures.values.forEach { it.cancel(true) }
        networkFutures.clear()
        inFlight.clear()
    }
}
