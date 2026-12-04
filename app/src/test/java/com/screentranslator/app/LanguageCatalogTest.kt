package com.screentranslator.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageCatalogTest {
    @Test
    fun catalogContainsAtLeast59UniqueLanguages() {
        val codes = LanguageCatalog.all.map { it.code }
        assertTrue("Expected at least 59 languages, found ${codes.size}", codes.size >= 59)
        assertEquals(codes.size, codes.toSet().size)
    }

    @Test
    fun defaultsArePresent() {
        assertTrue(LanguageCatalog.all.contains(LanguageCatalog.defaultSource))
        assertTrue(LanguageCatalog.all.contains(LanguageCatalog.defaultTarget))
    }
}
