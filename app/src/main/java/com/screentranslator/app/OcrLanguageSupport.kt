package com.screentranslator.app

/**
 * OCR availability is tracked separately from translation availability.
 * ML Kit handles its documented scripts; Tesseract models are downloaded on demand.
 */
object OcrLanguageSupport {
    private val latin = setOf(
        "af", "az", "eu", "bs", "ca", "hr", "cs", "da", "nl", "en", "et", "fi", "fr",
        "gl", "de", "hu", "is", "id", "ga", "it", "lv", "lt", "ms", "no", "pl", "pt",
        "ro", "sk", "sl", "es", "sw", "sv", "tl", "tr", "vi", "cy"
    )
    private val devanagari = setOf("hi", "mr")
    private val dedicated = setOf("zh", "ja", "ko")
    private val tesseractModels = mapOf(
        "sq" to "sqi", "be" to "bel", "bn" to "ben", "bg" to "bul", "el" to "ell",
        "ka" to "kat", "gu" to "guj", "he" to "heb", "kn" to "kan", "ml" to "mal",
        "fa" to "fas", "pa" to "pan", "ru" to "rus", "ta" to "tam", "te" to "tel",
        "th" to "tha", "uk" to "ukr", "ur" to "urd", "ar" to "ara"
    )

    fun downloadableLanguages(): Set<String> = tesseractModels.keys

    fun isSupported(languageCode: String): Boolean =
        languageCode in latin || languageCode in devanagari || languageCode in dedicated || languageCode in tesseractModels

    fun requiresDownloadableModel(languageCode: String): Boolean = languageCode in tesseractModels

    fun tesseractModelCode(languageCode: String): String? = tesseractModels[languageCode]

    fun recognizerScript(languageCode: String): String? = when {
        languageCode in latin -> "Latin"
        languageCode in devanagari -> "Devanagari"
        languageCode == "zh" -> "Chinese"
        languageCode == "ja" -> "Japanese"
        languageCode == "ko" -> "Korean"
        languageCode in tesseractModels -> "Tesseract (download required)"
        else -> null
    }
}
