import Foundation

// How messages read in a bubble, in the chat list and as a service line. Follows the Android app (ui/Format.kt).

extension String {
    /// Every run of spaces and line breaks as one space.
    var collapsedSpaces: String {
        split(whereSeparator: \.isWhitespace).joined(separator: " ")
    }

    /// Lower case without Vietnamese marks, so "duc" finds "Đức".
    var foldedForSearch: String {
        folding(options: [.caseInsensitive, .diacriticInsensitive], locale: nil)
            .replacingOccurrences(of: "đ", with: "d")
            .replacingOccurrences(of: "Đ", with: "d")
    }

    var nonBlank: String? {
        contains { !$0.isWhitespace } ? self : nil
    }
}

extension ThreadRef {
    /// "typing…", with the name in a group.
    func typingText(_ name: String) -> String {
        kind == .group && name.nonBlank != nil ? "\(name) is typing…" : "typing…"
    }
}

extension Mention {
    /// Where it stands in `text`, or nil when it doesn't fit: the sender's app says where, so it can be anything.
    func range(in text: String) -> Range<String.Index>? {
        // A negative number would crash.
        pos >= 0 && len > 0 ? Range(NSRange(location: pos, length: len), in: text) : nil
    }
}

extension ChatMessage {
    /// Zalo's service messages (someone joined, you became friends, ...) as a short line, shown centered instead of in a
    /// bubble. Nil for a normal message.
    var systemLabel: String? {
        if recalled || attachment?.kind == "call" { return nil }
        if msgType == "chat.call.feedback" { return "Call audio issue?" }
        if let poll = attachment?.poll, poll.event != nil { return pollEventLabel(poll.question) }

        let isSystemType = Self.systemTypes.contains(msgType)
        // The known texts are all short: don't fold every long message to compare it.
        guard isSystemType || text.utf16.count < 200, let raw = text.collapsedSpaces.nonBlank else { return nil }
        let folded = raw.foldedForSearch
        if folded.contains("am thanh cuoc goi co van de") { return "Call audio issue?" }
        if let known = Self.knownServiceTexts[folded] { return known }
        if let name = raw.removing(prefix: "bạn vừa kết bạn với ") { return "You are now connected with \(name)" }
        if let name = raw.removing(suffix: " đã tham gia nhóm") { return "\(name) joined the group" }
        if let name = raw.removing(suffix: " đã rời khỏi nhóm") { return "\(name) left the group" }

        let tagged = raw.removing(prefix: "[system]")
        return tagged ?? (isSystemType ? raw : nil)
    }

    /// The bubble's text. An unsupported message names its Zalo type, so that a screenshot says what it was.
    var bubbleText: String {
        guard text == "[Unsupported message]", !msgType.isEmpty else { return text }
        return "[Unsupported message · \(msgType)]"
    }

    /// One line for the chat list; groups say who wrote it.
    var preview: String {
        if recalled { return "Message recalled" }
        if let systemLabel { return systemLabel }
        let line = (text.nonBlank ?? attachment.map { "📎 " + ($0.title?.nonBlank ?? "Attachment") } ?? "").collapsedSpaces
        guard threadKind == .group else { return line }
        if isSelf { return "You: \(line)" }
        return fromName.nonBlank.map { "\($0): \(line)" } ?? line
    }

    /// What "Copy" copies: the text, a picture's caption or a link.
    var copyText: String? {
        guard !recalled else { return nil }
        guard let attachment, attachment.isShown || attachment.kind == "sticker" else { return bubbleText.nonBlank }
        return attachment.caption ?? (["link", "embed"].contains(attachment.kind) ? attachment.href : nil)
    }

    /// What happened to my message: "Sent", "Delivered", "Seen" or "Seen by 3". Nil for other people's.
    var statusLabel: String? {
        guard isSelf, !recalled else { return nil }
        if threadKind == .group, let seenCount, seenCount > 0 { return "Seen by \(seenCount)" }
        switch status {
        case "seen": return "Seen"
        case "delivered": return "Delivered"
        case "sent": return "Sent"
        default: return nil
        }
    }

    private static let systemTypes: Set = [
        "chat.call.feedback", "chat.system", "chat.notice", "group.event", "chat.list.action",
    ]

    /// Zalo's Vietnamese service texts, without marks.
    private static let knownServiceTexts = [
        "dang nhap zalo tren may tinh thanh cong": "Logged in to Zalo on PC",
        "ban tro thanh thanh vien cua cong dong": "You joined the community",
        "cac ban da tro thanh ban be": "You are now connected on Zalo",
        "cac ban da ket ban tren zalo": "You are now connected on Zalo",
        "ban da roi khoi nhom": "You left the group",
    ]

    /// A vote, or the end of a poll.
    private func pollEventLabel(_ question: String) -> String {
        let who = isSelf ? "You" : fromName.collapsedSpaces.nonBlank
        switch (who, question.collapsedSpaces.nonBlank) {
        case let (who?, question?): return "\(who) updated the poll: \(question)"
        case let (who?, nil): return "\(who) updated a poll"
        case let (nil, question?): return "Poll updated: \(question)"
        case (nil, nil): return "Poll updated"
        }
    }
}

private extension String {
    /// The text after `prefix` (upper or lower case), or nil when it doesn't start with it or nothing is left.
    func removing(prefix: String) -> String? {
        guard let range = range(of: prefix, options: [.anchored, .caseInsensitive]) else { return nil }
        return self[range.upperBound...].trimmingCharacters(in: .whitespaces).nonBlank
    }

    /// The text before `suffix` (upper or lower case), or nil when it doesn't end with it or nothing is left.
    func removing(suffix: String) -> String? {
        guard let range = range(of: suffix, options: [.anchored, .backwards, .caseInsensitive]) else { return nil }
        return self[..<range.lowerBound].trimmingCharacters(in: .whitespaces).nonBlank
    }
}
