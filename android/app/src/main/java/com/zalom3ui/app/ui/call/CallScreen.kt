@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.zalom3ui.app.ui.call

import android.view.Surface
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.StartOffsetType
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface as M3Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zalom3ui.app.call.CallRecordingController
import com.zalom3ui.app.ui.Avatar
import com.zalom3ui.app.ui.LocalFoldableLayout
import com.zalom3ui.app.ui.LocalUltraExpressive
import com.zalom3ui.app.ui.avatarColors
import kotlinx.coroutines.delay

/** Where the call is, as far as the screen cares. */
sealed interface CallPhase {
    data class Ringing(val video: Boolean) : CallPhase

    data object Connecting : CallPhase

    /** A call we placed, not picked up yet: "Calling…", or "Ringing…" once their phone rings. */
    data class Calling(val ringing: Boolean) : CallPhase

    /** [since] is epoch millis. */
    data class Connected(val since: Long) : CallPhase

    data object Ended : CallPhase
}

/** Everything [CallScreen] draws, so it can be previewed or tested without a service. */
data class CallScreenState(
    val name: String,
    val callerId: String,
    val avatar: String?,
    val phase: CallPhase,
    val muted: Boolean = false,
    val speakerOn: Boolean = false,
    /** RECORD_AUDIO was refused: explain, and leave only Decline. */
    val micDenied: Boolean = false,
    val error: String? = null,
    /** A video call: the screen shows pictures instead of just the avatar. */
    val video: Boolean = false,
    val cameraOn: Boolean = false,
    /** The other side's camera is on, so their picture fills the screen. */
    val peerCameraOn: Boolean = true,
    /** Width / height of the other side's decoded picture, once known. */
    val remoteAspect: Float? = null,
    /** Something to tell about the camera (denied, couldn't start). */
    val notice: String? = null,
)

private val AnswerGreen = Color(0xFF2E9E5B)
private val DeepCharcoal = Color(0xFF0E1014)

