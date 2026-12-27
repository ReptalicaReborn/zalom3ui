package com.zalom3ui.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.BookmarkRemove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.zalom3ui.app.data.SavedMessage
import com.zalom3ui.app.data.SavedStore
import com.zalom3ui.app.data.groupSavedByChat

/** Settings → Extras → Messages → Saved messages: everything the user saved, newest first, grouped by chat. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SavedMessagesScreen(onBack: () -> Unit, onOpen: (SavedMessage) -> Unit) {
    MessageExtras.init(LocalContext.current)
    val saved by MessageExtras.saved.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(saved, query) { SavedStore(saved).search(query).let(::groupSavedByChat) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        contentWindowInsets = safeSystemBarInsets(),
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            AdaptiveTopAppBar(
                title = { Text("Saved messages", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        if (saved.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    "Nothing saved yet. Long-press a message and choose Save.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(32.dp),
                )
            }
            return@Scaffold
        }
        ReadableWidthContainer(maxWidth = 640.dp) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            item(key = "search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Search saved messages") },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (shown.isEmpty()) {
                item(key = "none") {
                    Text(
                        "No matches",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                    )
                }
            }
            shown.forEach { (chatName, list) ->
                item(key = "chat:${list.first().kind}:${list.first().threadId}") {
                    Text(
                        chatName.ifBlank { "Chat" },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                items(list, key = { it.key }) { item -> SavedRow(item, onOpen) }
            }
        }
        }
    }
}

@Composable
private fun SavedRow(item: SavedMessage, onOpen: (SavedMessage) -> Unit) {
    val sender = if (item.isSelf) "You" else item.fromName.ifBlank { "Someone" }
    val body = item.text.ifBlank {
        item.attachTitle?.takeIf { it.isNotBlank() } ?: item.attachKind?.replaceFirstChar { it.uppercase() } ?: "Message"
    }
    ListItem(
        modifier = Modifier.clickable { onOpen(item) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = if (item.attachThumb.isNullOrBlank()) null else {
            {
                AsyncImage(
                    model = item.attachThumb,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)),
                )
            }
        },
        overlineContent = { Text("$sender, ${formatTime(item.ts)}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        headlineContent = { Text(body, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        trailingContent = {
            // The button is the explicit way to remove; long-pressing is not used so a tap never deletes by accident.
            IconButton(onClick = { MessageExtras.remove(item.key) }) {
                Icon(Icons.Outlined.BookmarkRemove, contentDescription = "Remove from saved")
            }
        },
    )
}
