import Foundation

// The core's JSON (rust/zalo-server/src/types.rs). A field the core leaves out falls back to a default. Times are
// milliseconds since 1970.

enum ThreadKind: String, Codable, Sendable {
    case user, group
}

/// Which chat: a person or a group.
struct ThreadRef: Hashable, Codable, Sendable {
    var kind: ThreadKind
    var id: String
}

struct SessionStatus: Codable, Equatable, Sendable {
    enum State: String, Codable, Sendable {
        case loggedOut = "logged_out"
        case awaitingScan = "awaiting_qr_scan"
        case loggingIn = "logging_in"
        case ready, disconnected, paused
    }

    var state: State
    /// The login QR code, as a PNG data URL.
    var qrImage: String?
    /// Who scanned the code; they still have to confirm the login on their phone.
    var scannedBy: String?
    var ownId: String?
    var ownName: String?
    var ownAvatar: String?
    var error: String?
    /// The saved session can't reach Zalo and keeps trying.
    var retrying = false
    /// `loggingIn` is the saved session coming back, not a QR login.
    var resuming = false
    /// Why Zalo ended the session: "elsewhere" (from another device) or "expired".
    var loggedOutReason: String?

    /// Logged in, whether or not messages are arriving right now.
    var isLoggedIn: Bool { state == .ready || state == .disconnected || state == .paused }

    /// The saved session is coming back by itself, so the saved chats can be shown meanwhile.
    var isResumingSavedSession: Bool { state == .loggingIn && resuming && qrImage == nil }
}

struct ThreadSummary: Codable, Equatable, Identifiable, Sendable {
    /// The person's or group's id. People and groups are numbered separately, so use `ref` to tell chats apart.
    var threadId: String
    var kind: ThreadKind
    var name: String
    var avatar = ""
    var lastMessage: ChatMessage?
    var unread = 0
    var pinned = false
    /// When the mute ends, -1 for "until turned off", nil when not muted.
    var mutedUntil: Int?
    var isOfficialAccount = false

    var ref: ThreadRef { ThreadRef(kind: kind, id: threadId) }
    var id: ThreadRef { ref }
    var isMuted: Bool { mutedUntil != nil }

    enum CodingKeys: String, CodingKey {
        case threadId = "id"
        case kind, name, avatar, lastMessage, unread, pinned, mutedUntil, isOfficialAccount
    }
}

struct ChatMessage: Codable, Equatable, Identifiable, Sendable {
    var id: String
    var threadId: String
    var threadKind: ThreadKind
    var fromId = ""
    var fromName = ""
    var isSelf = false
    var ts: Int
    var msgType = ""
    var text: String
    var attachment: Attachment?
    var quote: Quote?
    var mentions: [Mention] = []
    var recalled = false
    /// What a recalled message said, kept when "Keep recalled messages" was on.
    var recalledText: String?
    var recalledAttachment: Attachment?
    var reactions: [Reaction] = []
    var mentionsMe = false
    /// "sent", "delivered" or "seen"; only on my own messages.
    var status: String?
    /// Groups: how many members have seen it.
    var seenCount: Int?

    var ref: ThreadRef { ThreadRef(kind: threadKind, id: threadId) }
    var sender: ThreadRef { ThreadRef(kind: .user, id: fromId) }
}

struct Quote: Codable, Equatable, Sendable {
    var msgId: String
    var fromId = ""
    var fromName = ""
    var text = ""
}

/// An @mention: `len` UTF-16 units at `pos` in the text.
struct Mention: Codable, Equatable, Sendable {
    var uid: String
    var pos: Int
    var len: Int
}

struct Reaction: Codable, Equatable, Sendable {
    var key: String
    var emoji: String
    var count: Int
    var mine = false
}

struct Attachment: Codable, Equatable, Sendable {
    struct Call: Codable, Equatable, Sendable {
        var video = false
        var missed = false
        var outgoing = false
    }

    struct Poll: Codable, Equatable, Sendable {
        var pollId: Int
        var question = ""
        /// Set when the message reports a vote or the end of a poll, not a new poll.
        var event: String?
    }

    /// "photo", "sticker", "gif", "video", "voice", "file", "link", "embed", "contact", "location", "call", "poll" or
    /// "other".
    var kind: String?
    var title: String?
    var description: String?
    var href: String?
    var thumb: String?
    var width: Int?
    var height: Int?
    /// Video and voice length in milliseconds.
    var duration: Int?
    /// File size in bytes.
    var size: Int?
    var fileExt: String?
    var userId: String?
    var call: Call?
    var poll: Poll?
    var actionLabel: String?
    var domain: String?
    var phone: String?
}

/// `GET /api/threads/{kind}/{id}/info`: last online for people, the other members for groups.
struct ThreadDetails: Codable, Equatable, Sendable {
    struct Member: Codable, Equatable, Identifiable, Sendable {
        var id: String
        var name: String
    }

    var lastOnline: Int?
    var members: [Member]?
}

struct SearchHit: Codable, Equatable, Identifiable, Sendable {
    var threadId: String
    var threadKind: ThreadKind
    var threadName = ""
    var threadAvatar = ""
    var message: ChatMessage

    var id: String { "\(threadKind.rawValue):\(threadId):\(message.id)" }
    var ref: ThreadRef { ThreadRef(kind: threadKind, id: threadId) }
}

/// Settings that live in the core (`/api/prefs`).
struct Prefs: Codable, Equatable, Sendable {
    var keepRecalled = false
    var readReceipts = true
    var sendTyping = true
}

