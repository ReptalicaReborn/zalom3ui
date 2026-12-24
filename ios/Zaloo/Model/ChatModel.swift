import Foundation
import Observation

/// One open conversation.
@MainActor
@Observable
final class ChatModel {
    let ref: ThreadRef
    private(set) var messages: [ChatMessage] = []
    private(set) var isLoading = true
    private(set) var isLoadingOlder = false
    private(set) var hasOlder = false
    /// The first message that was unread when the chat opened.
    private(set) var firstUnreadID: String?
    private(set) var details: ThreadDetails?
    var draft = ""
    /// The message being replied to.
    var quoting: ChatMessage?

    @ObservationIgnored private let app: AppModel
    @ObservationIgnored private var hasUnread = false
    @ObservationIgnored private var lastTyping = Date.distantPast
    private static let pageSize = 30

    /// Doesn't load anything yet: the screen calls `open` when it appears.
    init(ref: ThreadRef, app: AppModel) {
        self.ref = ref
        self.app = app
    }

    var rows: [ChatRow] {
        ChatRow.rows(
            messages: messages, queued: app.outbox.messages(in: ref), firstUnreadID: firstUnreadID, typing: app.typing[ref]
        )
    }

    /// "Active 5m ago" for a person, "12 members" for a group.
    var subtitle: String? {
        if ref.kind == .group {
            // The core lists the others; I am a member too.
            return details?.members.map { $0.isEmpty ? "1 member" : "\($0.count + 1) members" }
        }
        return details?.lastOnline.map { TimeText().presence($0) }
    }

    // MARK: Loading

    /// Loads the newest messages and the details; again whenever the chat comes back on screen.
    func open() async {
        async let details = try? app.api.details(ref)
        await loadNewest()
        if let details = await details { self.details = details }
    }

    private func loadNewest() async {
        let unread = app.thread(ref)?.unread ?? 0
        do {
            let page = try await app.api.messages(ref, limit: Self.pageSize)
            if messages.isEmpty {
                hasOlder = page.count >= Self.pageSize
                if unread > 0 { firstUnreadID = page.filter { !$0.isSelf }.suffix(unread).first?.id }
            }
            messages = messages.merging(page)
            app.outbox.confirm(page)
            hasUnread = hasUnread || unread > 0
            markRead()
        } catch {
            app.report(error)
        }
        isLoading = false
    }

    func loadOlder() async {
        guard hasOlder, !isLoadingOlder, let oldest = messages.first else { return }
        isLoadingOlder = true
        defer { isLoadingOlder = false }
        do {
            let page = try await app.api.messages(ref, limit: Self.pageSize, before: oldest.ts)
            hasOlder = page.count >= Self.pageSize
            messages = messages.merging(page)
        } catch {
            app.report(error)
        }
    }

    /// Loads back to a message, so that a search result or a quoted message can be shown in its place. False when it isn't
    /// there. `ts` is when it was sent, if known.
    func load(backTo id: String, ts: Int = 0) async -> Bool {
        while !contains(id), hasOlder, let oldest = messages.first, oldest.ts >= ts {
            let count = messages.count
            await loadOlder()
            // Nothing new: another load is running, or it failed.
            if messages.count == count { break }
        }
        return contains(id)
    }

    private func contains(_ id: String) -> Bool {
        messages.contains { $0.id == id }
    }

    // MARK: Events

    func receive(_ new: [ChatMessage]) {
        let mine = new.filter { $0.ref == ref }
        guard !mine.isEmpty else { return }
        messages = messages.merging(mine)
        if mine.contains(where: { !$0.isSelf }) {
            hasUnread = true
            markRead()
        }
    }

    func update(_ changed: [ChatMessage]) {
        let byID = Dictionary(changed.filter { $0.ref == ref }.map { ($0.id, $0) }, uniquingKeysWith: { $1 })
        guard !byID.isEmpty else { return }
        messages = messages.map { byID[$0.id] ?? $0 }
    }

    func remove(_ messageID: String) {
        messages.removeAll { $0.id == messageID }
    }

    /// Tells Zalo that the chat was read: only while it is on screen, and not before the saved session is back (the
    /// receipt would be lost).
    func markRead() {
        guard hasUnread, app.isActive, app.status?.isLoggedIn == true else { return }
        hasUnread = false
        Task { [app, ref] in try? await app.api.markRead(ref) }
    }

    // MARK: Actions

    func send() {
        guard let text = draft.trimmingCharacters(in: .whitespacesAndNewlines).nonBlank else { return }
        let quote = quoting.map { Quote(msgId: $0.id, fromId: $0.fromId, fromName: $0.fromName, text: $0.preview) }
        draft = ""
        quoting = nil
        firstUnreadID = nil
        app.send(text, to: ref, quote: quote)
    }

    /// Shows "typing…" on the other side, at most every 3 seconds.
    func userIsTyping() {
        guard app.status?.state == .ready, Date().timeIntervalSince(lastTyping) > 3 else { return }
        lastTyping = Date()
        Task { [app, ref] in try? await app.api.sendTyping(ref) }
    }

    /// Adds my reaction, or takes it back when I already gave this one.
    func react(_ reaction: QuickReaction, to message: ChatMessage) {
        let isMine = message.reactions.contains { $0.mine && $0.key == reaction.rawValue }
        app.perform { [ref] in try await $0.react(ref, message.id, isMine ? nil : reaction) }
    }

    func recall(_ message: ChatMessage) {
        app.perform { [ref] in try await $0.recall(ref, message.id) }
    }

    func delete(_ message: ChatMessage) {
        app.perform { [ref] in try await $0.delete(ref, message.id) }
    }
}
