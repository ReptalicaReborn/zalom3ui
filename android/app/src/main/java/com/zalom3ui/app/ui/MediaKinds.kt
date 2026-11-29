package com.zalom3ui.app.ui

import com.zalom3ui.app.data.Attachment

/** How a photo, GIF, video or audio attachment is drawn. Decided here so the rules are testable. */
internal enum class MediaRenderer {
    /** A still picture. */
    PHOTO,

    /** A real .gif / animated .webp: Coil's animated decoder plays it. */
    ANIMATED_IMAGE,

    /** A GIF delivered as a video file (.mp4 etc): played inline, muted and looping, with no controls. */
    LOOPING_VIDEO,

    /** A normal video: poster with a play button, opens the player. */
    VIDEO,
}

private val VIDEO_EXTS = setOf("mp4", "m4v", "mov", "webm", "3gp", "mkv")
private val ANIMATED_IMAGE_EXTS = setOf("gif", "webp")

/** Audio sent as a file. Only formats Android's MediaPlayer plays (no wma). */
private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "amr", "awb", "mka")

/** Lower-case extension of a URL or file name, ignoring query and fragment; "" when it has none. */
internal fun mediaExtension(value: String?): String {
    val last = value.orEmpty().substringBefore('?').substringBefore('#').substringAfterLast('/')
    val ext = last.substringAfterLast('.', "").lowercase()
    return if (ext.length in 1..5 && ext.all { it.isLetterOrDigit() }) ext else ""
}

/** Zalo labels some GIFs as videos; the clip's own URL, name or extension is the only reliable hint. */
private fun namesAGif(href: String?, title: String?, fileExt: String?): Boolean =
    mediaExtension(href) == "gif" || mediaExtension(title) == "gif" || fileExt?.trim()?.lowercase() == "gif"

/** The renderer for a message attachment of [kind], or null for kinds that aren't photo/GIF/video. */
internal fun mediaRenderer(kind: String?, href: String?, title: String?, fileExt: String?): MediaRenderer? {
    val gif = when (kind) {
        "gif" -> true
        "video" -> namesAGif(href, title, fileExt)
        else -> false
    }
    return when {
        gif -> if (mediaExtension(href) in VIDEO_EXTS) MediaRenderer.LOOPING_VIDEO else MediaRenderer.ANIMATED_IMAGE
        kind == "photo" -> MediaRenderer.PHOTO
        kind == "video" -> MediaRenderer.VIDEO
        else -> null
    }
}

internal fun Attachment.renderer(): MediaRenderer? = mediaRenderer(kind, href, title, fileExt)

/** Whether this is a GIF, however Zalo labelled it. */
internal fun Attachment.isGifLike(): Boolean =
    renderer().let { it == MediaRenderer.ANIMATED_IMAGE || it == MediaRenderer.LOOPING_VIDEO }

/**
 * The picture a GIF bubble shows: the animated file itself when the link is a .gif/.webp (the thumbnail would be
 * a still), otherwise the thumbnail, which for a looping video is only its poster.
 */
internal fun gifImageUrl(renderer: MediaRenderer?, remoteHref: String?, remoteThumb: String?): String? = when (renderer) {
    MediaRenderer.LOOPING_VIDEO -> remoteThumb
    else -> remoteHref.takeIf { mediaExtension(it) in ANIMATED_IMAGE_EXTS } ?: remoteThumb ?: remoteHref
}

/** [Attachment.image] for a GIF, or null when [a] is not a GIF (a plain video has no still image). */
internal fun gifPictureOf(a: Attachment): String? {
    val r = a.renderer()
    return if (r == MediaRenderer.ANIMATED_IMAGE || r == MediaRenderer.LOOPING_VIDEO) {
        gifImageUrl(r, a.remoteHref, a.remoteThumb)
    } else {
        null
    }
}

/** Whether a GIF should start moving by itself: not with reduced motion or a held-back saver, unless tapped. */
internal fun shouldAutoplayGif(reducedMotion: Boolean, holdBack: Boolean, tapped: Boolean): Boolean =
    tapped || (!reducedMotion && !holdBack)

/** Whether a file attachment is audio, by extension (file name, URL or [fileExt]) or MIME type. */
internal fun isAudioFile(fileExt: String?, title: String?, href: String?, mime: String? = null): Boolean {
    if (mime?.trim()?.lowercase()?.startsWith("audio/") == true) return true
    val ext = fileExt?.trim()?.trimStart('.')?.lowercase().orEmpty()
    return ext in AUDIO_EXTS || mediaExtension(title) in AUDIO_EXTS || mediaExtension(href) in AUDIO_EXTS
}

/** An audio file the inline player can stream (it needs a web link). */
internal fun Attachment.isStreamableAudio(): Boolean =
    kind == "file" && remoteHref != null && isAudioFile(fileExt, title, href)

/** What a tap on a photo-style frame does. */
internal enum class FrameTap { LOAD_PREVIEW, RETRY_PREVIEW, OPEN, LOAD_PREVIEW_AND_OPEN }

/**
 * The preview picture of a video is only decoration, so a tap on a video must never stop at it: with
 * [passThrough] a held-back or failed preview no longer swallows the tap that was meant to open the video.
 */
internal fun frameTap(blocked: Boolean, failed: Boolean, passThrough: Boolean): FrameTap = when {
    blocked -> if (passThrough) FrameTap.LOAD_PREVIEW_AND_OPEN else FrameTap.LOAD_PREVIEW
    failed -> if (passThrough) FrameTap.OPEN else FrameTap.RETRY_PREVIEW
    else -> FrameTap.OPEN
}

/** At most [max] looping GIF videos run at once; the rest keep their poster. */
internal class GifSlotPool(private val max: Int) {
    private val holders = ArrayDeque<Any>()

    fun holds(id: Any): Boolean = id in holders

    /** Takes a slot if one is free, or (with [force], for an explicit tap) evicts the oldest holder. */
    fun acquire(id: Any, force: Boolean = false): Boolean {
        if (id in holders) return true
        if (holders.size >= max) {
            if (!force) return false
            holders.removeFirst()
        }
        holders.addLast(id)
        return true
    }

    fun release(id: Any) {
        holders.remove(id)
    }

    val size: Int get() = holders.size
}
