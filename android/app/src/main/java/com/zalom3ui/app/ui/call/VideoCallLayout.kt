@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.zalom3ui.app.ui.call

import android.graphics.Outline
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewOutlineProvider
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface as M3Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.zalom3ui.app.call.CallRecordingController
import com.zalom3ui.app.ui.Avatar
import com.zalom3ui.app.ui.LocalFoldableLayout
import com.zalom3ui.app.ui.adaptivePipSize
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val SELF_MARGIN = 12.dp
private val SELF_CORNER_RADIUS = 16.dp
private val SELF_TOP_INSET = 72.dp
private val SELF_BOTTOM_INSET = 104.dp

/**
 * A connected video call: the other side full screen (their avatar while their camera is off), our own picture in a small
 * rounded corner-snapping window that can be dragged, and an expressive floating toolbar along the bottom.
 */
@Composable
internal fun VideoCallLayout(
    state: CallScreenState,
    onHangUp: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleCamera: () -> Unit,
    onSwitchCamera: () -> Unit,
    onRemoteSurface: (Surface?) -> Unit,
    onPreviewSurface: (Surface?) -> Unit,
) {
    val showRemote = state.peerCameraOn
    val rec by CallRecordingController.state.collectAsState()
    val scheme = MaterialTheme.colorScheme
    val onVideo = if (showRemote) Color.White else scheme.onSurface
    var chromeVisible by remember { mutableStateOf(true) }
    val showChrome = !showRemote || chromeVisible
    val layout = LocalFoldableLayout.current
    val hingeTopDp = layout.hingeTopPaneHeightDp
    val compact = layout.isCoverScreen || layout.isNarrowWidth

    @Composable
    fun CallToolbar() {
        val btnSize = if (compact) 40.dp else 48.dp
        val iconSize = if (compact) 20.dp else 22.dp
        val gap = if (compact) 4.dp else 8.dp
        val hangW = if (compact) 52.dp else 64.dp
        val hangH = if (compact) 40.dp else 48.dp
        HorizontalFloatingToolbar(
            expanded = true,
            modifier = if (showRemote) {
                Modifier.border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            } else {
                Modifier
            },
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
                toolbarContainerColor = if (showRemote) Color(0xFF14161A).copy(alpha = 0.78f) else scheme.surfaceContainerHigh,
                toolbarContentColor = if (showRemote) Color.White else scheme.onSurface,
            ),
            contentPadding = PaddingValues(horizontal = if (compact) 6.dp else 10.dp, vertical = if (compact) 6.dp else 8.dp),
            shape = CircleShape,
            expandedShadowElevation = if (showRemote) 0.dp else FloatingToolbarDefaults.ContainerExpandedElevation,
        ) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundButton(
                    if (state.muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                    if (state.muted) "Unmute" else "Mute",
                    state.muted,
                    showRemote,
                    onToggleMute,
                    size = btnSize,
                    iconSize = iconSize,
                )
                RoundButton(
                    if (state.cameraOn) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                    if (state.cameraOn) "Camera off" else "Camera on",
                    !state.cameraOn,
                    showRemote,
                    onToggleCamera,
                    size = btnSize,
                    iconSize = iconSize,
                )
                if (state.cameraOn) {
                    RoundButton(
                        Icons.Filled.Cameraswitch,
                        "Switch camera",
                        false,
                        showRemote,
                        onSwitchCamera,
                        size = btnSize,
                        iconSize = iconSize,
                    )
                }
                RoundButton(
                    if (state.speakerOn) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                    "Speaker",
                    state.speakerOn,
                    showRemote,
                    onToggleSpeaker,
                    size = btnSize,
                    iconSize = iconSize,
                )
                if (rec.available) {
                    RoundButton(
                        Icons.Filled.FiberManualRecord,
                        if (rec.recording) "Stop recording" else "Record",
                        rec.recording,
                        showRemote,
                        CallRecordingController::toggle,
                        size = btnSize,
                        iconSize = iconSize,
                    )
                }
                M3Surface(
                    onClick = onHangUp,
                    modifier = Modifier.size(width = hangW, height = hangH),
                    shape = CircleShape,
                    color = scheme.error,
                    contentColor = scheme.onError,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.CallEnd, contentDescription = "Hang up", modifier = Modifier.size(if (compact) 20.dp else 24.dp))
                    }
                }
            }
        }
    }

    if (hingeTopDp != null) {
        // Tabletop / Flex mode: remote video + self-view above the hinge, caller details and persistent toolbar below.
        Column(
            Modifier
                .fillMaxSize()
                .background(if (showRemote) Color.Black else scheme.surface),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(hingeTopDp.dp)
                    .background(if (showRemote) Color.Black else scheme.surface),
            ) {
                if (showRemote) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        VideoSurface(Modifier.aspectRatio(state.remoteAspect ?: DEFAULT_ASPECT), overlay = false, onSurface = onRemoteSurface)
                    }
                } else {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Avatar(name = state.name, url = state.avatar.orEmpty(), key = state.callerId.ifEmpty { state.name }, isGroup = false, size = 104.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("Camera off", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                    }
                }
                if (state.cameraOn) SelfView(chromeVisible = false, onSurface = onPreviewSurface)
            }
            if (layout.hingeGapHeightDp > 0f) {
                Spacer(Modifier.height(layout.hingeGapHeightDp.dp))
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(if (showRemote) Color(0xFF101216) else scheme.surfaceContainerLow)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        state.name.ifBlank { "Unknown" },
                        style = MaterialTheme.typography.titleLarge,
                        color = onVideo,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        callStatusText(state),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = if (showRemote) Color.White.copy(alpha = 0.85f) else scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    RecordingIndicator(Modifier.padding(top = 6.dp), color = if (showRemote) Color(0xFFFF6B66) else Color(0xFFE53935))
                    state.notice?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (showRemote) Color.White else scheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                CallToolbar()
            }
        }
        return
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(if (showRemote) Color.Black else scheme.surface)
            .pointerInput(showRemote) {
                detectTapGestures {
                    if (showRemote) chromeVisible = !chromeVisible
                }
            },
    ) {
        if (showRemote) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                VideoSurface(Modifier.aspectRatio(state.remoteAspect ?: DEFAULT_ASPECT), overlay = false, onSurface = onRemoteSurface)
            }
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Avatar(
                    name = state.name,
                    url = state.avatar.orEmpty(),
                    key = state.callerId.ifEmpty { state.name },
                    isGroup = false,
                    size = if (layout.isCoverScreen) 72.dp else 128.dp,
                )
                Spacer(Modifier.height(if (layout.isCoverScreen) 8.dp else 12.dp))
                Text("Camera off", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
        }

        AnimatedVisibility(
            visible = showChrome,
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) +
                slideInVertically(MaterialTheme.motionScheme.fastEffectsSpec()) { -it / 2 },
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
                slideOutVertically(MaterialTheme.motionScheme.fastEffectsSpec()) { -it / 2 },
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (showRemote) {
                            Modifier.background(
                                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.58f), Color.Transparent)),
                            )
                        } else {
                            Modifier
                        },
                    ),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                        .padding(
                            top = if (compact) 8.dp else 16.dp,
                            bottom = if (compact) 12.dp else 28.dp,
                            start = if (compact) 12.dp else 24.dp,
                            end = if (compact) 12.dp else 24.dp,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        state.name.ifBlank { "Unknown" },
                        style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                        color = onVideo,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        callStatusText(state),
                        style = if (compact) MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum") else MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = if (showRemote) Color.White.copy(alpha = 0.85f) else scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    RecordingIndicator(Modifier.padding(top = if (compact) 2.dp else 6.dp), color = if (showRemote) Color(0xFFFF6B66) else Color(0xFFE53935))
                }
            }
        }

        if (state.cameraOn) SelfView(chromeVisible = showChrome, onSurface = onPreviewSurface)

        AnimatedVisibility(
            visible = showChrome,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()) +
                slideInVertically(MaterialTheme.motionScheme.fastEffectsSpec()) { it / 2 },
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
                slideOutVertically(MaterialTheme.motionScheme.fastEffectsSpec()) { it / 2 },
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (showRemote) {
                            Modifier.background(
                                Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))),
                            )
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(
                            top = if (compact) 12.dp else 28.dp,
                            bottom = if (compact) 10.dp else 20.dp,
                            start = if (compact) 8.dp else 12.dp,
                            end = if (compact) 8.dp else 12.dp,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 12.dp),
                ) {
                    state.notice?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (showRemote) Color.White else scheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                    CallToolbar()
                }
            }
        }
    }
}

