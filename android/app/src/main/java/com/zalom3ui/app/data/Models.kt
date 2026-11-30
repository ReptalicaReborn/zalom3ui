package com.zalom3ui.app.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** Mirrors `SessionStatus` in the server's src/session.ts. */
@Immutable
@Serializable
data class SessionStatus(
    val state: String,
    val qrImage: String? = null,
    val scannedBy: String? = null,
    val ownId: String? = null,
    val ownName: String? = null,
    val ownAvatar: String? = null,
    val error: String? = null,
    /** A saved session couldn't reach Zalo and is being retried; a QR login can replace it. */
    val retrying: Boolean = false,
    /**
     * `logging_in` is the saved session reconnecting in the background (cold start, retry waits included), not a
     * fresh QR login: the chats are already on the phone. Absent from older cores, where it stays false.
     */
    val resuming: Boolean = false,
    /**
     * Why a `logged_out` session is logged out when Zalo ended it: "elsewhere" (logged out / kicked from another
     * device) or "expired" (the saved session was rejected). Null otherwise and from older cores. The chats stay cached
     * but the login screen shows (ui/HomeGate.kt), with the reason (ui/ConnectionText.kt).
     */
    val loggedOutReason: String? = null,
) {
    /** Logged in, whether or not the chat listener is connected (a paused session is still logged in). */
    val isLoggedIn: Boolean get() = state == "ready" || state == "disconnected" || state == "paused"

    /**
     * The saved session is reconnecting in the background and nothing else needs the user: show the saved chats with a
     * "Connecting…" note instead of the login screen (ui/HomeGate.kt). False for a QR login, a rejected session and
     * when logged in.
     */
    fun connectingWithSavedSession(): Boolean = state == "logging_in" && resuming && qrImage == null

    /** The chat listener was stopped on purpose ("Stay connected"); not an error, and not "opened somewhere else". */
    val isPaused: Boolean get() = state == "paused"
}

@Immutable
@Serializable
data class CallInfo(
    val video: Boolean = false,
    val missed: Boolean = false,
    val outgoing: Boolean = false,
)

/** A poll message's pointer to its poll; the options and votes come from [PollDetail]. */
@Immutable
@Serializable
data class PollRef(
    val pollId: Long,
    val question: String = "",
    /** Set when the message reports a change (vote, close) rather than the poll's creation. */
    val event: String? = null,
)

@Immutable
@Serializable
data class PollVoter(val id: String, val name: String = "")

@Immutable
@Serializable
data class PollOption(
    val id: Long,
    val text: String,
    val votes: Int = 0,
    val voted: Boolean = false,
    /** Empty for anonymous polls and while results are hidden. */
    val voters: List<PollVoter> = emptyList(),
)

/** Mirrors `PollView` in the server's src/polls.ts. */
@Immutable
@Serializable
data class PollDetail(
    val pollId: Long,
    val question: String = "",
    val creatorId: String = "",
    val creatorName: String = "",
    val closed: Boolean = false,
    val expired: Boolean = false,
    /** Epoch ms of the deadline, 0 for none. */
    val expiresAt: Long = 0,
    val createdAt: Long = 0,
    val allowMultiple: Boolean = false,
    val allowAddOptions: Boolean = false,
    val anonymous: Boolean = false,
    /** Counts and voters are hidden until you vote. */
    val resultsHidden: Boolean = false,
    val totalVotes: Int = 0,
    val voterCount: Int = 0,
    val myVotes: List<Long> = emptyList(),
    val canVote: Boolean = true,
    val canAddOptions: Boolean = false,
    val canClose: Boolean = false,
    val options: List<PollOption> = emptyList(),
) {
    /** Bar length for [option]: its share of all votes, 0..1. */
    fun share(option: PollOption): Float =
        if (resultsHidden || totalVotes <= 0) 0f else (option.votes.toFloat() / totalVotes).coerceIn(0f, 1f)

    /** "5 votes", "1 vote", "No votes yet", or a hint while results are hidden. */
    val votesLabel: String get() = when {
        resultsHidden -> "Vote to see results"
        totalVotes <= 0 -> "No votes yet"
        totalVotes == 1 -> "1 vote"
        else -> "$totalVotes votes"
    }
}

/** What the create-poll dialog sends. [expiresAt] is epoch ms, 0 for no deadline. */
@Immutable
data class CreatePollRequest(
    val question: String,
    val options: List<String>,
    val allowMultiple: Boolean = false,
    val allowAddOptions: Boolean = false,
    val expiresAt: Long = 0,
) {
    /** Needs a question and at least two different non-blank options. */
    val isValid: Boolean get() = question.isNotBlank() && options.map { it.trim() }.filter { it.isNotEmpty() }.toSet().size >= 2
}