@Composable
fun CallScreen(
    state: CallScreenState,
    onAnswer: () -> Unit,
    onDecline: () -> Unit,
    onHangUp: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onAnswerWithVideo: () -> Unit = {},
    onToggleCamera: () -> Unit = {},
    onSwitchCamera: () -> Unit = {},
    onRemoteSurface: (Surface?) -> Unit = {},
    onPreviewSurface: (Surface?) -> Unit = {},
) {
    if (state.video && (state.phase == CallPhase.Connecting || state.phase is CallPhase.Connected)) {
        VideoCallLayout(
            state, onHangUp, onToggleMute, onToggleSpeaker, onToggleCamera, onSwitchCamera, onRemoteSurface, onPreviewSurface,
        )
        return
    }
    val scheme = MaterialTheme.colorScheme
    val avatarKey = state.callerId.ifEmpty { state.name }
    val accent = remember(avatarKey) { avatarColors(avatarKey) }
    val isDark = scheme.surface.luminance() < 0.5f
    val pulsing = state.phase is CallPhase.Ringing || state.phase == CallPhase.Connecting
    val layout = LocalFoldableLayout.current
    val hingeTopDp = layout.hingeTopPaneHeightDp
    val compact = layout.isCoverScreen || layout.isCompactHeight
    val singleRowButtons = layout.heightDp < 320

    Box(
        Modifier
            .fillMaxSize()
            .drawBehind {
                val verticalColors = if (isDark) {
                    listOf(
                        lerp(scheme.surface, accent.content, 0.28f),
                        lerp(scheme.surface, DeepCharcoal, 0.30f),
                        lerp(scheme.surface, DeepCharcoal, 0.55f),
                    )
                } else {
                    listOf(
                        lerp(scheme.surface, accent.container, 0.58f),
                        lerp(scheme.surface, accent.container, 0.20f),
                        scheme.surface,
                    )
                }
                drawRect(Brush.verticalGradient(verticalColors))
                val glowColors = if (isDark) {
                    listOf(
                        accent.content.copy(alpha = 0.30f),
                        accent.container.copy(alpha = 0.08f),
                        Color.Transparent,
                    )
                } else {
                    listOf(
                        accent.container.copy(alpha = 0.68f),
                        accent.content.copy(alpha = 0.06f),
                        Color.Transparent,
                    )
                }
                drawRect(
                    Brush.radialGradient(
                        colors = glowColors,
                        center = Offset(size.width * 0.5f, size.height * 0.27f),
                        radius = size.maxDimension * 0.62f,
                    ),
                )
            }
            .safeDrawingPadding(),
    ) {
        if (hingeTopDp != null) {
            // Tabletop / Flex mode: caller identity above the hinge, controls below it.
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(hingeTopDp.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    PulsingAvatar(
                        name = state.name,
                        url = state.avatar.orEmpty(),
                        key = avatarKey,
                        ringColor = if (isDark) accent.container else accent.content,
                        pulsing = pulsing,
                        avatarSize = 104.dp,
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        state.name.ifBlank { "Unknown" },
                        style = MaterialTheme.typography.headlineSmall,
                        color = scheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        callStatusText(state),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    if (state.micDenied) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Zalỏ needs the microphone to take calls. Allow it in the phone's app settings, or decline the call.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                    state.notice?.let {
                        Spacer(Modifier.height(10.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.error, textAlign = TextAlign.Center)
                    }
                    RecordingIndicator(Modifier.padding(top = 8.dp))
                }
                if (layout.hingeGapHeightDp > 0f) {
                    Spacer(Modifier.height(layout.hingeGapHeightDp.dp))
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when (state.phase) {
                        is CallPhase.Ringing -> RingingButtons(state, onAnswer, onAnswerWithVideo, onDecline, compact = false)
                        CallPhase.Connecting, is CallPhase.Connected -> ConnectedButtons(state, onHangUp, onToggleMute, onToggleSpeaker, compact = false, singleRow = false)
                        is CallPhase.Calling -> LabeledButton(Icons.Filled.CallEnd, "Cancel", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError, onHangUp)
                        CallPhase.Ended -> Unit
                    }
                }
            }
        } else if (compact) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PulsingAvatar(
                        name = state.name,
                        url = state.avatar.orEmpty(),
                        key = avatarKey,
                        ringColor = if (isDark) accent.container else accent.content,
                        pulsing = pulsing,
                        avatarSize = 56.dp,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            state.name.ifBlank { "Unknown" },
                            style = MaterialTheme.typography.titleMedium,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            callStatusText(state),
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        RecordingIndicator(Modifier.padding(top = 2.dp))
                    }
                }
                if (state.micDenied) {
                    Text(
                        "Zalỏ needs the microphone to take calls.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.error,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                state.notice?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.error,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when (state.phase) {
                        is CallPhase.Ringing -> RingingButtons(state, onAnswer, onAnswerWithVideo, onDecline, compact = true)
                        CallPhase.Connecting, is CallPhase.Connected -> ConnectedButtons(state, onHangUp, onToggleMute, onToggleSpeaker, compact = true, singleRow = singleRowButtons)
                        is CallPhase.Calling -> LabeledButton(Icons.Filled.CallEnd, "Cancel", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError, onHangUp, compact = true)
                        CallPhase.Ended -> Unit
                    }
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(48.dp))
                PulsingAvatar(
                    name = state.name,
                    url = state.avatar.orEmpty(),
                    key = avatarKey,
                    ringColor = if (isDark) accent.container else accent.content,
                    pulsing = pulsing,
                )
                Spacer(Modifier.height(24.dp))
                Text(
                    state.name.ifBlank { "Unknown" },
                    style = MaterialTheme.typography.headlineMedium,
                    color = scheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    callStatusText(state),
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                if (state.micDenied) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "Zalỏ needs the microphone to take calls. Allow it in the phone's app settings, or decline the call.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.error,
                        textAlign = TextAlign.Center,
                    )
                }
                state.notice?.let {
                    Spacer(Modifier.height(16.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.error, textAlign = TextAlign.Center)
                }
                RecordingIndicator(Modifier.padding(top = 12.dp))
                Box(Modifier.weight(1f))
                when (state.phase) {
                    is CallPhase.Ringing -> RingingButtons(state, onAnswer, onAnswerWithVideo, onDecline, compact = false)
                    CallPhase.Connecting, is CallPhase.Connected -> ConnectedButtons(state, onHangUp, onToggleMute, onToggleSpeaker, compact = false, singleRow = false)
                    is CallPhase.Calling -> LabeledButton(Icons.Filled.CallEnd, "Cancel", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError, onHangUp)
                    CallPhase.Ended -> Unit
                }
            }
        }
    }
}

