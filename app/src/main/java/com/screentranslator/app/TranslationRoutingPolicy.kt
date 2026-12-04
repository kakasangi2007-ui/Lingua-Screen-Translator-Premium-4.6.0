package com.screentranslator.app

import java.net.URI

/** Pure routing policy, kept separate so its behavior can be unit-tested on the JVM. */
object TranslationRoutingPolicy {
    enum class Mode { AUTO, OFFLINE, ONLINE }

    fun isValidHttpsEndpoint(endpoint: String): Boolean = runCatching {
        val uri = URI(endpoint.trim())
        uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
            uri.path == "/translate" && uri.rawFragment == null && endpoint.length < 512
    }.getOrDefault(false)

    fun isValidProvider(providerId: String, endpoint: String): Boolean = when (providerId.lowercase()) {
        "mymemory" -> true // Fixed HTTPS endpoint is compiled into the provider implementation.
        else -> isValidHttpsEndpoint(endpoint)
    }

    fun shouldAttemptOnline(mode: Mode, endpoint: String, networkAvailable: Boolean, providerId: String = "libretranslate"): Boolean = when (mode) {
        Mode.ONLINE -> true // Explicit mode reports a configuration/network error instead of silently falling back.
        Mode.AUTO -> isValidProvider(providerId, endpoint) && networkAvailable
        Mode.OFFLINE -> false
    }
}