@Immutable
@Serializable
data class StickerRef(
    val id: Long,
    val catId: Long = 0,
    val type: Int = 0,
)

/** Mirrors `Attachment` in the server's src/store.ts. Messages cached by older servers only have title/href/thumb. */
@Immutable
@Serializable
data class Attachment(
    /** "photo", "sticker", "gif", "video", "voice", "file", "link", "embed", "contact", "location", "call", "poll" or "other". */
    val kind: String? = null,
    val title: String? = null,
    val description: String? = null,
    val href: String? = null,
    val thumb: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    /** Video and voice length in ms. */
    val duration: Long? = null,
    /** File size in bytes. */
    val size: Long? = null,
    val fileExt: String? = null,
    val sticker: StickerRef? = null,
    val userId: String? = null,
    /** Call log entries ("Missed voice call", "Incoming video call"…). */
    val call: CallInfo? = null,
    /** Poll messages. */
    val poll: PollRef? = null,
    /** Call-to-action button label on OA / ZNS link cards (e.g. "ĐẶT LẠI MÃ PIN"). */
    val actionLabel: String? = null,
    /** Detected one-time verification / OTP code (4–8 digits). */
    val otp: String? = null,
    /** Embeds and link previews: the source domain shown under the title. */
    val domain: String? = null,
    /** Contact cards: the shared person's phone number, when the card carries one. */
    val phone: String? = null,
) {
    /** The picture to show for a photo, GIF or sticker (ignoring local phone URIs from history backups). */
    val image: String? get() = when (kind) {
        "sticker" -> remoteThumb
        "photo" -> remoteThumb ?: remoteHref
        // Zalo also labels some GIFs as videos; those draw like GIFs too.
        "gif", "video" -> com.zalom3ui.app.ui.gifPictureOf(this)
        else -> null
    }

    val remoteThumb: String? get() = thumb?.takeIf(::isRemoteMediaUrl)
    val remoteHref: String? get() = href?.takeIf(::isRemoteMediaUrl)
}

internal fun isLocalMediaUri(value: String?): Boolean {
    val s = value?.trim() ?: return false
    return s.startsWith("content://", ignoreCase = true) ||
        s.startsWith("file://", ignoreCase = true) ||
        s.startsWith("/storage/", ignoreCase = true) ||
        s.startsWith("/sdcard/", ignoreCase = true) ||
        s.startsWith("/data/", ignoreCase = true) ||
        s.startsWith("/mnt/", ignoreCase = true)
}

internal fun isRemoteMediaUrl(value: String?): Boolean {
    val s = value?.trim() ?: return false
    return s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)
}

@Immutable
@Serializable
data class Quote(
    val msgId: String,
    val fromId: String = "",
    val fromName: String = "",
    val text: String = "",
)

@Immutable
@Serializable
data class Mention(
    val uid: String,
    val pos: Int,
    val len: Int,
)

@Immutable
@Serializable
data class ReactionSummary(
    val key: String,
    val emoji: String,
    /** Every tap of this reaction from everyone: Zalo lets a person give the same one again and again. */
    val count: Int,
    val mine: Boolean = false,
    /** How many different people gave it (0 from an older core, which only sends [count]). */
    val people: Int = 0,
    /** How many times I gave it. */
    val mineCount: Int = 0,
)

/** Mirrors `ChatMessage` in the server's src/store.ts. */
@Immutable
@Serializable
data class ChatMessage(
    val id: String,
    val cliMsgId: String = "",
    val threadId: String,
    val threadKind: String,
    val fromId: String = "",
    val fromName: String = "",
    val isSelf: Boolean = false,
    val ts: Long,
    val msgType: String = "",
    val text: String,
    val attachment: Attachment? = null,
    val quote: Quote? = null,
    val mentions: List<Mention> = emptyList(),
    val recalled: Boolean = false,
    /** What a recalled message said, when "Keep recalled messages" was on as it was recalled (Settings → Extras). */
    val recalledText: String? = null,
    val recalledAttachment: Attachment? = null,
    val reactions: List<ReactionSummary> = emptyList(),
    val mentionsMe: Boolean = false,
    /** "sent", "delivered" or "seen"; only on our own messages. */
    val status: String? = null,
    /** Group chats only: how many members have seen it. */
    val seenCount: Int? = null,
    /** One-time code the server found in an incoming message (a card's code or one in the text). */
    val otp: String? = null,
) {
    /** Plain text messages ("webchat" in Zalo) are the only kind the server can forward. */
    val isText: Boolean get() = !recalled && attachment == null && msgType == "webchat"

    /** A recalled message whose original was kept. */
    val hasKeptOriginal: Boolean get() = recalled && (recalledText != null || recalledAttachment != null)
}

