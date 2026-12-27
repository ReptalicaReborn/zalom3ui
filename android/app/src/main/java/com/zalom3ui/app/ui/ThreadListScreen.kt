package com.zalom3ui.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Drafts
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MarkChatUnread
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material.icons.outlined.People
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.zalom3ui.app.R
import com.zalom3ui.app.data.MessageSearchHit
import com.zalom3ui.app.data.filterByLabel
import com.zalom3ui.app.data.MuteOption
import com.zalom3ui.app.data.SessionStatus
import com.zalom3ui.app.data.ThreadSummary
import com.zalom3ui.app.data.isManuallyHidden
import com.zalom3ui.app.data.isOfficialShownOverride
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Everything the chat list can ask for. */
class ThreadListActions(
    val onOpen: (ThreadSummary) -> Unit,
    val onNewChat: () -> Unit,
    val onContacts: () -> Unit,
    val onReconnect: () -> Unit,
    val onSettings: () -> Unit,
    val onMarkAllRead: () -> Unit,
    val onPin: (ThreadSummary, Boolean) -> Unit,
    val onMute: (ThreadSummary, MuteOption?) -> Unit,
    val onMarkRead: (ThreadSummary) -> Unit,
    val onMarkUnread: (ThreadSummary) -> Unit,
    /** Turns on "Hide official accounts" (from an OA chat's long-press menu). */
    val onHideOfficialAccounts: () -> Unit = {},
    /** Hides one chat by hand ("Hide chat" in the long-press sheet). */
    val onHideChat: (ThreadSummary) -> Unit = {},
    /** Brings a hidden chat back ("Unhide" in the hidden-chats list). */
    val onUnhideChat: (ThreadSummary) -> Unit = {},
    val onDelete: (ThreadSummary) -> Unit,
    val onSearchMessages: (String) -> Unit = {},
    val onOpenSearchHit: (MessageSearchHit) -> Unit = {},
    val onJoinGroupLink: (String) -> Unit = {},
    /** Opens the saved messages list; only offered while Settings → Extras → Saved messages is on. */
    val onSavedMessages: () -> Unit = {},
    /** Moves a chat from "Message requests" to the main list ("Move to main list" in the long-press sheet). */
    val onMoveRequestToMain: (ThreadSummary) -> Unit = {},
)

/** Filter modes shown in the chat list's connected pill bar. */
enum class ChatFilter {
    ALL,
    UNREAD,
    GROUPS,
    /** Only hidden chats (Official Accounts and chats hidden by hand); reached from the "Hidden chats (N)" row. */
    OFFICIAL,
}

/** Pure helper that filters conversation summaries according to [filter], preserving order. */
internal fun filterChats(chats: List<ThreadSummary>, filter: ChatFilter): List<ThreadSummary> = when (filter) {
    ChatFilter.ALL -> chats
    ChatFilter.UNREAD -> chats.filter { it.unread > 0 }
    ChatFilter.GROUPS -> chats.filter { it.kind == "group" }
    ChatFilter.OFFICIAL -> chats.filter { it.isOfficialAccount }
}

/** True when [chat] is hidden: hidden by hand, or an Official Account while [hideOfficialAccounts] is on. */
internal fun isChatHidden(chat: ThreadSummary, hideOfficialAccounts: Boolean, hiddenKeys: Set<String>): Boolean =
    isManuallyHidden(hiddenKeys, chat.key) ||
        (hideOfficialAccounts && chat.isOfficialAccount && !isOfficialShownOverride(hiddenKeys, chat.key))

/**
 * The chats the list shows for [filter]. With [hideOfficialAccounts] on, Official Accounts are left out of every
 * filter except [ChatFilter.OFFICIAL], which exists to reach them.
 */
internal fun chatsForFilter(
    chats: List<ThreadSummary>,
    filter: ChatFilter,
    hideOfficialAccounts: Boolean,
    hiddenKeys: Set<String> = emptySet(),
): List<ThreadSummary> {
    if (filter == ChatFilter.OFFICIAL) {
        // The hidden-chats list: every hidden chat, plus Official Accounts (all of them when they are not hidden).
        return chats.filter { it.isOfficialAccount || isManuallyHidden(hiddenKeys, it.key) }
    }
    val base = if (hideOfficialAccounts || hiddenKeys.isNotEmpty()) {
        chats.filterNot { isChatHidden(it, hideOfficialAccounts, hiddenKeys) }
    } else {
        chats
    }
    return filterChats(base, filter)
}

/** How many Official Account chats the "Official accounts (N)" row stands for; 0 when they are not hidden. */
internal fun hiddenOfficialAccountCount(chats: List<ThreadSummary>, hideOfficialAccounts: Boolean): Int =
    if (hideOfficialAccounts) chats.count { it.isOfficialAccount } else 0

/** How many chats the "Hidden chats (N)" row stands for: OA chats (when hiding them) plus chats hidden by hand. */
internal fun hiddenChatCount(chats: List<ThreadSummary>, hideOfficialAccounts: Boolean, hiddenKeys: Set<String>): Int =
    chats.count { isChatHidden(it, hideOfficialAccounts, hiddenKeys) }

private val WHITESPACE_REGEX = Regex("\\s+")

/** Trims [draft], collapses newlines/whitespace runs to single spaces, and returns null if blank. */
internal fun formatDraftSnippet(draft: String?): String? =
    draft?.trim()?.takeIf { it.isNotEmpty() }?.replace(WHITESPACE_REGEX, " ")