/// Zalo's six quick reactions, in the order the official app shows them.
enum QuickReaction: String, CaseIterable, Identifiable, Sendable {
    case heart, like, haha, wow, cry, angry

    var id: String { rawValue }

    var emoji: String {
        switch self {
        case .heart: "❤️"
        case .like: "👍"
        case .haha: "😆"
        case .wow: "😮"
        case .cry: "😭"
        case .angry: "😡"
        }
    }
}

/// How long to mute a chat; the raw value is what the core takes.
enum MuteOption: String, CaseIterable, Identifiable, Sendable {
    case oneHour = "1h"
    case fourHours = "4h"
    case until8AM = "8am"
    case forever

    var id: String { rawValue }

    var label: String {
        switch self {
        case .oneHour: "For 1 hour"
        case .fourHours: "For 4 hours"
        case .until8AM: "Until 8 AM"
        case .forever: "Until I turn it back on"
        }
    }
}

// MARK: - Decoding with defaults

private extension KeyedDecodingContainer {
    /// The value at `key`, or `fallback` when it is missing or null.
    func value<T: Decodable>(_ key: Key, or fallback: T) throws -> T {
        try decodeIfPresent(T.self, forKey: key) ?? fallback
    }
}

extension SessionStatus {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        state = try c.decode(State.self, forKey: .state)
        qrImage = try c.decodeIfPresent(String.self, forKey: .qrImage)
        scannedBy = try c.decodeIfPresent(String.self, forKey: .scannedBy)
        ownId = try c.decodeIfPresent(String.self, forKey: .ownId)
        ownName = try c.decodeIfPresent(String.self, forKey: .ownName)
        ownAvatar = try c.decodeIfPresent(String.self, forKey: .ownAvatar)
        error = try c.decodeIfPresent(String.self, forKey: .error)
        retrying = try c.value(.retrying, or: false)
        resuming = try c.value(.resuming, or: false)
        loggedOutReason = try c.decodeIfPresent(String.self, forKey: .loggedOutReason)
    }
}

extension ThreadSummary {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        threadId = try c.decode(String.self, forKey: .threadId)
        kind = try c.decode(ThreadKind.self, forKey: .kind)
        name = try c.value(.name, or: "")
        avatar = try c.value(.avatar, or: "")
        lastMessage = try c.decodeIfPresent(ChatMessage.self, forKey: .lastMessage)
        unread = try c.value(.unread, or: 0)
        pinned = try c.value(.pinned, or: false)
        mutedUntil = try c.decodeIfPresent(Int.self, forKey: .mutedUntil)
        isOfficialAccount = try c.value(.isOfficialAccount, or: false)
    }
}

extension ChatMessage {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        threadId = try c.decode(String.self, forKey: .threadId)
        threadKind = try c.decode(ThreadKind.self, forKey: .threadKind)
        fromId = try c.value(.fromId, or: "")
        fromName = try c.value(.fromName, or: "")
        isSelf = try c.value(.isSelf, or: false)
        ts = try c.decode(Int.self, forKey: .ts)
        msgType = try c.value(.msgType, or: "")
        text = try c.value(.text, or: "")
        // An odd attachment costs only itself, not the whole chat.
        attachment = try? c.decodeIfPresent(Attachment.self, forKey: .attachment)
        quote = try c.decodeIfPresent(Quote.self, forKey: .quote)
        mentions = try c.value(.mentions, or: [])
        recalled = try c.value(.recalled, or: false)
        recalledText = try c.decodeIfPresent(String.self, forKey: .recalledText)
        recalledAttachment = try? c.decodeIfPresent(Attachment.self, forKey: .recalledAttachment)
        reactions = try c.value(.reactions, or: [])
        mentionsMe = try c.value(.mentionsMe, or: false)
        status = try c.decodeIfPresent(String.self, forKey: .status)
        seenCount = try c.decodeIfPresent(Int.self, forKey: .seenCount)
    }
}

extension Quote {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        msgId = try c.value(.msgId, or: "")
        fromId = try c.value(.fromId, or: "")
        fromName = try c.value(.fromName, or: "")
        text = try c.value(.text, or: "")
    }
}

extension Reaction {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        key = try c.decode(String.self, forKey: .key)
        emoji = try c.decode(String.self, forKey: .emoji)
        count = try c.value(.count, or: 1)
        mine = try c.value(.mine, or: false)
    }
}

extension Attachment.Call {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        video = try c.value(.video, or: false)
        missed = try c.value(.missed, or: false)
        outgoing = try c.value(.outgoing, or: false)
    }
}

extension Attachment.Poll {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        pollId = try c.decode(Int.self, forKey: .pollId)
        question = try c.value(.question, or: "")
        event = try c.decodeIfPresent(String.self, forKey: .event)
    }
}

extension SearchHit {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        threadId = try c.decode(String.self, forKey: .threadId)
        threadKind = try c.decode(ThreadKind.self, forKey: .threadKind)
        threadName = try c.value(.threadName, or: "")
        threadAvatar = try c.value(.threadAvatar, or: "")
        message = try c.decode(ChatMessage.self, forKey: .message)
    }
}

extension Prefs {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        keepRecalled = try c.value(.keepRecalled, or: false)
        readReceipts = try c.value(.readReceipts, or: true)
        sendTyping = try c.value(.sendTyping, or: true)
    }
}