/**
 * Snaps a PiP window position to the nearest of the 4 safe corners inside `[0, maxX] × [topInset, maxY - bottomInset]`.
 * Handles overlapping insets or degenerate zero-size bounds safely without throwing or inverting coordinates.
 */
internal fun snapPipCorner(
    x: Float,
    y: Float,
    maxX: Float,
    maxY: Float,
    topInset: Float,
    bottomInset: Float,
): Pair<Float, Float> {
    val safeMaxX = if (maxX.isFinite()) maxX.coerceAtLeast(0f) else 0f
    val safeMaxY = if (maxY.isFinite()) maxY.coerceAtLeast(0f) else 0f
    val safeTop = if (topInset.isFinite()) topInset.coerceIn(0f, safeMaxY) else 0f
    val safeBottomInset = if (bottomInset.isFinite()) bottomInset.coerceAtLeast(0f) else 0f
    val safeBottom = (safeMaxY - safeBottomInset).coerceIn(0f, safeMaxY)
    val topY: Float
    val bottomY: Float
    if (safeTop <= safeBottom) {
        topY = safeTop
        bottomY = safeBottom
    } else {
        val midY = ((safeTop + safeBottom) / 2f).coerceIn(0f, safeMaxY)
        topY = midY
        bottomY = midY
    }
    val clampedX = if (x.isFinite()) x.coerceIn(0f, safeMaxX) else safeMaxX
    val clampedY = if (y.isFinite()) y.coerceIn(0f, safeMaxY) else topY
    val snapX = if (clampedX <= safeMaxX / 2f) 0f else safeMaxX
    val snapY = if (clampedY <= (topY + bottomY) / 2f) topY else bottomY
    return snapX to snapY
}