/** Finds non-overlapping character ranges in [text] matching [query] (case- and diacritic-insensitive). */
internal fun findHighlightRanges(text: String, query: String): List<IntRange> {
    val needle = query.trim()
    if (text.isEmpty() || needle.isEmpty()) return emptyList()
    val direct = mutableListOf<IntRange>()
    var start = 0
    while (start < text.length) {
        val idx = text.indexOf(needle, startIndex = start, ignoreCase = true)
        if (idx < 0) break
        direct.add(idx until (idx + needle.length))
        start = idx + needle.length
    }
    if (direct.isNotEmpty()) return direct

    val foldedNeedle = foldForSearch(needle)
    if (foldedNeedle.isEmpty()) return emptyList()

    val foldedBuilder = StringBuilder(text.length)
    val origStarts = ArrayList<Int>(text.length)
    val origEnds = ArrayList<Int>(text.length)
    var i = 0
    while (i < text.length) {
        val chStart = i
        val cp = text.codePointAt(i)
        i += Character.charCount(cp)
        while (i < text.length && Character.getType(text.codePointAt(i)) == Character.NON_SPACING_MARK.toInt()) {
            i += Character.charCount(text.codePointAt(i))
        }
        val folded = foldForSearch(text.substring(chStart, i))
        for (fc in folded) {
            foldedBuilder.append(fc)
            origStarts.add(chStart)
            origEnds.add(i)
        }
    }
    val foldedText = foldedBuilder.toString()
    val ranges = mutableListOf<IntRange>()
    var fStart = 0
    while (fStart < foldedText.length) {
        val fIdx = foldedText.indexOf(foldedNeedle, startIndex = fStart)
        if (fIdx < 0) break
        val fEnd = fIdx + foldedNeedle.length - 1
        ranges.add(origStarts[fIdx] until origEnds[fEnd])
        fStart = fIdx + foldedNeedle.length
    }
    return ranges
}

private enum class RowAction { PIN, UNPIN, MUTE, UNMUTE, READ, UNREAD, DELETE, HIDE_OFFICIAL, HIDE_CHAT, UNHIDE_CHAT, LABELS, MOVE_TO_MAIN }

