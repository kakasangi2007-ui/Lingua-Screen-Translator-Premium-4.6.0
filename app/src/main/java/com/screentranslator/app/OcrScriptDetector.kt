package com.screentranslator.app

/** Scores OCR output against the script expected from each recognizer. */
object OcrScriptDetector {
    fun score(script: String, text: String): Double {
        val letters = text.count { it.isLetter() }
        if (letters == 0) return 0.0
        val matching = text.count { char ->
            val code = char.code
            when (script) {
                "latin" -> code in 0x0041..0x024F || code in 0x1E00..0x1EFF
                "chinese" -> code in 0x3400..0x4DBF || code in 0x4E00..0x9FFF || code in 0xF900..0xFAFF
                "japanese" -> code in 0x3040..0x30FF || code in 0x3400..0x4DBF || code in 0x4E00..0x9FFF
                "korean" -> code in 0xAC00..0xD7AF || code in 0x1100..0x11FF || code in 0x3130..0x318F
                "devanagari" -> code in 0x0900..0x097F
                "arabic" -> code in 0x0600..0x06FF || code in 0x0750..0x077F || code in 0x08A0..0x08FF
                "cyrillic" -> code in 0x0400..0x052F
                "hebrew" -> code in 0x0590..0x05FF
                "greek" -> code in 0x0370..0x03FF
                "bengali" -> code in 0x0980..0x09FF
                "thai" -> code in 0x0E00..0x0E7F
                "georgian" -> code in 0x10A0..0x10FF || code in 0x1C90..0x1CBF
                "gujarati" -> code in 0x0A80..0x0AFF
                "gurmukhi" -> code in 0x0A00..0x0A7F
                "kannada" -> code in 0x0C80..0x0CFF
                "malayalam" -> code in 0x0D00..0x0D7F
                "tamil" -> code in 0x0B80..0x0BFF
                "telugu" -> code in 0x0C00..0x0C7F
                else -> false
            }
        }
        return matching.toDouble() / letters.toDouble() + (matching.coerceAtMost(500) * 0.0001)
    }

    fun bestScript(text: String): String = listOf(
        "latin", "chinese", "japanese", "korean", "devanagari", "arabic", "cyrillic",
        "hebrew", "greek", "bengali", "thai", "georgian", "gujarati", "gurmukhi",
        "kannada", "malayalam", "tamil", "telugu"
    ).maxByOrNull { score(it, text) }?.takeIf { score(it, text) > 0.0 } ?: "unknown"
}