/** Our own picture, top right to begin with; drag it and it springs cleanly to the nearest safe corner. */
@Composable
private fun SelfView(chromeVisible: Boolean, onSurface: (Surface?) -> Unit) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Offset>()
    val pipShape = remember { RoundedCornerShape(SELF_CORNER_RADIUS) }
    val layout = LocalFoldableLayout.current
    val (pipWidth, pipHeight) = adaptivePipSize(layout.widthDp, layout.heightDp)
    val topInsetDp = if (layout.isCoverScreen) 44.dp else SELF_TOP_INSET
    val bottomInsetDp = if (layout.isCoverScreen) 68.dp else SELF_BOTTOM_INSET
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(SELF_MARGIN)) {
        val maxX = with(density) { (maxWidth - pipWidth).toPx() }.coerceAtLeast(0f)
        val maxY = with(density) { (maxHeight - pipHeight).toPx() }.coerceAtLeast(0f)
        val topInset = if (chromeVisible) with(density) { topInsetDp.toPx() } else 0f
        val bottomInset = if (chromeVisible) with(density) { bottomInsetDp.toPx() } else 0f
        // Starts below the header, at the right edge.
        val initial = snapPipCorner(maxX, topInset, maxX, maxY, topInset, bottomInset)
        val pos = remember { Animatable(Offset(initial.first, initial.second), Offset.VectorConverter) }
        var hasLaidOut by remember { mutableStateOf(false) }

        LaunchedEffect(maxX, maxY, topInset, bottomInset) {
            if (maxX <= 0f && maxY <= 0f) return@LaunchedEffect
            if (!hasLaidOut) {
                hasLaidOut = true
                pos.snapTo(Offset(initial.first, initial.second))
            } else {
                val (sx, sy) = snapPipCorner(pos.value.x, pos.value.y, maxX, maxY, topInset, bottomInset)
                pos.animateTo(Offset(sx, sy), animationSpec = spatialSpec)
            }
        }

        Box(
            Modifier
                .offset { IntOffset(pos.value.x.roundToInt(), pos.value.y.roundToInt()) }
                .size(pipWidth, pipHeight)
                .clip(pipShape)
                .pointerInput(maxX, maxY, topInset, bottomInset) {
                    var dragPos = pos.value
                    detectDragGestures(
                        onDragStart = { dragPos = pos.value },
                        onDragEnd = {
                            val (sx, sy) = snapPipCorner(dragPos.x, dragPos.y, maxX, maxY, topInset, bottomInset)
                            scope.launch { pos.animateTo(Offset(sx, sy), animationSpec = spatialSpec) }
                        },
                        onDragCancel = {
                            val (sx, sy) = snapPipCorner(dragPos.x, dragPos.y, maxX, maxY, topInset, bottomInset)
                            scope.launch { pos.animateTo(Offset(sx, sy), animationSpec = spatialSpec) }
                        },
                        onDrag = { change, drag ->
                            change.consume()
                            dragPos = Offset(
                                (dragPos.x + drag.x).coerceIn(0f, maxX),
                                (dragPos.y + drag.y).coerceIn(0f, maxY),
                            )
                            scope.launch { pos.snapTo(dragPos) }
                        },
                    )
                },
        ) {
            VideoSurface(Modifier.fillMaxSize(), overlay = true, onSurface = onSurface)
            Box(Modifier.matchParentSize().border(1.dp, Color.White.copy(alpha = 0.30f), pipShape))
        }
    }
}

