package com.zalom3ui.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The "+" after the quick reactions, shown only while Settings → Extras → Messages → "Custom reactions" is on. It opens
 * [CustomReactionSheet]; [onPicked] gets the chosen emoji or text, already cleaned up and remembered as recent.
 */
@Composable
fun CustomReactionButton(onPicked: (String) -> Unit, size: Dp = 44.dp) {
    MessageExtras.init(LocalContext.current)
    val enabled by MessageExtras.customReactions.collectAsState()
    if (!enabled) return
    var picking by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .clickable { picking = true },
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Outlined.AddReaction, contentDescription = "Custom reaction") }
    if (picking) {
        CustomReactionSheet(
            onPicked = { icon ->
                picking = false
                MessageExtras.rememberCustomReaction(icon)
                onPicked(icon)
            },
            onDismiss = { picking = false },
        )
    }
}

/** Recent custom reactions, a box to type an emoji or text, and the emoji grid from the message composer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomReactionSheet(onPicked: (String) -> Unit, onDismiss: () -> Unit) {
    val recent by MessageExtras.recentCustomReactions.collectAsState()
    val layout = LocalFoldableLayout.current
    var text by remember { mutableStateOf("") }
    val typed = cleanCustomReaction(text)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 8.dp),
        ) {
            Text(
                "Custom reaction",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                placeholder = { Text("Type an emoji or a short text") },
                supportingText = {
                    val chars = text.trim().let { it.codePointCount(0, it.length) }
                    Text(if (chars > MAX_CUSTOM_REACTION_CHARS) "At most $MAX_CUSTOM_REACTION_CHARS characters" else "$chars/$MAX_CUSTOM_REACTION_CHARS")
                },
                isError = text.isNotBlank() && typed == null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { typed?.let(onPicked) }),
                trailingIcon = {
                    IconButton(onClick = { typed?.let(onPicked) }, enabled = typed != null) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "React")
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            if (recent.isNotEmpty()) {
                Text(
                    "Recent",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, top = 4.dp, bottom = 6.dp),
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    recent.forEach { icon ->
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable { onPicked(icon) },
                        ) {
                            Text(
                                icon,
                                fontSize = 18.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 160.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            EmojiCategoryGrid(
                onEmoji = onPicked,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(adaptiveDrawerHeightDp(layout.heightDp, layout.posture).coerceAtMost(300.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow),
            )
        }
    }
}
