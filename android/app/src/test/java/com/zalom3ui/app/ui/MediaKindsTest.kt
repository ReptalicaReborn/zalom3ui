package com.zalom3ui.app.ui

import com.zalom3ui.app.data.Attachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaKindsTest {
    @Test
    fun gifWithRealGifIsAnimatedImage() {
        assertEquals(
            MediaRenderer.ANIMATED_IMAGE,
            mediaRenderer("gif", "https://cdn/a.gif?x=1", null, null),
        )
        assertEquals(MediaRenderer.ANIMATED_IMAGE, mediaRenderer("gif", "https://cdn/a.webp", null, null))
        // No extension on a CDN link: still an image, never guessed to be a video.
        assertEquals(MediaRenderer.ANIMATED_IMAGE, mediaRenderer("gif", "https://cdn/abc123", null, null))
    }

    @Test
    fun gifDeliveredAsMp4LoopsInline() {
        assertEquals(MediaRenderer.LOOPING_VIDEO, mediaRenderer("gif", "https://cdn/a.mp4", null, null))
        assertEquals(MediaRenderer.LOOPING_VIDEO, mediaRenderer("gif", "https://cdn/a.WEBM?sig=2", null, null))
    }

    @Test
    fun videoNamedAsGifIsAGif() {
        assertEquals(MediaRenderer.ANIMATED_IMAGE, mediaRenderer("video", "https://cdn/a.gif", null, null))
        assertEquals(MediaRenderer.LOOPING_VIDEO, mediaRenderer("video", "https://cdn/a.mp4", "funny.gif", null))
        assertEquals(MediaRenderer.LOOPING_VIDEO, mediaRenderer("video", "https://cdn/a.mp4", null, "GIF"))
    }

    @Test
    fun plainVideoAndPhotoKeepTheirRenderer() {
        assertEquals(MediaRenderer.VIDEO, mediaRenderer("video", "https://cdn/v.mp4", "holiday.mp4", "mp4"))
        assertEquals(MediaRenderer.PHOTO, mediaRenderer("photo", "https://cdn/p.jpg", null, null))
        assertNull(mediaRenderer("file", "https://cdn/a.gif", null, null))
        assertNull(mediaRenderer(null, null, null, null))
    }

    @Test
    fun gifPictureIsTheAnimatedFileOrThePoster() {
        val real = Attachment(kind = "gif", href = "https://cdn/a.gif", thumb = "https://cdn/t.jpg")
        assertEquals("https://cdn/a.gif", real.image)
        val noExt = Attachment(kind = "gif", href = "https://cdn/abc", thumb = "https://cdn/t.jpg")
        assertEquals("https://cdn/t.jpg", noExt.image)
        val clip = Attachment(kind = "gif", href = "https://cdn/a.mp4", thumb = "https://cdn/t.jpg")
        assertEquals("https://cdn/t.jpg", clip.image)
        // A looping clip without a poster has no picture (the bubble draws a placeholder), not the mp4 as an image.
        assertNull(Attachment(kind = "gif", href = "https://cdn/a.mp4").image)
        assertNull(Attachment(kind = "video", href = "https://cdn/v.mp4", thumb = "https://cdn/t.jpg").image)
        assertTrue(clip.hasRenderableMedia())
        assertTrue(Attachment(kind = "gif", href = "https://cdn/a.mp4").hasRenderableMedia())
    }

    @Test
    fun autoplayWaitsForTapWithReducedMotionOrSaver() {
        assertTrue(shouldAutoplayGif(reducedMotion = false, holdBack = false, tapped = false))
        assertFalse(shouldAutoplayGif(reducedMotion = true, holdBack = false, tapped = false))
        assertFalse(shouldAutoplayGif(reducedMotion = false, holdBack = true, tapped = false))
        assertTrue(shouldAutoplayGif(reducedMotion = true, holdBack = true, tapped = true))
    }

    @Test
    fun audioFilesByExtensionOrMime() {
        assertTrue(isAudioFile("mp3", null, null))
        assertTrue(isAudioFile("M4A", null, null))
        assertTrue(isAudioFile(null, "Song.OPUS", null))
        assertTrue(isAudioFile(null, null, "https://cdn/f/track.flac?dl=1"))
        assertTrue(isAudioFile(".amr", null, null))
        assertTrue(isAudioFile(null, "noext", null, mime = "audio/mpeg"))
        assertFalse(isAudioFile("pdf", "Report.pdf", "https://cdn/r.pdf"))
        assertFalse(isAudioFile("mp4", "clip.mp4", null))
        assertFalse(isAudioFile(null, null, null))
    }

    @Test
    fun streamableAudioNeedsAFileKindAndWebLink() {
        assertTrue(Attachment(kind = "file", title = "a.mp3", href = "https://cdn/a").isStreamableAudio())
        assertFalse(Attachment(kind = "file", title = "a.mp3", href = "content://x/a").isStreamableAudio())
        assertFalse(Attachment(kind = "voice", href = "https://cdn/a.aac").isStreamableAudio())
    }

    @Test
    fun tapOnVideoPreviewAlwaysReachesTheVideo() {
        // Photos: a held-back preview loads on the first tap, a failed one retries.
        assertEquals(FrameTap.LOAD_PREVIEW, frameTap(blocked = true, failed = false, passThrough = false))
        assertEquals(FrameTap.RETRY_PREVIEW, frameTap(blocked = false, failed = true, passThrough = false))
        assertEquals(FrameTap.OPEN, frameTap(blocked = false, failed = false, passThrough = false))
        // Videos: the same states no longer swallow the tap.
        assertEquals(FrameTap.LOAD_PREVIEW_AND_OPEN, frameTap(blocked = true, failed = false, passThrough = true))
        assertEquals(FrameTap.OPEN, frameTap(blocked = false, failed = true, passThrough = true))
    }

    @Test
    fun gifSlotPoolCapsPlayersAndEvictsOnlyOnTap() {
        val pool = GifSlotPool(max = 2)
        assertTrue(pool.acquire("a"))
        assertTrue(pool.acquire("b"))
        assertFalse(pool.acquire("c"))
        assertTrue(pool.acquire("a"))
        assertEquals(2, pool.size)
        // An explicit tap takes a slot from the oldest.
        assertTrue(pool.acquire("c", force = true))
        assertFalse(pool.holds("a"))
        assertTrue(pool.holds("b") && pool.holds("c"))
        pool.release("b")
        assertTrue(pool.acquire("d"))
        assertEquals(2, pool.size)
    }
}