/** Caller avatar with two staggered expanding/fading halo rings while ringing or connecting. */
@Composable
private fun PulsingAvatar(
    name: String,
    url: String,
    key: String,
    ringColor: Color,
    pulsing: Boolean,
    avatarSize: Dp = 128.dp,
) {
    val haloModifier = if (pulsing) {
        val transition = rememberInfiniteTransition(label = "callHalo")
        val ring1 by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "haloRing1",
        )
        val ring2 by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
                initialStartOffset = StartOffset(1000, StartOffsetType.FastForward),
            ),
            label = "haloRing2",
        )
        Modifier.drawBehind {
            val baseRadius = size.minDimension / 2f
            val maxSpread = (avatarSize * 0.3f).toPx()
            val strokePx = 2.dp.toPx()
            for (progress in floatArrayOf(ring1, ring2)) {
                val radius = baseRadius + maxSpread * progress
                val alpha = (1f - progress) * 0.42f
                drawCircle(color = ringColor.copy(alpha = alpha * 0.28f), radius = radius)
                drawCircle(color = ringColor.copy(alpha = alpha), radius = radius, style = Stroke(width = strokePx))
            }
        }
    } else {
        Modifier
    }
    Box(Modifier.size(avatarSize).then(haloModifier), contentAlignment = Alignment.Center) {
        Avatar(name = name, url = url, key = key, isGroup = false, size = avatarSize)
    }
}

@Composable
internal fun callStatusText(state: CallScreenState): String {
    state.error?.let { return it }
    return when (val phase = state.phase) {
        is CallPhase.Ringing -> if (phase.video) "Incoming video call" else "Incoming voice call"
        CallPhase.Connecting -> "Connecting…"
        is CallPhase.Calling -> if (phase.ringing) "Ringing…" else "Calling…"
        is CallPhase.Connected -> elapsedText(phase.since)
        CallPhase.Ended -> "Call ended"
    }
}

/** A running mm:ss (h:mm:ss past an hour) that ticks once a second. */
@Composable
private fun elapsedText(since: Long): String {
    val now by produceState(System.currentTimeMillis(), since) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    return formatElapsed(now - since)
}

