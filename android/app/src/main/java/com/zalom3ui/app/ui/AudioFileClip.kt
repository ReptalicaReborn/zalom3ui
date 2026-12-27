package com.zalom3ui.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zalom3ui.app.data.Attachment
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val IDLE_AUDIO_STATE = VoicePlaybackState()

/**
 * An audio file (mp3, m4a, ogg...) with an inline player. It shares [VoicePlayback] with voice messages, so only
 * one clip plays at a time and the speed button works the same. The open/download action stays on the right.
 */
@Composable
internal fun AudioFileClip(a: Attachment, onOutgoing: Boolean) {
    val context = LocalContext.current
    val href = a.remoteHref ?: return
    // Scope collection to this file's URL so idle files skip recomposition on position ticks.
    val playback by remember(href) {
        VoicePlayback.state.map { if (it.url == href) it else IDLE_AUDIO_STATE }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = VoicePlayback.state.value.takeIf { it.url == href } ?: IDLE_AUDIO_STATE,
    )
    val active = playback.url == href
    val isPlaying = active && playback.isPlaying
    var drag by remember(href) { mutableStateOf<Float?>(null) }

    val totalMs = when {
        active && playback.durationMs > 0 -> playback.durationMs.toLong()
        else -> a.duration ?: 0L
    }
    val liveFraction = if (active && totalMs > 0) (playback.positionMs.toFloat() / totalMs).coerceIn(0f, 1f) else 0f
    val shown = drag ?: liveFraction
    val elapsed = when {
        drag != null -> (totalMs * shown).toLong()
        active -> playback.positionMs.toLong().coerceAtLeast(0L)
        else -> 0L
    }

    val accent = if (onOutgoing) Color.White else MaterialTheme.colorScheme.primary
    val muted = LocalContentColor.current.copy(alpha = 0.8f)
    val timeText = when {
        totalMs > 0 -> "${formatDuration(elapsed)} / ${formatDuration(totalMs)}"
        active -> formatDuration(elapsed)
        else -> ""
    }
    val detail = listOfNotNull(
        timeText.ifBlank { null },
        a.size?.let(::formatSize),
    ).joinToString(" · ")

    val narrow = LocalFoldableLayout.current.isNarrowWidth
    Row(
        modifier = Modifier.widthIn(min = if (narrow) 168.dp else 216.dp, max = 280.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CircleShape,
            color = if (onOutgoing) Color.White.copy(alpha = 0.22f) else MaterialTheme.colorScheme.primary,
            contentColor = if (onOutgoing) Color.White else MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(44.dp).clip(CircleShape).clickable { VoicePlayback.toggle(context, href) },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play audio",
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                a.title ?: "Audio",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Slider(
                value = shown,
                onValueChange = { drag = it },
                onValueChangeFinished = {
                    val target = drag
                    drag = null
                    if (target != null) {
                        if (!active) VoicePlayback.toggle(context, href)
                        VoicePlayback.seekTo(href, target)
                    }
                },
                colors = SliderDefaults.colors(
                    thumbColor = accent,
                    activeTrackColor = accent,
                    inactiveTrackColor = accent.copy(alpha = 0.3f),
                ),
                modifier = Modifier.fillMaxWidth().height(28.dp),
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    detail,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (active) {
                    Surface(
                        shape = CircleShape,
                        color = if (onOutgoing) Color.White.copy(alpha = 0.22f) else MaterialTheme.colorScheme.primaryContainer,
                        contentColor = if (onOutgoing) Color.White else MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(start = 6.dp).clip(CircleShape).clickable { VoicePlayback.cycleSpeed() },
                    ) {
                        Text(
                            formatSpeed(playback.speed),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        // Same action the file card had: hand the file to another app to open, download or share.
        IconButton(onClick = { openExternally(context, href) }, modifier = Modifier.size(40.dp)) {
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Open or download", tint = muted)
        }
    }
}