/**
 * The chat list. It takes only the parts of [UiState] it shows, so it skips recomposing when anything else changes;
 * each row gets only its own typing and draft, so a change in one chat redraws only that row.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ThreadListScreen(
    threads: List<ThreadSummary>,
    /** Draft text by [com.zalom3ui.app.data.ThreadRef.key]. */
    drafts: Map<String, String>,
    /** Who is typing, by thread key. */
    typing: Map<String, TypingInfo>,
    status: SessionStatus?,
    /** The saved session reconnecting in the background: a slim note above the chats (an enum, so it rarely changes). */
    connectionNote: ConnectionNote = ConnectionNote.None,
    connectionError: String?,
    /** Friend requests waiting for an answer, for the badge on Contacts. */
    pendingRequests: Int,
    messageSearchResults: List<MessageSearchHit>,
    messageSearchBusy: Boolean,
    actions: ThreadListActions,
    selectedKey: String? = null,
    /** "Hide official accounts" setting: OA chats move behind an "Official accounts (N)" row. */
    hideOfficialAccounts: Boolean = false,
    /** Thread keys hidden by hand; shown behind the same row as hidden Official Accounts. */
    hiddenChats: Set<String> = emptySet(),
    /** Chats that are message requests (strangers); they sit behind a "Message requests (N)" row. Empty = feature off. */
    requestKeys: Set<String> = emptySet(),
    /** VIP chats get a small star. */
    vipKeys: Set<String> = emptySet(),
) {
    var showRequests by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(ChatFilter.ALL) }
    var sheetFor by remember { mutableStateOf<ThreadSummary?>(null) }
    var muteFor by remember { mutableStateOf<ThreadSummary?>(null) }
    var deleteFor by remember { mutableStateOf<ThreadSummary?>(null) }
    // Zalo labels (Settings → Extras → Labels); empty while that is off.
    val labelsUi = LocalChatLabels.current
    var labelFilter by rememberSaveable { mutableStateOf<Long?>(null) }
    var labelsFor by remember { mutableStateOf<ThreadSummary?>(null) }
    var showJoinGroupDialog by rememberSaveable { mutableStateOf(false) }
    val closeSearch: () -> Unit = {
        searching = false
        query = ""
    }
    BackHandler(enabled = searching) { closeSearch() }
    BackHandler(enabled = !searching && filter == ChatFilter.OFFICIAL) { filter = ChatFilter.ALL }
    BackHandler(enabled = !searching && showRequests) { showRequests = false }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val latestOnSearchMessages by rememberUpdatedState(actions.onSearchMessages)
    LaunchedEffect(searching) {
        if (searching) scrollBehavior.state.heightOffset = 0f
    }
    LaunchedEffect(searching, query) {
        latestOnSearchMessages(if (searching) query else "")
    }
    // The chat list shows conversations; contacts you never talked to are under search and "New chat".
    val allChats = remember(threads, drafts) {
        threads.filter { it.lastMessage != null || it.pinned || it.unread > 0 || !drafts[it.ref.key].isNullOrBlank() }
    }
    // Message requests are either the whole list (row opened) or left out of it; search still finds them.
    val requestCount = remember(allChats, requestKeys) { allChats.count { it.key in requestKeys } }
    val inRequests = showRequests && requestCount > 0
    val chats = remember(allChats, requestKeys, inRequests, searching) {
        when {
            requestKeys.isEmpty() || searching -> allChats
            inRequests -> allChats.filter { it.key in requestKeys }
            else -> allChats.filterNot { it.key in requestKeys }
        }
    }
    val unreadChatCount = remember(chats, hideOfficialAccounts, hiddenChats) {
        chats.count { it.unread > 0 && !isChatHidden(it, hideOfficialAccounts, hiddenChats) }
    }
    val officialCount = remember(chats, hideOfficialAccounts, hiddenChats) {
        hiddenChatCount(chats, hideOfficialAccounts, hiddenChats)
    }
    // If nothing is hidden any more while the hidden-chats list is open, fall back to all chats.
    val activeFilter = if (filter == ChatFilter.OFFICIAL && officialCount == 0) ChatFilter.ALL else filter
    val visibleChats = remember(chats, activeFilter, searching, hideOfficialAccounts, hiddenChats, labelsUi.labels, labelFilter) {
        if (searching) chats else filterByLabel(chatsForFilter(chats, activeFilter, hideOfficialAccounts, hiddenChats), labelsUi.labels, labelFilter)
    }
    val (pinnedChats, otherChats) = remember(visibleChats) {
        visibleChats.partition { it.pinned }
    }
    val folded = foldForSearch(query.trim())
    // Private chat notes (Settings → Extras) are searched too.
    ChatNotes.init(LocalContext.current)
    val notesOn by ChatNotes.enabled.collectAsState()
    val chatNotes by ChatNotes.notes.collectAsState()
    val matches = remember(threads, folded, notesOn, chatNotes) {
        if (folded.isEmpty()) emptyList() else threads.filter {
            foldForSearch(it.name).contains(folded) || (notesOn && ChatNotesLogic.matches(chatNotes[it.ref.key], folded))
        }
    }

    val onRowAction: (ThreadSummary, RowAction) -> Unit = { thread, action ->
        sheetFor = null
        when (action) {
            RowAction.PIN -> actions.onPin(thread, true)
            RowAction.UNPIN -> actions.onPin(thread, false)
            RowAction.MUTE -> muteFor = thread
            RowAction.UNMUTE -> actions.onMute(thread, null)
            RowAction.READ -> actions.onMarkRead(thread)
            RowAction.UNREAD -> actions.onMarkUnread(thread)
            RowAction.DELETE -> deleteFor = thread
            RowAction.HIDE_OFFICIAL -> actions.onHideOfficialAccounts()
            RowAction.HIDE_CHAT -> actions.onHideChat(thread)
            RowAction.UNHIDE_CHAT -> actions.onUnhideChat(thread)
            RowAction.LABELS -> labelsFor = thread
            RowAction.MOVE_TO_MAIN -> actions.onMoveRequestToMain(thread)
        }
    }

    val layout = LocalFoldableLayout.current
    val cover = layout.isCoverScreen

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val paneWidthDp = maxWidth.value.roundToInt()
        val compactPane = paneWidthDp < 320 || cover
        val rowDensity = when {
            cover -> RowDensityMode.COVER
            paneWidthDp < 300 -> RowDensityMode.COMPACT
            else -> RowDensityMode.NORMAL
        }
        Scaffold(
            contentWindowInsets = safeSystemBarInsets(),
            modifier = Modifier
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        event.isCtrlPressed && event.key == Key.K -> {
                            searching = true
                            true
                        }
                        searching && event.key == Key.Escape -> {
                            closeSearch()
                            true
                        }
                        else -> false
                    }
                }
                .then(if (searching) Modifier else Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)),
            topBar = {
                if (searching) {
                    SearchTopBar(query = query, onQuery = { query = it }, onClose = closeSearch)
                } else {
                    AdaptiveTopAppBar(
                        navigationIcon = {
                            IconButton(onClick = actions.onSettings) {
                                Avatar(
                                    name = status?.ownName.orEmpty(),
                                    url = status?.ownAvatar.orEmpty(),
                                    key = status?.ownId ?: "me",
                                    isGroup = false,
                                    size = if (cover) 28.dp else 32.dp,
                                )
                            }
                        },
                        title = {
                            Text(
                                text = stringResource(R.string.app_name),
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        actions = {
                            if (!compactPane) {
                                IconButton(onClick = actions.onContacts) {
                                    BadgedBox(badge = { if (pendingRequests > 0) Badge { Text(pendingRequests.toString()) } }) {
                                        Icon(Icons.Outlined.People, contentDescription = "Contacts")
                                    }
                                }
                            }
                            IconButton(onClick = { searching = true }) {
                                Icon(Icons.Outlined.Search, contentDescription = "Search")
                            }
                            OverflowMenu(
                                hasUnread = unreadChatCount > 0,
                                onMarkAllRead = actions.onMarkAllRead,
                                onJoinGroupLink = { showJoinGroupDialog = true },
                                onSettings = actions.onSettings,
                                onSavedMessages = actions.onSavedMessages,
                                showContacts = compactPane,
                                pendingRequests = pendingRequests,
                                onContacts = actions.onContacts,
                            )
                        },
                        scrollBehavior = scrollBehavior,
                    )
                }
            },
            floatingActionButton = {
                if (!searching) {
                    val ultra = LocalUltraExpressive.current
                    val fabSize = when {
                        cover && ultra -> 56.dp
                        cover -> 44.dp
                        ultra -> 116.dp
                        else -> 56.dp
                    }
                    val iconSize = when {
                        cover && ultra -> 26.dp
                        cover -> 20.dp
                        ultra -> 54.dp
                        else -> 24.dp
                    }
                    FloatingActionButton(
                        onClick = actions.onNewChat,
                        shape = if (ultra) MaterialShapes.SoftBurst.toShape() else RoundedCornerShape(if (cover) 14.dp else 20.dp),
                        containerColor = if (ultra) Color(0xFFFF9EA8) else MaterialTheme.colorScheme.primaryContainer,
                        contentColor = if (ultra) Color(0xFF1F1114) else MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(fabSize),
                    ) {
                        Icon(
                            Icons.Outlined.Edit,
                            contentDescription = "New chat",
                            modifier = Modifier.size(iconSize),
                        )
                    }
                }
            },
        ) { padding ->
            val ultra = LocalUltraExpressive.current
            val extraBottom = when {
                cover -> 68.dp
                ultra -> 180.dp
                else -> 120.dp
            }
            val listContentPadding = remember(padding, extraBottom) {
                ExtraBottomPaddingValues(padding, extraBottom = extraBottom)
            }
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    contentPadding = listContentPadding,
                    modifier = Modifier.fillMaxSize(),
                ) {
                if (searching && query.isNotBlank()) {
                    val chatHits = matches.filter { it.lastMessage != null || !drafts[it.ref.key].isNullOrBlank() }
                    val contactHits = matches.filter { it.lastMessage == null && drafts[it.ref.key].isNullOrBlank() && it.kind == "user" }.sortedBy { foldForSearch(it.name) }
                    val groupHits = matches.filter { it.lastMessage == null && drafts[it.ref.key].isNullOrBlank() && it.kind == "group" }.sortedBy { foldForSearch(it.name) }
                    val messageHits = messageSearchResults
                    if (matches.isEmpty() && !messageSearchBusy && messageHits.isEmpty()) {
                        item(key = "no-results", contentType = "no-results") {
                            Text(
                                "No results for “${query.trim()}”",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(24.dp),
                            )
                        }
                    }
                    if (chatHits.isNotEmpty()) {
                        item(key = "h-chat-hits", contentType = "header") { SectionHeader("Chats") }
                        items(chatHits, key = { it.key }, contentType = { "thread" }) { thread ->
                            ConversationRow(
                                thread = thread,
                                selected = thread.key == selectedKey,
                                typing = typing[thread.key],
                                draft = drafts[thread.ref.key],
                                swipeEnabled = false,
                                densityMode = rowDensity,
                                onClick = { actions.onOpen(thread) },
                                onLongClick = {},
                                onAction = {},
                            )
                        }
                    }
                    if (contactHits.isNotEmpty()) {
                        item(key = "h-contact-hits", contentType = "header") { SectionHeader("Contacts") }
                        items(contactHits.take(MAX_RESULTS), key = { it.key }, contentType = { "contact" }) { ContactRow(it, onClick = { actions.onOpen(it) }) }
                    }
                    if (groupHits.isNotEmpty()) {
                        item(key = "h-group-hits", contentType = "header") { SectionHeader("Groups") }
                        items(groupHits.take(MAX_RESULTS), key = { it.key }, contentType = { "contact" }) { ContactRow(it, onClick = { actions.onOpen(it) }) }
                    }
                    if (messageSearchBusy || messageHits.isNotEmpty()) {
                        item(key = "h-message-hits", contentType = "message-hits-header") {
                            MessagesSectionHeader(busy = messageSearchBusy)
                        }
                        items(
                            items = messageHits,
                            key = { hit -> "msg:${hit.ref.key}:${hit.message.id}:${hit.message.ts}" },
                            contentType = { "message-hit" },
                        ) { hit ->
                            MessageSearchHitRow(
                                hit = hit,
                                query = query.trim(),
                                onClick = {
                                    closeSearch()
                                    actions.onOpenSearchHit(hit)
                                },
                            )
                        }
                    }
                } else {
                    if (connectionNote != ConnectionNote.None) {
                        item(key = "connecting", contentType = "connecting") { ConnectionNoteRow(connectionNote) }
                    }
                    if (status?.state == "disconnected" || connectionError != null) {
                        item(key = "banner", contentType = "banner") {
                            StatusBanner(
                                text = connectionBannerText(status?.error, connectionError),
                                action = if (status?.state == "disconnected") "Reconnect" else null,
                                onAction = actions.onReconnect,
                            )
                        }
                    }
                    if (!searching && chats.isNotEmpty()) {
                        item(key = "filter-bar", contentType = "filter-bar") {
                            ChatFilterBar(
                                selected = filter,
                                unreadCount = unreadChatCount,
                                onSelect = { filter = it },
                                compact = compactPane,
                                cover = cover,
                            )
                        }
                    }
                    if (!searching && labelsUi.labels.isNotEmpty()) {
                        item(key = "label-chips", contentType = "label-chips") {
                            LabelChipsRow(labelsUi.labels, labelFilter) { labelFilter = it }
                        }
                    }
                    if (!searching && requestCount > 0) {
                        item(key = "requests-row", contentType = "official-row") {
                            OfficialAccountsRow(
                                text = "Message requests ($requestCount)",
                                hint = if (inRequests) "Back to all chats" else "People who are not your friends",
                                onClick = { showRequests = !inRequests },
                            )
                        }
                    }
                    if (!searching && officialCount > 0 && activeFilter == ChatFilter.OFFICIAL) {
                        item(key = "official-back", contentType = "official-row") {
                            OfficialAccountsRow(
                                text = "Hidden chats ($officialCount)",
                                hint = "Back to all chats",
                                onClick = { filter = ChatFilter.ALL },
                            )
                        }
                    }
                    if (chats.isEmpty()) {
                        item(key = "empty", contentType = "empty") { EmptyChats(cover = cover) }
                    } else if (visibleChats.isEmpty()) {
                        item(key = "empty-filtered", contentType = "empty") {
                            val inLabel = labelFilter != null && activeFilter == ChatFilter.ALL
                            val (title, subtitle) = if (inLabel) "No chats with this label" to "Long-press a chat and choose Labels to add it." else when (activeFilter) {
                                ChatFilter.OFFICIAL -> "No hidden chats" to "Chats you hide appear here."
                                ChatFilter.UNREAD -> "All caught up" to "No unread conversations right now."
                                ChatFilter.GROUPS -> "No group chats" to "Group conversations you join or create appear here."
                                ChatFilter.ALL -> "No chats yet" to "New messages appear here. Tap the pencil to write to a friend or group."
                            }
                            EmptyChats(
                                title = title,
                                subtitle = subtitle,
                                actionLabel = if (activeFilter != ChatFilter.ALL || inLabel) "View all chats" else null,
                                onAction = if (activeFilter != ChatFilter.ALL || inLabel) ({ filter = ChatFilter.ALL; labelFilter = null }) else null,
                                cover = cover,
                            )
                        }
                        if (officialCount > 0 && activeFilter == ChatFilter.ALL) {
                            item(key = "official-row", contentType = "official-row") {
                                OfficialAccountsRow(
                                    text = "Hidden chats ($officialCount)",
                                    hint = "Official accounts and chats you hid",
                                    onClick = { filter = ChatFilter.OFFICIAL },
                                )
                            }
                        }
                    } else {
                        if (pinnedChats.isNotEmpty()) {
                            item(key = "h-pinned", contentType = "header") { SectionHeader("Pinned") }
                            items(pinnedChats, key = { it.key }, contentType = { "thread" }) { thread ->
                                ConversationRow(
                                    thread = thread,
                                    selected = thread.key == selectedKey,
                                    typing = typing[thread.key],
                                    draft = drafts[thread.ref.key],
                                    vip = thread.key in vipKeys,
                                    swipeEnabled = true,
                                    densityMode = rowDensity,
                                    onClick = { actions.onOpen(thread) },
                                    onLongClick = { sheetFor = thread },
                                    onAction = { onRowAction(thread, it) },
                                )
                            }
                            if (otherChats.isNotEmpty()) item(key = "h-chats", contentType = "header") { SectionHeader("Chats") }
                        }
                        items(otherChats, key = { it.key }, contentType = { "thread" }) { thread ->
                            ConversationRow(
                                thread = thread,
                                selected = thread.key == selectedKey,
                                typing = typing[thread.key],
                                draft = drafts[thread.ref.key],
                                vip = thread.key in vipKeys,
                                swipeEnabled = true,
                                densityMode = rowDensity,
                                onClick = { actions.onOpen(thread) },
                                onLongClick = { sheetFor = thread },
                                onAction = { onRowAction(thread, it) },
                            )
                        }
                        if (officialCount > 0 && activeFilter == ChatFilter.ALL) {
                            item(key = "official-row", contentType = "official-row") {
                                OfficialAccountsRow(
                                    text = "Hidden chats ($officialCount)",
                                    hint = "Official accounts and chats you hid",
                                    onClick = { filter = ChatFilter.OFFICIAL },
                                )
                            }
                        }
                    }
                }
                }
                if (ultra && !searching) {
                    FourXBadge(
                        size = if (cover) 56.dp else 86.dp,
                        compact = cover,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(padding)
                            .padding(top = 4.dp, end = 12.dp),
                    )
                }
            }
        }
    }

    sheetFor?.let { thread ->
        ThreadActionsSheet(
            thread = thread,
            hidden = isChatHidden(thread, hideOfficialAccounts, hiddenChats) ||
                (activeFilter == ChatFilter.OFFICIAL && thread.isOfficialAccount && !isOfficialShownOverride(hiddenChats, thread.key)),
            showLabels = labelsUi.enabled,
            isRequest = thread.key in requestKeys,
            onDismiss = { sheetFor = null },
            onAction = { onRowAction(thread, it) },
        )
    }
    labelsFor?.let { thread -> LabelAssignSheet(thread.ref, labelsUi) { labelsFor = null } }
    muteFor?.let { thread ->
        MuteDialog(
            onDismiss = { muteFor = null },
            onPick = {
                actions.onMute(thread, it)
                muteFor = null
            },
        )
    }
    deleteFor?.let { thread ->
        DeleteConversationDialog(
            onDismiss = { deleteFor = null },
            onConfirm = {
                actions.onDelete(thread)
                deleteFor = null
            },
        )
    }
    if (showJoinGroupDialog) {
        JoinGroupLinkDialog(
            onDismiss = { showJoinGroupDialog = false },
            onJoin = { link ->
                showJoinGroupDialog = false
                actions.onJoinGroupLink(link)
            },
        )
    }
}

