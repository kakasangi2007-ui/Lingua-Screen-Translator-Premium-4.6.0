package com.screentranslator.app

import android.graphics.Rect

/** OCR line plus coordinates in the bitmap that was submitted to the OCR engine. */
data class OcrOverlayLine(val text: String, val bounds: Rect)
