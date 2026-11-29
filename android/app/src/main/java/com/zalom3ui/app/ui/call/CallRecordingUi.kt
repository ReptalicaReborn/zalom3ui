package com.zalom3ui.app.ui.call

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zalom3ui.app.call.CallRecordingController
import kotlinx.coroutines.delay

private val RecordingRed = Color(0xFFE53935)

/** The red "Recording 01:23" line on the call screen; nothing while not recording. */
@Composable
fun RecordingIndicator(modifier: Modifier = Modifier, color: Color = RecordingRed) {
    val state by CallRecordingController.state.collectAsState()
    if (!state.recording) return
    val now by produceState(SystemClock.elapsedRealtime(), state.startedAt) {
        while (true) {
            value = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(
            "Recording ${formatElapsed(now - state.startedAt)}",
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = color,
        )
    }
}
