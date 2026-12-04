package com.screentranslator.app

/** Pure sentence-aware chunker for providers with strict per-request character limits. */
object MyMemoryChunker {
    fun split(text: String, maxChars: Int): List<String> {
        require(maxChars > 0) { "maxChars must be positive" }
        if (text.length <= maxChars) return listOf(text)
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + maxChars, text.length)
            if (end < text.length) {
                val lowerBound = start + maxChars / 2
                val sentenceBoundaries = listOf('.', '!', '?', ';', ':', '\n', '。', '！', '？')
                val sentenceEnd = sentenceBoundaries.map { text.lastIndexOf(it, end - 1) }
                    .filter { it >= lowerBound }.maxOrNull()
                val whitespaceEnd = text.lastIndexOf(' ', end - 1).takeIf { it >= lowerBound }
                val boundary = sentenceEnd ?: whitespaceEnd
                if (boundary != null) end = boundary + 1
            }
            if (end <= start) end = minOf(start + maxChars, text.length)
            chunks += text.substring(start, end)
            start = end
        }
        return chunks
    }
}
