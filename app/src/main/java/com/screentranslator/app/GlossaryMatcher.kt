package com.screentranslator.app

/** Unicode-aware, longest-phrase-first glossary matching. */
object GlossaryMatcher {
    data class Match(val start: Int, val endExclusive: Int, val source: String, val target: String)
    data class Segment(val text: String, val glossaryTarget: String? = null)

    fun exactMatch(entries: List<Pair<String, String>>, text: String): String? =
        entries.firstOrNull { it.first.equals(text.trim(), ignoreCase = true) }?.second

    fun findMatches(
        text: String,
        entries: List<Pair<String, String>>
    ): List<Match> {
        if (text.isEmpty() || entries.isEmpty()) return emptyList()
        val sorted = entries.filter { it.first.isNotBlank() && it.second.isNotBlank() }
            .sortedByDescending { it.first.length }
        val matches = mutableListOf<Match>()
        var cursor = 0
        while (cursor < text.length) {
            val candidate = sorted.firstNotNullOfOrNull { (source, target) ->
                if (cursor + source.length > text.length) return@firstNotNullOfOrNull null
                if (!text.regionMatches(cursor, source, 0, source.length, ignoreCase = true)) return@firstNotNullOfOrNull null
                val before = if (cursor > 0) text[cursor - 1] else null
                val afterIndex = cursor + source.length
                val after = if (afterIndex < text.length) text[afterIndex] else null
                val leftBoundary = before == null || !isWordChar(before) || !isWordChar(source.first())
                val rightBoundary = after == null || !isWordChar(after) || !isWordChar(source.last())
                if (leftBoundary && rightBoundary) Match(cursor, afterIndex, source, target) else null
            }
            if (candidate == null) cursor++ else {
                matches += candidate
                cursor = candidate.endExclusive
            }
        }
        return matches
    }

    fun split(text: String, entries: List<Pair<String, String>>): List<Segment> {
        val matches = findMatches(text, entries)
        if (matches.isEmpty()) return listOf(Segment(text))
        val result = mutableListOf<Segment>()
        var cursor = 0
        matches.forEach { match ->
            if (match.start > cursor) result += Segment(text.substring(cursor, match.start))
            result += Segment(text.substring(match.start, match.endExclusive), match.target)
            cursor = match.endExclusive
        }
        if (cursor < text.length) result += Segment(text.substring(cursor))
        return result
    }

    private fun isWordChar(char: Char): Boolean = char.isLetterOrDigit() || char == '_'
}
