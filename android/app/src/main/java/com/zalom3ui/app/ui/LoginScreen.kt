package com.zalom3ui.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.zalom3ui.app.data.SessionStatus
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LoginScreen(
    status: SessionStatus,
    onLogin: () -> Unit,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val qr = remember(status.qrImage) { status.qrImage?.let(::decodeDataUrl) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    val layout = LocalFoldableLayout.current
    val cover = layout.isCoverScreen
    val compact = cover || layout.isNarrowWidth
    val buttonHeight = if (cover) 44.dp else 54.dp

    @Composable
    fun LoginActions(modifier: Modifier = Modifier) {
        Column(
            modifier.fillMaxWidth().padding(top = 8.dp, bottom = if (cover) 12.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (cover) 6.dp else 10.dp),
        ) {
            when {
                qr != null -> {
                    Text(
                        "Zalo is on this phone? You can't scan your own screen: send the code to another phone, " +
                            "open it there and scan that screen with Zalo here.",
                        style = if (cover) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { scope.launch { QrActions.share(context, qr) } },
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().height(buttonHeight),
                    ) {
                        Icon(Icons.Outlined.Share, null, Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("Send to another phone", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                }
                status.retrying -> {
                    Button(
                        onClick = onRetry,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().height(buttonHeight),
                    ) {
                        Text("Retry now", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = onLogin,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().height(buttonHeight),
                    ) {
                        Text("Use a QR code instead", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                }
                status.state == "logged_out" -> {
                    Button(
                        onClick = onLogin,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().height(buttonHeight),
                    ) {
                        Text("Get QR code", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(
                        onClick = { showHelp = true },
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("How does this work?", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }

    @Composable
    fun StatusNotes() {
        val loggedOutNote = loggedOutNoteFor(status)
        if (loggedOutNote != null) {
            Spacer(Modifier.height(if (cover) 12.dp else 20.dp))
            Text(
                loggedOutNote,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        // The note says why; the core's longer message would only repeat it.
        status.error?.takeIf { loggedOutNote == null }?.let { error ->
            Spacer(Modifier.height(if (cover) 12.dp else 20.dp))
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
                modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
            ) {
                Text(error, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (showHelp) {
            Spacer(Modifier.height(16.dp))
            LoginHelp(onClose = { showHelp = false })
        }
    }

    Scaffold(
        contentWindowInsets = safeSystemBarInsets(),
        topBar = {
            TopAppBar(
                windowInsets = safeTopBarInsets(),
                title = {},
                actions = {
                    IconButton(onClick = { showHelp = !showHelp }) {
                        Icon(Icons.AutoMirrored.Outlined.HelpOutline, contentDescription = "How to log in")
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "Settings") }
                },
            )
        },
    ) { padding ->
        if (layout.isTwoPane) {
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val leftPaneWidth = layout.hingeLeftPaneWidthDp?.dp ?: (maxWidth * 0.48f)
                val rightPaneWidthDp = (maxWidth.value - leftPaneWidth.value - layout.hingeGapWidthDp).coerceAtLeast(220f).roundToInt()
                val qrSize = adaptiveQrSize(rightPaneWidthDp, maxHeight.value.roundToInt())
                val heroShape = MaterialShapes.Cookie9Sided.toShape()
                Row(Modifier.fillMaxSize()) {
                    // Left pane: branding, instructions, errors, and optional help card.
                    Column(
                        Modifier
                            .then(
                                if (layout.hingeLeftPaneWidthDp != null) {
                                    Modifier.widthIn(min = leftPaneWidth, max = leftPaneWidth)
                                } else {
                                    Modifier.weight(1f)
                                },
                            )
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 28.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            Modifier
                                .size(112.dp)
                                .background(MaterialTheme.colorScheme.primaryContainer, heroShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.QrCode2,
                                null,
                                Modifier.size(56.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Spacer(Modifier.height(24.dp))
                        Text(
                            if (qr != null) "Scan to log in" else "Chat with Zalo, your way",
                            style = MaterialTheme.typography.headlineMedium,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            when {
                                qr != null && status.scannedBy != null -> "Scanned by ${status.scannedBy}. Tap “Log in” on the phone to finish."
                                qr != null -> "Scan this code live with the QR scanner in the Zalo app (the QR icon next to search). " +
                                    "Zalo doesn't accept a saved picture of it."
                                else -> "Log in like Zalo on a computer: get a QR code here and confirm it in the Zalo app."
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        StatusNotes()
                    }
                    HingeDividerOrGap(layout.hingeGapWidthDp)
                    // Right pane: QR code / progress spinner and primary actions.
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 28.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        when {
                            qr != null -> {
                                Image(
                                    bitmap = qr.asImageBitmap(),
                                    contentDescription = "Login QR code",
                                    filterQuality = FilterQuality.None,
                                    modifier = Modifier
                                        .size(qrSize)
                                        .background(Color.White, RoundedCornerShape(28.dp))
                                        .padding(16.dp),
                                )
                                Spacer(Modifier.height(16.dp))
                            }
                            status.state == "logging_in" -> {
                                ContainedLoadingIndicator()
                                Spacer(Modifier.height(20.dp))
                                Text(
                                    if (status.retrying) "Waiting for a connection…" else "Logging in…",
                                    style = MaterialTheme.typography.titleLarge,
                                )
                                Spacer(Modifier.height(16.dp))
                            }
                        }
                        LoginActions(Modifier.widthIn(max = 360.dp))
                    }
                }
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val availW = maxWidth.value.roundToInt()
                val availH = maxHeight.value.roundToInt()
                val qrSize = adaptiveQrSize(availW, availH)
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = if (compact) 16.dp else 24.dp),
                ) {
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        when {
                            qr != null -> {
                                Spacer(Modifier.height(if (cover) 4.dp else 8.dp))
                                Text(
                                    "Scan to log in",
                                    style = if (cover) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(if (cover) 4.dp else 8.dp))
                                Text(
                                    when {
                                        status.scannedBy != null -> "Scanned by ${status.scannedBy}. Tap “Log in” on the phone to finish."
                                        else -> "Scan this code live with the QR scanner in the Zalo app (the QR icon next to search). " +
                                            "Zalo doesn't accept a saved picture of it."
                                    },
                                    style = if (cover) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(if (cover) 12.dp else 24.dp))
                                Image(
                                    bitmap = qr.asImageBitmap(),
                                    contentDescription = "Login QR code",
                                    filterQuality = FilterQuality.None,
                                    modifier = Modifier
                                        .size(qrSize)
                                        .background(Color.White, RoundedCornerShape(if (cover) 18.dp else 28.dp))
                                        .padding(if (cover) 10.dp else 16.dp),
                                )
                            }
                            status.state == "logging_in" -> {
                                Spacer(Modifier.height(if (cover) 24.dp else 96.dp))
                                ContainedLoadingIndicator()
                                Spacer(Modifier.height(if (cover) 12.dp else 24.dp))
                                Text(
                                    if (status.retrying) "Waiting for a connection…" else "Logging in…",
                                    style = MaterialTheme.typography.titleLarge,
                                )
                            }
                            else -> {
                                val heroShape = MaterialShapes.Cookie9Sided.toShape()
                                Spacer(Modifier.height(if (cover) 12.dp else 48.dp))
                                Box(
                                    Modifier
                                        .size(if (cover) 72.dp else 132.dp)
                                        .background(MaterialTheme.colorScheme.primaryContainer, heroShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Outlined.QrCode2,
                                        null,
                                        Modifier.size(if (cover) 36.dp else 64.dp),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                                Spacer(Modifier.height(if (cover) 14.dp else 32.dp))
                                Text(
                                    "Chat with Zalo, your way",
                                    style = if (cover) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(if (cover) 6.dp else 12.dp))
                                Text(
                                    "Log in like Zalo on a computer: get a QR code here and confirm it in the Zalo app.",
                                    style = if (cover) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                        StatusNotes()
                        Spacer(Modifier.height(if (cover) 8.dp else 16.dp))
                    }
                    LoginActions()
                }
            }
        }
    }
}

@Composable
private fun LoginHelp(onClose: () -> Unit) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text("How to log in", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            val steps = listOf(
                "Tap “Get QR code”.",
                "Zalo is on another phone: scan the code on this screen with that phone's Zalo QR scanner " +
                    "(the QR icon next to search).",
                "Zalo is on this same phone: Zalo can't scan a saved picture, only a live code. Tap " +
                    "“Send to another phone”, open the code on that phone's screen, and scan it with Zalo on this one.",
                "Confirm the login in Zalo. Only one web session can be active, so this logs out Zalo Web elsewhere.",
            )
            steps.forEachIndexed { i, step ->
                Row(Modifier.padding(vertical = 4.dp)) {
                    Text(
                        "${i + 1}.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 2.dp, end = 8.dp),
                    )
                    Text(step, style = MaterialTheme.typography.bodyMedium)
                }
            }
            TextButton(onClick = onClose, shape = CircleShape, modifier = Modifier.align(Alignment.End)) {
                Text("Got it")
            }
        }
    }
}
