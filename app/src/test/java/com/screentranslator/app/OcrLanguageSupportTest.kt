package com.screentranslator.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrLanguageSupportTest {
    @Test fun persianAndArabicUseDownloadableOcrModels() {
        assertTrue(OcrLanguageSupport.isSupported("fa"))
        assertTrue(OcrLanguageSupport.isSupported("ar"))
        assertTrue(OcrLanguageSupport.requiresDownloadableModel("fa"))
        assertTrue(OcrLanguageSupport.requiresDownloadableModel("ar"))
        assertTrue(OcrLanguageSupport.tesseractModelCode("fa") == "fas")
        assertTrue(OcrLanguageSupport.tesseractModelCode("ar") == "ara")
    }

    @Test fun translationSupportIsNotMistakenForOcrSupport() {
        assertTrue(OcrLanguageSupport.isSupported("en"))
        assertFalse(OcrLanguageSupport.requiresDownloadableModel("en"))
        assertTrue(OcrLanguageSupport.isSupported("ur"))
        assertFalse(OcrLanguageSupport.isSupported("xx"))
    }
}
