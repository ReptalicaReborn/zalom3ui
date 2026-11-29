package com.zalom3ui.app.ui

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Which GIF bubbles are playing right now (at most two), shared by every chat on screen. */
private object GifSlots {
    private val pool = GifSlotPool(max = 2)

    // Read in composition so a bubble re-checks when a slot frees up or is taken from it.
    var version by mutableIntStateOf(0)
        private set

    fun holds(id: Any): Boolean {
        version
        return pool.holds(id)
    }

    fun acquire(id: Any, force: Boolean = false) {
        if (pool.acquire(id, force)) version++
        else if (force) version++
    }

    fun release(id: Any) {
        pool.release(id)
        version++
    }
}

/**
 * A GIF that Zalo delivered as a video file. Looks and acts like a GIF: the poster shows at once, then the clip
 * plays inline, muted and looping, with no play button or controls; a tap opens it full screen. It only plays
 * while the bubble is composed and the app is in the foreground, and only two play at a time. With reduced
 * motion or a held-back data saver it waits for a tap to start.
 */
@Composable
internal fun GifVideoBubble(
    videoUrl: String,
    poster: String?,
    aspect: Float,
    edgeToEdge: Boolean,
    sizeBytes: Long?,
    onOpen: () -> Unit,
) {
    val saver = LocalDataSaver.current
    val reducedMotion = LocalReducedMotion.current
    var tapped by remember(videoUrl) { mutableStateOf(false) }
    val autoplay = shouldAutoplayGif(reducedMotion, saver.holdBack, tapped)

    val token = remember { Any() }
    DisposableEffect(token) { onDispose { GifSlots.release(token) } }
    LaunchedEffect(autoplay, GifSlots.version) {
        if (autoplay && !GifSlots.holds(token)) GifSlots.acquire(token)
    }

    // A backgrounded app must not keep decoding.
    var resumed by remember { mutableStateOf(true) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) resumed = false
            if (event == Lifecycle.Event.ON_START) resumed = true
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val playing = autoplay && resumed && GifSlots.holds(token)

    // First tap on a waiting GIF (reduced motion, saver) starts it; once it is meant to run, a tap opens it.
    val onTap = {
        if (autoplay) {
            onOpen()
        } else {
            tapped = true
            GifSlots.acquire(token, force = true)
        }
    }

    val layer: @Composable BoxScope.() -> Unit = {
        if (playing) {
            LoopingSurface(videoUrl)
            // The video view must not eat taps (it would also fight the list's scrolling), so a clear layer takes them.
            Box(
                Modifier
                    .matchParentSize()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTap),
            )
        }
    }
    if (poster != null) {
        // The saver's tap-to-load placeholder and retries are MediaFrame's; a tap there also starts the GIF.
        MediaFrame(
            url = poster,
            aspect = aspect,
            edgeToEdge = edgeToEdge,
            sizeBytes = sizeBytes,
            passThroughTaps = true,
            onClick = onTap,
            overlay = layer,
        )
    } else {
        Box(mediaFrameModifier(edgeToEdge, aspect).clickable(onClick = onTap)) {
            MediaPlaceholder()
            layer()
        }
    }
}

/** A muted, looping video drawn to fill (crop) its parent. Invisible until its first frame so the poster shows through. */
@Composable
private fun LoopingSurface(url: String) {
    val controller = remember(url) { VideoController(url, loop = true, muted = true) }
    DisposableEffect(controller) {
        controller.start()
        onDispose { controller.release() }
    }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val vw = controller.videoWidth
        val vh = controller.videoHeight
        val sizeMod = if (vw > 0 && vh > 0) {
            val frameW = with(density) { maxWidth.toPx() }
            val frameH = with(density) { maxHeight.toPx() }
            val scale = maxOf(frameW / vw, frameH / vh)
            with(density) { Modifier.requiredSize((vw * scale).toDp(), (vh * scale).toDp()) }
        } else {
            Modifier.fillMaxSize()
        }
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        private var surface: Surface? = null

                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                            val s = Surface(st)
                            surface = s
                            controller.setSurface(s)
                        }

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            controller.detachSurfaceBlocking()
                            surface?.release()
                            surface = null
                            return true
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                    }
                }
            },
            modifier = sizeMod.alpha(if (controller.firstFrame) 1f else 0f),
        )
    }
}