fun formatElapsed(millis: Long): String {
    val total = (millis / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

@Composable
private fun RingingButtons(
    state: CallScreenState,
    onAnswer: () -> Unit,
    onAnswerWithVideo: () -> Unit,
    onDecline: () -> Unit,
    compact: Boolean = false,
) {
    Row(Modifier.widthIn(max = 460.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        LabeledButton(
            Icons.Filled.CallEnd,
            "Decline",
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.onError,
            onDecline,
            compact = compact,
        )
        if (!state.micDenied) {
            LabeledButton(Icons.Filled.Call, "Answer", AnswerGreen, Color.White, onAnswer, emphasize = true, compact = compact)
        }
        // Voice only stays one tap; the camera is something to choose, not a surprise.
        if (!state.micDenied && (state.phase as? CallPhase.Ringing)?.video == true) {
            LabeledButton(
                Icons.Filled.Videocam,
                if (compact) "Video" else "Answer with video",
                AnswerGreen,
                Color.White,
                onAnswerWithVideo,
                emphasize = true,
                compact = compact,
            )
        }
    }
}

@Composable
private fun ConnectedButtons(
    state: CallScreenState,
    onHangUp: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    compact: Boolean = false,
    singleRow: Boolean = false,
) {
    val rec by CallRecordingController.state.collectAsState()
    if (singleRow) {
        Row(
            Modifier.widthIn(max = 460.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToggleButton(
                if (state.muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                if (state.muted) "Unmute" else "Mute",
                state.muted,
                onToggleMute,
                compact = true,
            )
            ToggleButton(
                if (state.speakerOn) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                "Speaker",
                state.speakerOn,
                onToggleSpeaker,
                compact = true,
            )
            if (rec.available) {
                ToggleButton(
                    Icons.Filled.FiberManualRecord,
                    if (rec.recording) "Stop" else "Record",
                    rec.recording,
                    CallRecordingController::toggle,
                    compact = true,
                )
            }
            HangUpButton(onHangUp, compact = true)
        }
        return
    }
    Column(
        Modifier.widthIn(max = 460.dp).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 28.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            ToggleButton(
                if (state.muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                if (state.muted) "Unmute" else "Mute",
                state.muted,
                onToggleMute,
                compact = compact,
            )
            ToggleButton(
                if (state.speakerOn) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                "Speaker",
                state.speakerOn,
                onToggleSpeaker,
                compact = compact,
            )
            if (rec.available) {
                ToggleButton(
                    Icons.Filled.FiberManualRecord,
                    if (rec.recording) "Stop" else "Record",
                    rec.recording,
                    CallRecordingController::toggle,
                    compact = compact,
                )
            }
        }
        HangUpButton(onHangUp, compact = compact)
    }
}

@Composable
private fun LabeledButton(
    icon: ImageVector,
    label: String,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    emphasize: Boolean = false,
    compact: Boolean = false,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.91f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "ringButtonScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (pressed) 2.dp else 6.dp,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "ringButtonElevation",
    )
    val idleScale = if (emphasize) {
        val pulse by rememberInfiniteTransition(label = "answerPulse").animateFloat(
            initialValue = 1f,
            targetValue = 1.045f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 950, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "answerPulseScale",
        )
        pulse
    } else {
        1f
    }
    val ultra = LocalUltraExpressive.current
    val buttonSize = when {
        compact -> 52.dp
        ultra -> 112.dp
        else -> 72.dp
    }
    val iconSize = when {
        compact -> 24.dp
        ultra -> 54.dp
        else -> 32.dp
    }
    val combinedScale = pressScale * idleScale
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        M3Surface(
            onClick = onClick,
            modifier = Modifier
                .size(buttonSize)
                .graphicsLayer {
                    scaleX = combinedScale
                    scaleY = combinedScale
                },
            shape = CircleShape,
            color = container,
            contentColor = content,
            shadowElevation = elevation,
            interactionSource = interactionSource,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = label, modifier = Modifier.size(iconSize))
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = if (compact) 4.dp else 8.dp),
        )
    }
}

@Composable
private fun HangUpButton(onClick: () -> Unit, compact: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val ultra = LocalUltraExpressive.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "hangUpScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (pressed) 2.dp else 6.dp,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "hangUpElevation",
    )
    val btnWidth = when {
        compact -> 64.dp
        ultra -> 156.dp
        else -> 88.dp
    }
    val btnHeight = when {
        compact -> 48.dp
        ultra -> 104.dp
        else -> 64.dp
    }
    val iconSize = when {
        compact -> 24.dp
        ultra -> 54.dp
        else -> 32.dp
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        M3Surface(
            onClick = onClick,
            modifier = Modifier
                .size(width = btnWidth, height = btnHeight)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
            shape = CircleShape,
            color = scheme.error,
            contentColor = scheme.onError,
            shadowElevation = elevation,
            interactionSource = interactionSource,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.CallEnd, contentDescription = "Hang up", modifier = Modifier.size(iconSize))
            }
        }
        Text(
            text = "Hang up",
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = if (compact) 4.dp else 8.dp),
        )
    }
}

@Composable
private fun ToggleButton(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit, compact: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val btnSize = if (compact) 48.dp else 64.dp
    val corner by animateDpAsState(
        targetValue = if (on) (if (compact) 14.dp else 18.dp) else btnSize / 2,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "toggleCorner",
    )
    val container by animateColorAsState(
        targetValue = if (on) scheme.primary else scheme.surfaceContainerHigh,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "toggleContainer",
    )
    val content by animateColorAsState(
        targetValue = if (on) scheme.onPrimary else scheme.onSurface,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "toggleContent",
    )
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        M3Surface(
            onClick = onClick,
            modifier = Modifier.size(btnSize),
            shape = RoundedCornerShape(corner),
            color = container,
            contentColor = content,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = label, modifier = Modifier.size(if (compact) 22.dp else 28.dp))
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = if (compact) 4.dp else 8.dp),
        )
    }
}
