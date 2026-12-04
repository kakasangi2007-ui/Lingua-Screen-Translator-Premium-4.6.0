package com.screentranslator.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GlossaryMatchingTest {
    @Test fun exactOverrideTrimsAndIgnoresCase() {
        val entries = listOf("Open the gate" to "دروازه را باز کن")
        assertEquals("دروازه را باز کن", GlossaryMatcher.exactMatch(entries, "  OPEN THE GATE  "))
    }
    @Test fun glossaryDoesNotApplyPartialPhraseMatches() {
        val entries = listOf("gate" to "دروازه")
        assertNull(GlossaryMatcher.exactMatch(entries, "open the gate"))
    }
}

class GlossaryPhraseMatchingTest {
    @Test fun replacesLongestPhraseFirstAndKeepsSurroundingText() {
        val segments = GlossaryMatcher.split(
            "The Dark Knight enters the city.",
            listOf("Dark" to "تاریک", "Dark Knight" to "شوالیه تاریکی")
        )
        assertEquals("The ", segments[0].text)
        assertEquals("شوالیه تاریکی", segments[1].glossaryTarget)
        assertEquals(" enters the city.", segments[2].text)
    }

    @Test fun doesNotReplaceInsideAnotherWord() {
        val matches = GlossaryMatcher.findMatches("gatekeeper and gate", listOf("gate" to "دروازه"))
        assertEquals(1, matches.size)
        assertEquals(15, matches.first().start)
    }

    @Test fun supportsUnicodeWordBoundaries() {
        // Both occurrences are standalone Persian words. The Persian comma is
        // a valid non-word boundary; the suffix in "سلامی" is not.
        val matches = GlossaryMatcher.findMatches("سلام دنیا، سلام", listOf("سلام" to "hello"))
        assertEquals(2, matches.size)
        assertEquals(listOf(0, 11), matches.map { it.start })
    }
}
