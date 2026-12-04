package com.screentranslator.app

import org.junit.Assert.assertTrue
import org.junit.Test

class OcrScriptDetectorTest {
    @Test fun scoresPersianTextAsArabicScript() {
        assertTrue(OcrScriptDetector.score("arabic", "سلام دنیا") > OcrScriptDetector.score("latin", "سلام دنیا"))
    }

    @Test fun scoresEnglishTextAsLatinScript() {
        assertTrue(OcrScriptDetector.score("latin", "Hello world") > OcrScriptDetector.score("arabic", "Hello world"))
    }

    @Test fun scoresKoreanTextAsHangul() {
        assertTrue(OcrScriptDetector.score("korean", "안녕하세요") > OcrScriptDetector.score("latin", "안녕하세요"))
    }

    @Test fun bestScriptRecognizesPersianAndDoesNotGuessForSymbols() {
        org.junit.Assert.assertEquals("arabic", OcrScriptDetector.bestScript("سلام دنیا"))
        org.junit.Assert.assertEquals("unknown", OcrScriptDetector.bestScript("1234 !!!"))
    }

    @Test fun recognizesIndicAndCyrillicScriptFamilies() {
        assertTrue(OcrScriptDetector.score("devanagari", "नमस्ते") > 0.0)
        assertTrue(OcrScriptDetector.score("cyrillic", "Привет") > 0.0)
        assertTrue(OcrScriptDetector.score("bengali", "বাংলা") > 0.0)
    }
}
