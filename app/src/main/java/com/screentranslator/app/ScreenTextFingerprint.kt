package com.screentranslator.app

import java.security.MessageDigest
import java.text.Normalizer

/** Stable content fingerprint used to avoid re-translating an unchanged screen. */
object ScreenTextFingerprint {
    fun of(text: String): String {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .lowercase()
            .replace(Regex("\\s+"), " ")
            .trim()
        val bytes = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