/**
 * Delegating [PaddingValues] that adds [extraBottom] without reading [base] during composition, so collapsing a
 * [MediumFlexibleTopAppBar] only re-measures the [LazyColumn] instead of recomposing [ThreadListScreen].
 */
private class ExtraBottomPaddingValues(
    private val base: PaddingValues,
    private val extraBottom: Dp,
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = base.calculateLeftPadding(layoutDirection)
    override fun calculateTopPadding(): Dp = base.calculateTopPadding()
    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = base.calculateRightPadding(layoutDirection)
    override fun calculateBottomPadding(): Dp = base.calculateBottomPadding() + extraBottom
    override fun equals(other: Any?): Boolean =
        other is ExtraBottomPaddingValues && base == other.base && extraBottom == other.extraBottom
    override fun hashCode(): Int = 31 * base.hashCode() + extraBottom.hashCode()
}

private const val MAX_RESULTS = 100

/** How far (fraction of the row width) a swiped row can travel. */
private const val SWIPE_MAX_FRACTION = 0.65f

/** Fraction of the row width a swipe must pass before releasing runs the action. */
internal const val SWIPE_THRESHOLD_FRACTION = 0.38f

/** Swipe distance that arms the row action: [SWIPE_THRESHOLD_FRACTION] of [rowWidthPx], or [fallbackPx] before measuring. */
internal fun swipeThresholdPx(rowWidthPx: Float, fallbackPx: Float): Float =
    if (rowWidthPx > 0f) rowWidthPx * SWIPE_THRESHOLD_FRACTION else fallbackPx

