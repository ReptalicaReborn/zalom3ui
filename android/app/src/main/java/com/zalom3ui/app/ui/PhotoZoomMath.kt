package com.zalom3ui.app.ui

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// Pure math for the full-screen photo viewer, kept apart from Compose so it can be unit tested.

/** Largest decoded bitmap we ask for, well under Android's ~100 MB "too large bitmap" canvas limit. */
const val PHOTO_MAX_DECODE_BYTES = 32 * 1024 * 1024

/** Size the photo takes on screen with ContentScale.Fit: the largest fit inside the viewport, keeping the aspect ratio. */
fun fittedPhotoSize(contentW: Float, contentH: Float, viewportW: Float, viewportH: Float): Pair<Float, Float> {
    if (contentW <= 0f || contentH <= 0f || viewportW <= 0f || viewportH <= 0f) return viewportW to viewportH
    val fit = min(viewportW / contentW, viewportH / contentH)
    return contentW * fit to contentH * fit
}

/**
 * Pan limit for one axis. The image is [content] px long on this axis before zoom and [viewport] px is the
 * window. When the zoomed image is larger than the window you may pan until its edge meets the window edge; when it
 * is smaller it stays centred. Clamping to the window size instead of the image size let a wide photo be panned or
 * double-tapped completely off screen.
 */
fun maxPanForAxis(content: Float, viewport: Float, scale: Float): Float =
    max(0f, (content * scale - viewport) / 2f)

fun clampPan(value: Float, content: Float, viewport: Float, scale: Float): Float {
    if (scale <= 1f) return 0f
    val limit = maxPanForAxis(content, viewport, scale)
    return value.coerceIn(-limit, limit)
}

/**
 * Decode size for the viewer: enough pixels to stay sharp at [maxZoom], but never more than [maxBytes] of ARGB_8888,
 * keeping the aspect ratio of the viewport. The size is fixed, so zooming never makes Coil decode again.
 */
fun photoDecodeSize(
    viewportW: Int,
    viewportH: Int,
    maxZoom: Float = 2f,
    maxBytes: Int = PHOTO_MAX_DECODE_BYTES,
): Pair<Int, Int> {
    if (viewportW <= 0 || viewportH <= 0) return 0 to 0
    var w = viewportW * maxZoom
    var h = viewportH * maxZoom
    val bytes = w.toDouble() * h.toDouble() * 4.0
    if (bytes > maxBytes) {
        val k = sqrt(maxBytes / bytes).toFloat()
        w *= k
        h *= k
    }
    return max(1, w.toInt()) to max(1, h.toInt())
}
