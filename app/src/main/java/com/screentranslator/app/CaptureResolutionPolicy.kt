package com.screentranslator.app

/** Keeps the display aspect ratio while bounding the largest capture dimension. */
object CaptureResolutionPolicy {
    data class Size(val width: Int, val height: Int)

    fun fit(width: Int, height: Int, maxDimension: Int = 1920): Size {
        require(width > 0 && height > 0) { "Display dimensions must be positive" }
        require(maxDimension > 0) { "Maximum dimension must be positive" }
        val scale = minOf(1.0, maxDimension.toDouble() / maxOf(width, height).toDouble())
        return Size(
            (width * scale).toInt().coerceAtLeast(1),
            (height * scale).toInt().coerceAtLeast(1)
        )
    }
}
