package com.screentranslator.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTextFingerprintTest {
    @Test fun whitespaceAndCaseDoNotChangeFingerprint() {
        assertEquals(ScreenTextFingerprint.of("Hello   WORLD"), ScreenTextFingerprint.of(" hello\nworld "))
    }
    @Test fun changedTextChangesFingerprint() {
        assertNotEquals(ScreenTextFingerprint.of("Hello"), ScreenTextFingerprint.of("Goodbye"))
    }
    @Test fun downloadableScriptsAreReportedAsSupported() {
        assertTrue(OcrLanguageSupport.isSupported("en"))
        assertTrue(OcrLanguageSupport.isSupported("ja"))
        assertTrue(OcrLanguageSupport.isSupported("fa"))
        assertTrue(OcrLanguageSupport.isSupported("ar"))
        assertTrue(OcrLanguageSupport.requiresDownloadableModel("fa"))
        assertTrue(OcrLanguageSupport.requiresDownloadableModel("ar"))
    }
}
