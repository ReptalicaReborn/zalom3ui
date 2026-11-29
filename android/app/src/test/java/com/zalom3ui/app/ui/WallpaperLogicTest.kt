package com.zalom3ui.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WallpaperLogicTest {
    @Test fun noSettingsMeansNoWallpaper() {
        assertNull(effectiveWallpaper(null, null))
    }

    @Test fun globalAppliesWhenChatHasNoChoice() {
        assertEquals("wp_1_0.jpg", effectiveWallpaper("wp_1_0.jpg", null))
    }

    @Test fun chatFileOverridesGlobal() {
        assertEquals("wp_2_0.jpg", effectiveWallpaper("wp_1_0.jpg", ChatWallpaperChoice.File("wp_2_0.jpg")))
        assertEquals("wp_2_0.jpg", effectiveWallpaper(null, ChatWallpaperChoice.File("wp_2_0.jpg")))
    }

    @Test fun chatNoneHidesGlobal() {
        assertNull(effectiveWallpaper("wp_1_0.jpg", ChatWallpaperChoice.None))
    }

    @Test fun choiceRoundTrips() {
        assertNull(decodeChoice(null))
        assertNull(decodeChoice(""))
        assertEquals(ChatWallpaperChoice.None, decodeChoice(encodeChoice(ChatWallpaperChoice.None)))
        val f = ChatWallpaperChoice.File("wp_3_1.jpg")
        assertEquals(f, decodeChoice(encodeChoice(f)))
    }

    @Test fun fileNamesAreUnique() {
        assertNotEquals(wallpaperFileName(5, 0), wallpaperFileName(5, 1))
        assertNotEquals(wallpaperFileName(5, 0), wallpaperFileName(6, 0))
    }

    @Test fun cleanupKeepsUsedAndForeignFiles() {
        val onDisk = listOf("wp_1_0.jpg", "wp_2_0.jpg", "wp_3_0.jpg", "notes.txt", "wp_4_0.tmp")
        val unused = unusedWallpaperFiles(onDisk, listOf("wp_1_0.jpg", null, "wp_3_0.jpg"))
        assertEquals(listOf("wp_2_0.jpg"), unused)
    }

    @Test fun cleanupWithNothingInUseRemovesAllOurs() {
        assertEquals(listOf("wp_1_0.jpg"), unusedWallpaperFiles(listOf("wp_1_0.jpg", "x.jpg"), emptyList()))
    }

    @Test fun dimIsClamped() {
        assertEquals(0, clampDimPercent(-5))
        assertEquals(40, clampDimPercent(40))
        assertEquals(70, clampDimPercent(99))
    }

    @Test fun sampleSizeStaysAtLeastTarget() {
        assertEquals(1, wallpaperSampleSize(1080, 2400, 1080, 2400))
        assertEquals(2, wallpaperSampleSize(4000, 8000, 1080, 2400))
        assertEquals(4, wallpaperSampleSize(5000, 10000, 1080, 2400))
        assertEquals(1, wallpaperSampleSize(1500, 3000, 1080, 2400))
        assertEquals(1, wallpaperSampleSize(0, 0, 1080, 2400))
    }
}