/** Whether releasing a swipe at [offsetPx] triggers the action (either direction). */
internal fun swipeTriggers(offsetPx: Float, thresholdPx: Float): Boolean = kotlin.math.abs(offsetPx) >= thresholdPx

/** Compact row that stands in for hidden Official Accounts and opens (or leaves) their own list. */
@Composable
private fun OfficialAccountsRow(text: String, hint: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Campaign, contentDescription = null, tint = colors.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private enum class RowDensityMode { COVER, COMPACT, NORMAL }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ChatFilterBar(
    selected: ChatFilter,
    unreadCount: Int,
    onSelect: (ChatFilter) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    cover: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val unreadLabel = when {
        unreadCount <= 0 -> "Unread"
        compact -> "Unread $unreadCount"
        else -> "Unread · $unreadCount"
    }
    val filters = listOf(
        ChatFilter.ALL to "All",
        ChatFilter.UNREAD to unreadLabel,
        ChatFilter.GROUPS to "Groups",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = if (compact) 10.dp else 16.dp, vertical = if (cover) 4.dp else 8.dp),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        filters.forEachIndexed { index, (filter, label) ->
            val shapes = when (index) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                filters.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            val isSelected = selected == filter
            val ultra = LocalUltraExpressive.current
            val padH = if (compact) 6.dp else 12.dp
            val padV = when {
                cover && ultra -> 10.dp
                ultra -> 18.dp
                cover -> 4.dp
                else -> 6.dp
            }
            ToggleButton(
                checked = isSelected,
                onCheckedChange = { onSelect(filter) },
                shapes = shapes,
                colors = ToggleButtonDefaults.tonalToggleButtonColors(
                    containerColor = colors.surfaceContainerHigh,
                    contentColor = colors.onSurfaceVariant,
                    checkedContainerColor = colors.primaryContainer,
                    checkedContentColor = colors.onPrimaryContainer,
                ),
                contentPadding = PaddingValues(horizontal = padH, vertical = padV),
                modifier = Modifier
                    .weight(1f)
                    .then(if (ultra && !cover) Modifier.height(76.dp) else Modifier)
                    .semantics { role = Role.RadioButton },
            ) {
                Text(
                    text = label,
                    style = when {
                        ultra && !cover -> MaterialTheme.typography.titleMedium
                        compact -> MaterialTheme.typography.labelMedium
                        else -> MaterialTheme.typography.labelLarge
                    },
                    fontWeight = if (isSelected || ultra) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchTopBar(query: String, onQuery: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val colors = MaterialTheme.colorScheme
    TopAppBar(
        windowInsets = safeTopBarInsets(),
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close search")
            }
        },
        title = {
            Surface(
                shape = CircleShape,
                color = colors.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 12.dp)
                    .height(44.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = "Search",
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = onQuery,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                            cursorBrush = SolidColor(colors.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focus),
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQuery("") }) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "Clear",
                                tint = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun OverflowMenu(
    hasUnread: Boolean,
    onMarkAllRead: () -> Unit,
    onJoinGroupLink: () -> Unit,
    onSettings: () -> Unit,
    onSavedMessages: () -> Unit,
    showContacts: Boolean = false,
    pendingRequests: Int = 0,
    onContacts: () -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    MessageExtras.init(LocalContext.current)
    val savedEnabled by MessageExtras.savedEnabled.collectAsState()
    Box {
        IconButton(onClick = { open = true }) {
            BadgedBox(badge = { if (showContacts && pendingRequests > 0) Badge() }) {
                Icon(Icons.Outlined.MoreVert, contentDescription = "More options")
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (showContacts) {
                DropdownMenuItem(
                    text = { Text(if (pendingRequests > 0) "Contacts ($pendingRequests)" else "Contacts") },
                    onClick = {
                        open = false
                        onContacts()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("Mark all read") },
                enabled = hasUnread,
                onClick = {
                    open = false
                    onMarkAllRead()
                },
            )
            DropdownMenuItem(
                text = { Text("Join group by link") },
                onClick = {
                    open = false
                    onJoinGroupLink()
                },
            )
            if (savedEnabled) {
                DropdownMenuItem(
                    text = { Text("Saved messages") },
                    onClick = {
                        open = false
                        onSavedMessages()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text("Settings") },
                onClick = {
                    open = false
                    onSettings()
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConversationRow(
    thread: ThreadSummary,
    /** The chat open beside the list (tablets). */
    selected: Boolean = false,
    typing: TypingInfo?,
    draft: String? = null,
    /** Shows a small star: a VIP chat (always notifies). */
    vip: Boolean = false,
    swipeEnabled: Boolean = true,
    densityMode: RowDensityMode = RowDensityMode.NORMAL,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onAction: (RowAction) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val unread = thread.unread > 0
    val last = thread.lastMessage
    val rowBackground = if (selected) colors.surfaceContainerHighest else colors.background
    val privacy = LocalScreenPrivacy.current
    val avatarSize = when (densityMode) {
        RowDensityMode.COVER -> 40.dp
        RowDensityMode.COMPACT -> 44.dp
        RowDensityMode.NORMAL -> 52.dp
    }
    val rowMinHeight = when (densityMode) {
        RowDensityMode.COVER -> 56.dp
        RowDensityMode.COMPACT -> 64.dp
        RowDensityMode.NORMAL -> 72.dp
    }
    val rowHPad = when {
        selected -> 8.dp
        densityMode == RowDensityMode.COVER || densityMode == RowDensityMode.COMPACT -> 12.dp
        else -> 16.dp
    }
    val rowVPad = when {
        selected -> 8.dp
        densityMode == RowDensityMode.COVER -> 6.dp
        densityMode == RowDensityMode.COMPACT -> 8.dp
        else -> 10.dp
    }
    val avatarGap = if (densityMode == RowDensityMode.NORMAL) 14.dp else 10.dp

    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val reducedMotion = LocalReducedMotion.current
    val labelRevealStartPx = with(density) { 36.dp.toPx() }
    val labelRevealSpanPx = with(density) { 84.dp.toPx() }
    val resetSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()

    var offsetX by remember(thread.key) { mutableFloatStateOf(0f) }
    var armed by remember(thread.key) { mutableStateOf(false) }
    var resetJob by remember(thread.key) { mutableStateOf<Job?>(null) }
    val latestThread by rememberUpdatedState(thread)
    val latestOnAction by rememberUpdatedState(onAction)
    val latestResetSpec by rememberUpdatedState(resetSpec)

    fun settleBack() {
        resetJob?.cancel()
        armed = false
        val start = offsetX
        if (start == 0f) return
        if (reducedMotion) {
            offsetX = 0f
            return
        }
        resetJob = scope.launch {
            animate(
                initialValue = start,
                targetValue = 0f,
                animationSpec = latestResetSpec,
            ) { value, _ ->
                offsetX = value
            }
        }
    }

    Box(Modifier.fillMaxWidth()) {
        if (offsetX != 0f) {
            val swipingRight = offsetX > 0f
            val progress = ((abs(offsetX) - labelRevealStartPx) / labelRevealSpanPx).coerceIn(0f, 1f)
            val pillColor = when {
                swipingRight && armed -> colors.primary
                swipingRight -> colors.primaryContainer
                armed -> colors.secondary
                else -> colors.secondaryContainer
            }
            val pillContentColor = when {
                swipingRight && armed -> colors.onPrimary
                swipingRight -> colors.onPrimaryContainer
                armed -> colors.onSecondary
                else -> colors.onSecondaryContainer
            }
            val pillIcon = when {
                swipingRight && unread -> Icons.Outlined.Drafts
                swipingRight -> Icons.Outlined.MarkChatUnread
                thread.pinned -> Icons.Filled.PushPin
                else -> Icons.Outlined.PushPin
            }
            val pillLabel = when {
                swipingRight && unread -> "Read"
                swipingRight -> "Unread"
                thread.pinned -> "Unpin"
                else -> "Pin"
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(pillColor)
                    .padding(horizontal = 24.dp),
                contentAlignment = if (swipingRight) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.graphicsLayer {
                        // Fades in only once the revealed strip is wide enough for the whole label, so it never shows clipped.
                        alpha = progress
                    },
                ) {
                    if (swipingRight) {
                        Icon(pillIcon, contentDescription = null, tint = pillContentColor, modifier = Modifier.size(22.dp))
                        Text(
                            pillLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = pillContentColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    } else {
                        Text(
                            pillLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = pillContentColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Icon(pillIcon, contentDescription = null, tint = pillContentColor, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.roundToInt(), 0) }
                .background(colors.background)
                .pointerInput(swipeEnabled, thread.key) {
                    if (!swipeEnabled) return@pointerInput
                    // Like Gmail/Messages: the action arms at ~38% of the row width and the row can travel up to 65%.
                    val fallbackThresholdPx = 72.dp.toPx()
                    val fallbackMaxSwipePx = 140.dp.toPx()
                    var crossed = false
                    detectHorizontalDragGestures(
                        onDragStart = {
                            resetJob?.cancel()
                            val thresholdPx = swipeThresholdPx(size.width.toFloat(), fallbackThresholdPx)
                            crossed = abs(offsetX) >= thresholdPx
                            armed = crossed
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            val widthPx = size.width.toFloat()
                            val thresholdPx = swipeThresholdPx(widthPx, fallbackThresholdPx)
                            val maxSwipePx = if (widthPx > 0f) widthPx * SWIPE_MAX_FRACTION else fallbackMaxSwipePx
                            val damped = if (abs(offsetX) > thresholdPx && offsetX * dragAmount > 0f) {
                                dragAmount * 0.35f
                            } else {
                                dragAmount
                            }
                            offsetX = (offsetX + damped).coerceIn(-maxSwipePx, maxSwipePx)
                            val nowCrossed = abs(offsetX) >= thresholdPx
                            if (nowCrossed && !crossed) {
                                crossed = true
                                armed = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            } else if (!nowCrossed && crossed) {
                                crossed = false
                                armed = false
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        onDragEnd = {
                            val thresholdPx = swipeThresholdPx(size.width.toFloat(), fallbackThresholdPx)
                            val current = latestThread
                            when {
                                offsetX > 0f && swipeTriggers(offsetX, thresholdPx) -> latestOnAction(if (current.unread > 0) RowAction.READ else RowAction.UNREAD)
                                offsetX < 0f && swipeTriggers(offsetX, thresholdPx) -> latestOnAction(if (current.pinned) RowAction.UNPIN else RowAction.PIN)
                            }
                            settleBack()
                        },
                        onDragCancel = { settleBack() },
                    )
                }
                .then(if (selected) Modifier.padding(horizontal = 8.dp, vertical = 2.dp) else Modifier),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = rowMinHeight)
                    .then(if (selected) Modifier.clip(RoundedCornerShape(16.dp)) else Modifier)
                    .background(rowBackground)
                    .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                    .padding(horizontal = rowHPad, vertical = rowVPad),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(thread.name, thread.avatar, key = thread.key, isGroup = thread.kind == "group", size = avatarSize)
                Spacer(Modifier.width(avatarGap))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                displayChatName(thread.name, thread.kind == "group", privacy.hideNames),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            LabelDots(LocalChatLabels.current.byThread[thread.key].orEmpty())
                            if (thread.isMuted) {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Outlined.NotificationsOff,
                                    contentDescription = "Muted",
                                    modifier = Modifier.size(16.dp),
                                    tint = colors.onSurfaceVariant,
                                )
                            }
                        }
                        if (last != null || thread.pinned) {
                            Spacer(Modifier.width(8.dp))
                            if (last != null) {
                                if (typing == null && last.isSelf) {
                                    DeliveryIcon(deliveryState(last), tint = colors.onSurfaceVariant, background = rowBackground)
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(
                                    formatListTime(last.ts),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (unread) colors.primary else colors.onSurfaceVariant,
                                )
                            }
                            if (vip) {
                                if (last != null) Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Filled.Star,
                                    contentDescription = "VIP",
                                    modifier = Modifier.size(14.dp),
                                    tint = colors.tertiary,
                                )
                            }
                            if (thread.pinned) {
                                if (last != null || vip) Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Outlined.PushPin,
                                    contentDescription = "Pinned",
                                    modifier = Modifier.size(14.dp),
                                    tint = colors.onSurfaceVariant.copy(alpha = 0.7f),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val mentioned = last?.mentionsMe == true && unread
                        val draftSnippet = formatDraftSnippet(draft)
                        val showDraft = typing == null && draftSnippet != null
                        val thumb = if (!privacy.hideLatest && typing == null && !showDraft && last?.recalled != true) {
                            last?.attachment?.thumb?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                        if (thumb != null) {
                            val thumbPlaceholder = remember(colors.surfaceContainerHigh) { ColorPainter(colors.surfaceContainerHigh) }
                            AsyncImage(
                                model = thumb,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                placeholder = thumbPlaceholder,
                                error = thumbPlaceholder,
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        if (privacy.hideLatest) {
                            // Draft, typing line and preview all give away what is going on in the chat.
                            Text(
                                text = HIDDEN_PREVIEW,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                        } else if (showDraft) {
                            val draftAnnotated = remember(draftSnippet, colors.primary, colors.onSurfaceVariant) {
                                buildAnnotatedString {
                                    withStyle(SpanStyle(color = colors.primary, fontWeight = FontWeight.SemiBold)) {
                                        append("Draft: ")
                                    }
                                    withStyle(SpanStyle(color = colors.onSurfaceVariant, fontWeight = FontWeight.Normal)) {
                                        append(draftSnippet)
                                    }
                                }
                            }
                            Text(
                                text = draftAnnotated,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Text(
                                text = when {
                                    typing != null -> if (thread.kind == "group" && typing.name.isNotBlank()) "${typing.name} is typing…" else "typing…"
                                    else -> preview(last)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (unread && typing == null) FontWeight.SemiBold else FontWeight.Normal,
                                color = when {
                                    typing != null -> colors.primary
                                    unread -> colors.onSurface
                                    else -> colors.onSurfaceVariant
                                },
                                fontStyle = if (typing == null && last?.recalled == true) FontStyle.Italic else FontStyle.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (mentioned) {
                            Spacer(Modifier.width(8.dp))
                            CountBadge("@", colors.primary, colors.onPrimary)
                        }
                        if (unread) {
                            Spacer(Modifier.width(6.dp))
                            CountBadge(
                                text = if (thread.unread > 99) "99+" else thread.unread.toString(),
                                color = if (thread.isMuted) colors.outline else colors.primary,
                                contentColor = if (thread.isMuted) colors.surface else colors.onPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessagesSectionHeader(busy: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Messages",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
            )
        }
    }
}

private fun windowSnippet(text: String, ranges: List<IntRange>): String {
    val first = ranges.firstOrNull() ?: return text
    if (first.first <= 24) return text
    var cut = (first.first - 16).coerceAtLeast(0)
    val space = text.indexOf(' ', startIndex = cut)
    if (space in cut..(cut + 8) && space < first.first) {
        cut = space + 1
    }
    return "…" + text.substring(cut)
}

@Composable
private fun MessageSearchHitRow(
    hit: MessageSearchHit,
    query: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val privacy = LocalScreenPrivacy.current
    val shownName = hit.threadName.ifBlank { hit.message.fromName.ifBlank { hit.threadId } }
    val displayName = displayChatName(shownName, hit.threadKind == "group", privacy.hideNames)
    val rawSnippet = remember(hit.message.text, hit.message.attachment?.title) {
        hit.message.text
            .ifBlank { hit.message.attachment?.title.orEmpty() }
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }
    val annotatedSnippet = remember(rawSnippet, query, colors.primary) {
        val initialRanges = findHighlightRanges(rawSnippet, query)
        val windowed = windowSnippet(rawSnippet, initialRanges)
        val ranges = if (windowed === rawSnippet) initialRanges else findHighlightRanges(windowed, query)
        buildAnnotatedString {
            var cursor = 0
            for (range in ranges) {
                if (range.first > cursor) {
                    append(windowed.substring(cursor, range.first))
                }
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = colors.primary)) {
                    append(windowed.substring(range.first, range.last + 1))
                }
                cursor = range.last + 1
            }
            if (cursor < windowed.length) {
                append(windowed.substring(cursor))
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 72.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(
            name = displayName,
            url = hit.threadAvatar,
            key = hit.ref.key,
            isGroup = hit.threadKind == "group",
            size = 52.dp,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatListTime(hit.message.ts),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (privacy.hideLatest) AnnotatedString(HIDDEN_PREVIEW) else annotatedSnippet,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThreadActionsSheet(
    thread: ThreadSummary,
    hidden: Boolean,
    showLabels: Boolean,
    isRequest: Boolean = false,
    onDismiss: () -> Unit,
    onAction: (RowAction) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val unread = thread.unread > 0
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(thread.name, thread.avatar, key = thread.key, isGroup = thread.kind == "group", size = 44.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = displayChatName(thread.name, thread.kind == "group", LocalScreenPrivacy.current.hideNames),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = buildList {
                        if (thread.kind == "group") add("Group")
                        if (thread.pinned) add("Pinned")
                        if (thread.isMuted) add("Muted")
                    }.joinToString(" · ")
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                color = colors.outlineVariant.copy(alpha = 0.6f),
            )
            SheetActionRow(
                label = if (thread.pinned) "Unpin" else "Pin",
                icon = if (thread.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                onClick = { onAction(if (thread.pinned) RowAction.UNPIN else RowAction.PIN) },
            )
            if (showLabels) {
                SheetActionRow(label = "Labels", icon = Icons.Outlined.Sell, onClick = { onAction(RowAction.LABELS) })
            }
            if (thread.isMuted) {
                SheetActionRow(
                    label = "Unmute",
                    icon = Icons.Outlined.Notifications,
                    onClick = { onAction(RowAction.UNMUTE) },
                )
            } else {
                SheetActionRow(
                    label = "Mute…",
                    icon = Icons.Outlined.NotificationsOff,
                    onClick = { onAction(RowAction.MUTE) },
                )
            }
            if (unread) {
                SheetActionRow(
                    label = "Mark as read",
                    icon = Icons.Outlined.Drafts,
                    onClick = { onAction(RowAction.READ) },
                )
            } else {
                SheetActionRow(
                    label = "Mark as unread",
                    icon = Icons.Outlined.MarkChatUnread,
                    onClick = { onAction(RowAction.UNREAD) },
                )
            }
            if (thread.isOfficialAccount) {
                SheetActionRow(
                    label = "Hide official accounts",
                    icon = Icons.Outlined.VisibilityOff,
                    onClick = { onAction(RowAction.HIDE_OFFICIAL) },
                )
            }
            if (isRequest) {
                SheetActionRow(
                    label = "Move to main list",
                    icon = Icons.Outlined.MarkChatUnread,
                    onClick = { onAction(RowAction.MOVE_TO_MAIN) },
                )
            }
            if (hidden) {
                SheetActionRow(
                    label = "Unhide",
                    icon = Icons.Outlined.Visibility,
                    onClick = { onAction(RowAction.UNHIDE_CHAT) },
                )
            } else {
                SheetActionRow(
                    label = "Hide chat",
                    icon = Icons.Outlined.VisibilityOff,
                    onClick = { onAction(RowAction.HIDE_CHAT) },
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                color = colors.outlineVariant.copy(alpha = 0.6f),
            )
            SheetActionRow(
                label = "Delete",
                icon = Icons.Outlined.Delete,
                destructive = true,
                onClick = { onAction(RowAction.DELETE) },
            )
        }
    }
}

@Composable
private fun SheetActionRow(
    label: String,
    icon: ImageVector,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .defaultMinSize(minHeight = 52.dp)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = tint,
        )
    }
}

@Composable
fun MenuEntry(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    DropdownMenuItem(
        text = { Text(label, color = color) },
        leadingIcon = { Icon(icon, null, tint = color) },
        onClick = onClick,
    )
}

/** A slim, static line (no animation: it can stay up while offline, and spinning costs battery) under the top bar. */
@Composable
private fun ConnectionNoteRow(note: ConnectionNote) {
    val waiting = note == ConnectionNote.WaitingForConnection
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (waiting) Icons.Outlined.WifiOff else Icons.Outlined.Sync,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = if (waiting) "Waiting for a connection…" else "Connecting…",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun StatusBanner(text: String, action: String?, onAction: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.WifiOff, null, Modifier.size(20.dp))
            Spacer(Modifier.size(12.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EmptyChats(
    title: String = "No chats yet",
    subtitle: String = "New messages appear here. Tap the pencil to write to a friend or group.",
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    cover: Boolean = false,
) {
    Box(Modifier.fillMaxWidth().padding(top = if (cover) 24.dp else 88.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(MaterialShapes.SoftBurst.toShape())
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.Chat,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp),
            )
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) {
                    Text(actionLabel)
                }
            }
        }
    }
}