/** Mirrors `ThreadSummary` in the server's src/store.ts. */
@Immutable
@Serializable
data class ThreadSummary(
    val id: String,
    val kind: String,
    val name: String,
    val avatar: String = "",
    val lastMessage: ChatMessage? = null,
    val unread: Int = 0,
    val pinned: Boolean = false,
    /** Epoch ms the mute ends, -1 for "until turned off", null when not muted. */
    val mutedUntil: Long? = null,
    /** Official Account / ZNS sender (news, shops, banks); detected by the core. */
    val isOfficialAccount: Boolean = false,
) {
    val key: String get() = "$kind:$id"
    val isMuted: Boolean get() = mutedUntil != null
}

@Immutable
@Serializable
data class ThreadSummaryInfo(
    val id: String,
    val kind: String,
    val name: String,
)

@Immutable
@Serializable
data class ThreadMessages(
    val thread: ThreadSummaryInfo? = null,
    val messages: List<ChatMessage>,
)

@Immutable
@Serializable
data class GroupMember(
    val id: String,
    val name: String,
)

/** A friend (`GET /friends`). */
@Immutable
@Serializable
data class Person(
    val id: String,
    val name: String,
    val avatar: String = "",
)

/** Someone who asked to be my friend (`GET /friend-requests`). */
@Immutable
@Serializable
data class FriendRequest(
    val id: String,
    val name: String,
    val avatar: String = "",
    val message: String = "",
    val time: Long = 0,
)

/** `GET /users/find?phone=`. */
@Immutable
@Serializable
data class FoundUser(
    val id: String,
    val name: String,
    val avatar: String = "",
    val isFriend: Boolean = false,
    /** I already sent them a friend request. */
    val requested: Boolean = false,
)

@Immutable
@Serializable
data class StickerInfo(
    val id: Long,
    val catId: Long = 0,
    val type: Int = 0,
    val url: String,
)

@Immutable
@Serializable
data class CreatedGroup(
    val groupId: String,
    /** People Zalo did not add (they blocked strangers, or are in too many groups). */
    val failed: List<String> = emptyList(),
)

@Immutable
@Serializable
data class AddMembersResult(
    val failed: List<String> = emptyList(),
)

/** Lightweight thread identity returned by `GET /api/threads/user/{id}/info` commonGroups. */
@Immutable
@Serializable
data class ThreadInfo(
    val id: String,
    val kind: String,
    val name: String,
    val avatar: String = "",
) {
    val ref: ThreadRef get() = ThreadRef(kind, id)
}

/** `GET /api/threads/user/{id}/info`. */
@Immutable
@Serializable
data class UserThreadInfo(
    val lastOnline: Long? = null,
    val commonGroups: List<ThreadInfo> = emptyList(),
)

/** `GET`/`POST /api/groups/{id}/link`. */
@Immutable
@Serializable
data class GroupLinkInfo(
    val link: String? = null,
    val enabled: Boolean = false,
    val expirationDate: Long? = null,
)

/** `POST /api/groups/join-link`. */
@Immutable
@Serializable
data class JoinGroupLinkResponse(
    val groupId: String? = null,
)

/** One item from `GET /api/groups/{id}/board` or `POST /api/groups/{id}/notes`. */
@Immutable
@Serializable
data class BoardItem(
    val id: String,
    val kind: String,
    val title: String,
    val creatorId: String = "",
    val createTime: Long = 0L,
    val pinned: Boolean = false,
)

/** `GET /api/groups/{id}/board`. */
@Immutable
@Serializable
data class BoardResponse(
    val items: List<BoardItem> = emptyList(),
)

/** `GET /threads/:kind/:id/info`: last-online and common groups for users, members for groups. */
@Immutable
@Serializable
data class ThreadDetails(
    val lastOnline: Long? = null,
    val members: List<GroupMember>? = null,
    val commonGroups: List<ThreadInfo> = emptyList(),
)

@Immutable
data class ThreadRef(val kind: String, val id: String) {
    val key: String get() = "$kind:$id"
}

/** One hit from `GET /api/search?q=...`. */
@Immutable
@Serializable
data class MessageSearchHit(
    val threadId: String,
    val threadKind: String,
    val threadName: String = "",
    val threadAvatar: String = "",
    val message: ChatMessage,
) {
    val ref: ThreadRef get() = ThreadRef(threadKind, threadId)
}

typealias QuotedMessage = Quote
typealias MentionDraft = Mention

/** Optimistic outgoing message kept in [com.zalom3ui.app.ui.ChatState.pending] until sent or dismissed. */
@Immutable
data class PendingMessage(
    val localId: String,
    val text: String,
    val ts: Long,
    val quote: QuotedMessage? = null,
    val quoteId: String? = null,
    val mentions: List<MentionDraft> = emptyList(),
    val failed: Boolean = false,
    val error: String? = null,
)

