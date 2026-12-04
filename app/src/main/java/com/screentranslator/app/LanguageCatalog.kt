package com.screentranslator.app

import com.google.mlkit.nl.translate.TranslateLanguage

 data class Language(val code: String, val name: String, val nativeName: String)

object LanguageCatalog {
    private val names = mapOf(
        "af" to ("Afrikaans" to "Afrikaans"), "sq" to ("Albanian" to "Shqip"),
        "ar" to ("Arabic" to "العربية"), "az" to ("Azerbaijani" to "Azərbaycan"),
        "eu" to ("Basque" to "Euskara"), "be" to ("Belarusian" to "Беларуская"),
        "bn" to ("Bengali" to "বাংলা"), "bs" to ("Bosnian" to "Bosanski"),
        "bg" to ("Bulgarian" to "Български"), "ca" to ("Catalan" to "Català"),
        "zh" to ("Chinese" to "中文"), "hr" to ("Croatian" to "Hrvatski"),
        "cs" to ("Czech" to "Čeština"), "da" to ("Danish" to "Dansk"),
        "nl" to ("Dutch" to "Nederlands"), "en" to ("English" to "English"),
        "et" to ("Estonian" to "Eesti"), "fi" to ("Finnish" to "Suomi"),
        "fr" to ("French" to "Français"), "gl" to ("Galician" to "Galego"),
        "ka" to ("Georgian" to "ქართული"), "de" to ("German" to "Deutsch"),
        "el" to ("Greek" to "Ελληνικά"), "gu" to ("Gujarati" to "ગુજરાતી"),
        "he" to ("Hebrew" to "עברית"), "hi" to ("Hindi" to "हिन्दी"),
        "hu" to ("Hungarian" to "Magyar"), "is" to ("Icelandic" to "Íslenska"),
        "id" to ("Indonesian" to "Indonesia"), "ga" to ("Irish" to "Gaeilge"),
        "it" to ("Italian" to "Italiano"), "ja" to ("Japanese" to "日本語"),
        "kn" to ("Kannada" to "ಕನ್ನಡ"), "ko" to ("Korean" to "한국어"),
        "lv" to ("Latvian" to "Latviešu"), "lt" to ("Lithuanian" to "Lietuvių"),
        "ms" to ("Malay" to "Bahasa Melayu"), "ml" to ("Malayalam" to "മലയാളം"),
        "mr" to ("Marathi" to "मराठी"), "no" to ("Norwegian" to "Norsk"),
        "fa" to ("Persian" to "فارسی"), "pl" to ("Polish" to "Polski"),
        "pt" to ("Portuguese" to "Português"), "pa" to ("Punjabi" to "ਪੰਜਾਬੀ"),
        "ro" to ("Romanian" to "Română"), "ru" to ("Russian" to "Русский"),
        "sk" to ("Slovak" to "Slovenčina"), "sl" to ("Slovenian" to "Slovenščina"),
        "es" to ("Spanish" to "Español"), "sw" to ("Swahili" to "Kiswahili"),
        "sv" to ("Swedish" to "Svenska"), "tl" to ("Tagalog" to "Tagalog"),
        "ta" to ("Tamil" to "தமிழ்"), "te" to ("Telugu" to "తెలుగు"),
        "th" to ("Thai" to "ไทย"), "tr" to ("Turkish" to "Türkçe"),
        "uk" to ("Ukrainian" to "Українська"), "ur" to ("Urdu" to "اردو"),
        "vi" to ("Vietnamese" to "Tiếng Việt"), "cy" to ("Welsh" to "Cymraeg")
    )

    val all: List<Language> = TranslateLanguage.getAllLanguages().map { code ->
        val pair = names[code]
        Language(code, pair?.first ?: code.uppercase(), pair?.second ?: code.uppercase())
    }.sortedBy { it.name }

    val defaultSource = all.first { it.code == TranslateLanguage.ENGLISH }
    val defaultTarget = all.first { it.code == TranslateLanguage.PERSIAN }
}