/** A SurfaceView whose surface is handed to [onSurface] while it exists (null when it is destroyed). */
@Composable
private fun VideoSurface(modifier: Modifier, overlay: Boolean, onSurface: (Surface?) -> Unit) {
    val current by rememberUpdatedState(onSurface)
    val radiusPx = with(LocalDensity.current) { SELF_CORNER_RADIUS.toPx() }
    var surfaceView by remember { mutableStateOf<SurfaceView?>(null) }
    val callback = remember {
        object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = current(holder.surface)

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

            override fun surfaceDestroyed(holder: SurfaceHolder) = current(null)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            surfaceView?.holder?.removeCallback(callback)
            current(null)
        }
    }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            SurfaceView(context).apply {
                // Above the other side's picture, which is a SurfaceView too.
                if (overlay) {
                    setZOrderMediaOverlay(true)
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                        }
                    }
                    clipToOutline = true
                }
                holder.addCallback(callback)
                surfaceView = this
            }
        },
    )
}

@Composable
private fun RoundButton(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onVideo: Boolean,
    onClick: () -> Unit,
    size: Dp = 48.dp,
    iconSize: Dp = 22.dp,
) {
    val scheme = MaterialTheme.colorScheme
    val corner by animateDpAsState(
        targetValue = if (highlighted) 14.dp else size / 2,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "videoToggleCorner",
    )
    val container by animateColorAsState(
        targetValue = when {
            onVideo -> if (highlighted) Color.White else Color.White.copy(alpha = 0.20f)
            else -> if (highlighted) scheme.primary else scheme.surfaceContainerHighest
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "videoToggleContainer",
    )
    val content by animateColorAsState(
        targetValue = when {
            onVideo -> if (highlighted) Color.Black else Color.White
            else -> if (highlighted) scheme.onPrimary else scheme.onSurface
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "videoToggleContent",
    )
    M3Surface(
        onClick = onClick,
        modifier = Modifier.size(size),
        shape = RoundedCornerShape(corner),
        color = container,
        contentColor = content,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(iconSize))
        }
    }
}

private const val DEFAULT_ASPECT = 3f / 4f

