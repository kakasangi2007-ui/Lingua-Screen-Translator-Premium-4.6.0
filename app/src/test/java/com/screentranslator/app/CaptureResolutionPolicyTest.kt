package com.screentranslator.app

import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureResolutionPolicyTest {
    @Test fun keepsPortraitAspectRatioWhenDownscaling() {
        val size = CaptureResolutionPolicy.fit(1080, 2400)
        assertEquals(864, size.width)
        assertEquals(1920, size.height)
    }

    @Test fun keepsLandscapeAspectRatioWhenDownscaling() {
        val size = CaptureResolutionPolicy.fit(2400, 1080)
        assertEquals(1920, size.width)
        assertEquals(864, size.height)
    }

    @Test fun doesNotUpscaleSmallDisplays() {
        val size = CaptureResolutionPolicy.fit(720, 1280)
        assertEquals(720, size.width)
        assertEquals(1280, size.height)
    }
}