/** Text and/or media URIs shared into Zalỏ from another app via ACTION_SEND / ACTION_SEND_MULTIPLE. */
@Immutable
data class PendingShare(
    val text: String? = null,
    val uris: List<android.net.Uri> = emptyList(),
    /** Present when the user picked a Direct Share conversation shortcut from the Android share sheet. */
    val target: ThreadRef? = null,
)

/** Zalo's six quick reactions, in the order the official app shows them. */
val QUICK_REACTIONS = listOf(
    "heart" to "❤️",
    "like" to "👍",
    "haha" to "😆",
    "wow" to "😮",
    "cry" to "😭",
    "angry" to "😡",
)

/** Values accepted by `PUT /threads/:kind/:id/mute`. */
enum class MuteOption(val apiValue: String, val label: String) {
    ONE_HOUR("1h", "For 1 hour"),
    FOUR_HOURS("4h", "For 4 hours"),
    UNTIL_8AM("8am", "Until 8 AM"),
    FOREVER("forever", "Until I turn it back on"),
}

/** Someone is calling (`call` event, type "incoming"); answering happens in the official Zalo app. */
@Immutable
@Serializable
data class IncomingCall(
    val callId: String = "",
    val callerId: String = "",
    val video: Boolean = false,
    val group: Boolean = false,
    val groupId: String? = null,
    val ts: Long = 0,
    val callerName: String = "",
    val groupName: String? = null,
)

/** `GET /calls/current`: the call this account is answering or on. [connectedAt] is epoch millis, 0 until connected. */
@Immutable
@Serializable
data class CurrentCall(
    val callId: String = "",
    val callerId: String = "",
    val callerName: String = "",
    val video: Boolean = false,
    /** "connecting", "calling" / "ringing" (a call we placed) or "connected". */
    val state: String = "",
    val connectedAt: Long = 0,
    /** A call we placed; [callerId] / [callerName] are then the person called. */
    val outgoing: Boolean = false,
)

sealed interface ServerEvent {
    data class Status(val status: SessionStatus) : ServerEvent
    /** [notify]: the server thinks a phone should show it (not mine, not muted, not open, not old). */
    data class Message(
        val message: ChatMessage,
        val notify: Boolean = false,
        val threadName: String = "",
        /** Only the chat's mute kept [notify] false: the message would have notified in an unmuted chat. */
        val muted: Boolean = false,
    ) : ServerEvent
    /** Several [Message]s that arrived together (a replay after reconnecting, a group's history), in order. */
    data class Messages(val messages: List<Message>) : ServerEvent
    /** The chat was read (here or in another client): its notification can go. */
    data class Read(val thread: ThreadRef) : ServerEvent
    data class CallIncoming(val call: IncomingCall) : ServerEvent
    /** The call stopped ringing (answered elsewhere, cancelled, ended); [callId] may be empty. [act] says why ("declined", "busy", "no_answer"...). */
    data class CallEnded(val callId: String, val act: String = "") : ServerEvent
    /** A call we placed: the other phone is ringing. */
    data class CallRinging(val callId: String) : ServerEvent
    /** The call was answered and its media is up; [connectedAt] is epoch millis. */
    data class CallConnected(
        val callId: String,
        val callerId: String,
        val callerName: String,
        val video: Boolean,
        val connectedAt: Long,
    ) : ServerEvent
    /** The other side turned its camera or microphone on or off during the call. */
    data class CallPeer(val callId: String, val cameraOn: Boolean, val muted: Boolean) : ServerEvent
    data class MessageUpdated(val message: ChatMessage) : ServerEvent
    /** Several messages changed together (a receipt covering many, reactions), each once with its latest state. */
    data class MessagesUpdated(val messages: List<ChatMessage>) : ServerEvent
    data class MessageDeleted(val thread: ThreadRef, val id: String) : ServerEvent
    data class Typing(val thread: ThreadRef, val uid: String, val name: String) : ServerEvent
    data object ThreadsChanged : ServerEvent
    /** Zalo chat labels changed (here or on another device); only acted on while Settings → Extras → Labels is on. */
    data object LabelsChanged : ServerEvent
    /** Byte progress of one outgoing upload in [thread]; [done] means that upload finished (or failed). Sent ~10 times a second. */
    data class UploadProgress(
        val thread: ThreadRef,
        val uploadId: String,
        val sent: Long,
        val total: Long,
        val done: Boolean,
    ) : ServerEvent
    /** A poll was created, voted on or closed: reload it if it is on screen. */
    data class PollChanged(val pollId: Long) : ServerEvent
}

/** The privacy switches the core applies itself (`/api/prefs`); all start as below, as before they existed. */
@Serializable
data class CorePrefs(
    val keepRecalled: Boolean = false,
    val readReceipts: Boolean = true,
    val sendTyping: Boolean = true,
)
