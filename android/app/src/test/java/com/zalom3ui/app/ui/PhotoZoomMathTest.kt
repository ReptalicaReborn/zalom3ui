package com.zalom3ui.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoZoomMathTest {
    @Test
    fun fitsWidePhotoToViewportWidth() {
        val (w, h) = fittedPhotoSize(2000f, 1000f, 1000f, 2400f)
        assertEquals(1000f, w, 0.01f)
        assertEquals(500f, h, 0.01f)
    }

    @Test
    fun wideFlatPhotoCannotBePannedOffScreen() {
        // 1000x500 photo in a 1000x2400 window at 2.5x is 1250 tall: shorter than the window, so it stays centred.
        assertEquals(0f, clampPan(1800f, 500f, 2400f, 2.5f), 0f)
        // Horizontally it is 2500 wide in a 1000 window: may pan 750 either way.
        assertEquals(750f, clampPan(5000f, 1000f, 1000f, 2.5f), 0.01f)
        assertEquals(-750f, clampPan(-5000f, 1000f, 1000f, 2.5f), 0.01f)
    }

    @Test
    fun noPanAtOrBelowOneX() {
        assertEquals(0f, clampPan(100f, 1000f, 1000f, 1f), 0f)
    }

    @Test
    fun decodeSizeStaysUnderByteLimit() {
        val (w, h) = photoDecodeSize(1440, 3200, maxZoom = 4f)
        assertTrue(w.toLong() * h * 4 <= PHOTO_MAX_DECODE_BYTES)
        assertEquals(1440f / 3200f, w.toFloat() / h, 0.01f)
    }

    @Test
    fun decodeSizeIsUnchangedWhenSmall() {
        assertEquals(720 to 1280, photoDecodeSize(360, 640, maxZoom = 2f))
    }

    @Test
    fun decodeSizeHandlesEmptyViewport() {
        assertEquals(0 to 0, photoDecodeSize(0, 0))
    }
}
