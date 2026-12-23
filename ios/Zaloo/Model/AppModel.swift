import Foundation
import Observation

/// A chat to open, at one of its messages when it comes from a search.
struct ChatRoute: Hashable, Sendable {
    struct Place: Hashable, Sendable {
        var id: String
        var ts: Int
    }

    var ref: ThreadRef
    var place: Place?
}

/// Everything the screens show, kept up to date by the core's events. One for the real account and, while they are
/// being looked at, one for the sample chats.
@MainActor
@Observable
final class AppModel {
    enum Screen: Equatable {
        case starting, startFailed, login, chats
    }

    private(set) var status: SessionStatus?
    /// Pinned chats first, then by last message.
    private(set) var threads: [ThreadSummary] = []
    /// Who is typing where.
    private(set) var typing: [ThreadRef: String] = [:]
    private(set) var prefs = Prefs()
    /// The chats opened on top of the chat list.
    var path: [ChatRoute] = []
    /// A problem to tell about, once.
    var notice: String?
    let outbox: Outbox
    let isSample: Bool

    @ObservationIgnored let api: ZaloAPI
    /// The conversation on screen, which gets its messages from here.
    @ObservationIgnored weak var openChat: ChatModel?
    /// Whether the app is on screen.
    @ObservationIgnored private(set) var isActive = true
    private var failedToStart = false
    @ObservationIgnored private var typingTimers: [ThreadRef: Task<Void, Never>] = [:]
    @ObservationIgnored private var isRefreshing = false
    @ObservationIgnored private var needsRefresh = false
    @ObservationIgnored private var isSending = false

    init(core: any CoreTransport, outboxFile: URL? = nil, isSample: Bool = false) {
        api = ZaloAPI(core: core)
        outbox = Outbox(file: outboxFile)
        self.isSample = isSample
    }

    /// The saved chats are on the phone, so a saved session that is still coming back opens straight into them. A
    /// session that has to be signed in again always gets the login screen.
    var screen: Screen {
        if failedToStart { return .startFailed }
        guard let status else { return .starting }
        if status.loggedOutReason != nil { return .login }
        if status.isLoggedIn { return .chats }
        return status.isResumingSavedSession && !threads.isEmpty ? .chats : .login
    }

    func thread(_ ref: ThreadRef) -> ThreadSummary? {
        threads.first { $0.ref == ref }
    }

    // MARK: Running

    /// Starts the core and follows its events until the calling task is cancelled.
    func start() async {
        guard await api.core.start() else {
            failedToStart = true
            return
        }
        failedToStart = false
        // The saved chats before the status, which decides between them and the login screen.
        await loadThreads()
        for await data in api.core.events() {
            if let event = await Self.decode(data) { handle(event) }
        }
    }

    /// Off the main thread: after a long time away, hundreds of messages arrive as one event.
    private nonisolated static func decode(_ data: Data) async -> CoreEvent? {
        try? JSONDecoder().decode(CoreEvent.self, from: data)
    }

    private func handle(_ event: CoreEvent) {
        switch event {
        case .status(let new):
            statusChanged(to: new)
        case .messages(let new):
            outbox.confirm(new)
            openChat?.receive(new)
            for message in new where !message.isSelf { stopTyping(message.ref) }
            refreshThreads()
        case .updated(let changed):
            openChat?.update(changed)
            refreshThreads()
        case .deleted(let ref, let messageID):
            if openChat?.ref == ref { openChat?.remove(messageID) }
            refreshThreads()
        case .typing(let ref, let name):
            showTyping(ref, name)
        case .threadsChanged:
            refreshThreads()
        case .other:
            break
        }
    }

    private func statusChanged(to new: SessionStatus) {
        let old = status
        status = new
        if new.isLoggedIn, old?.isLoggedIn != true {
            refreshThreads()
            Task { if let prefs = try? await api.prefs() { self.prefs = prefs } }
            openChat?.markRead()
        }
        if new.state == .loggedOut {
            // The next login can be another account.
            threads = []
            if old != nil, old?.state != .loggedOut { outbox.stopWaiting() }
        }
        if screen == .login { path = [] }
        // Whoever comes back at the moment the app pauses can be faster than the pause.
        if new.state == .paused, isActive { Task { try? await api.resume() } }
        sendWaiting()
    }

    /// The app is on screen again: messages arrive again.
    func becameActive() {
        isActive = true
        openChat?.markRead()
        Task {
            try? await api.resume()
            try? await api.retry()
        }
    }

    func leftScreen() {
        isActive = false
    }

    /// iOS is about to suspend the app: closes the connection properly instead of letting it time out.
    func pause() async {
        guard !isActive else { return }
        try? await api.pause()
    }

    /// Whether someone may be confirming the QR login in the Zalo app right now, on this very phone.
    var isWaitingForLogin: Bool {
        status?.state == .awaitingScan || (status?.state == .loggingIn && status?.resuming == false)
    }

    // MARK: Session

    func login() { perform { try await $0.login() } }
    func retry() { perform { try await $0.retry() } }
    func reconnect() { perform { try await $0.reconnect() } }

    func logout() {
        outbox.removeAll()
        perform { try await $0.logout() }
    }

    func update(_ new: Prefs) {
        let old = prefs
        prefs = new
        Task {
            do {
                prefs = try await api.update(new)
            } catch {
                prefs = old
                report(error)
            }
        }
    }

    // MARK: Chat list

    /// Loads the chat list again. Many calls in a row (a burst of events) become one or two loads.
    func refreshThreads() {
        needsRefresh = true
        guard !isRefreshing else { return }
        isRefreshing = true
        Task {
            while needsRefresh {
                needsRefresh = false
                await loadThreads()
                try? await Task.sleep(for: .milliseconds(100))
            }
            isRefreshing = false
        }
    }

    private func loadThreads() async {
        guard let loaded = try? await api.threads() else { return }
        let sorted = loaded.sorted { a, b in
            if a.pinned != b.pinned { return a.pinned }
            return (a.lastMessage?.ts ?? 0) > (b.lastMessage?.ts ?? 0)
        }
        if sorted != threads { threads = sorted }
    }

    func setPinned(_ thread: ThreadSummary, _ pinned: Bool) {
        change(thread, { $0.pinned = pinned }, { try await $0.setPinned(thread.ref, pinned) })
    }

    func setUnread(_ thread: ThreadSummary, _ unread: Bool) {
        change(thread, { $0.unread = unread ? max(1, $0.unread) : 0 }) { api in
            if unread { try await api.markUnread(thread.ref) } else { try await api.markRead(thread.ref) }
        }
    }

    func mute(_ thread: ThreadSummary, _ option: MuteOption?) {
        // The core knows when the mute ends; until it says so, any value shows the chat as muted.
        change(thread, { $0.mutedUntil = option == nil ? nil : -1 }, { try await $0.mute(thread.ref, option) })
    }

    /// Shows a change right away and asks the core for it. The list is loaded again after, whether or not it worked.
    private func change(
        _ thread: ThreadSummary, _ change: (inout ThreadSummary) -> Void, _ request: @escaping (ZaloAPI) async throws -> Void
    ) {
        if let index = threads.firstIndex(where: { $0.ref == thread.ref }) { change(&threads[index]) }
        perform { [self] api in
            defer { refreshThreads() }
            try await request(api)
        }
    }

    // MARK: Sending

    func send(_ text: String, to ref: ThreadRef, quote: Quote? = nil) {
        outbox.add(text, to: ref, quote: quote)
        sendWaiting()
    }

    func sendAgain(_ message: QueuedMessage) {
        outbox.set(.waiting, for: message.id)
        sendWaiting()
    }

    /// Sends what is waiting, one after the other, so that messages arrive in the order they were written.
    private func sendWaiting() {
        guard !isSending else { return }
        isSending = true
        Task {
            while status?.state == .ready, let next = outbox.nextWaiting {
                outbox.set(.sending, for: next.id)
                do {
                    let id = try await api.send(next.text, to: next.ref, quoting: next.quote?.msgId)
                    outbox.set(.sent(messageID: id), for: next.id)
                    // The message itself can arrive before the answer.
                    if let openChat, openChat.ref == next.ref { outbox.confirm(openChat.messages) }
                } catch {
                    outbox.set(.failed(Self.describe(error)), for: next.id)
                }
            }
            isSending = false
        }
    }

    // MARK: Typing

    private func showTyping(_ ref: ThreadRef, _ name: String) {
        typing[ref] = name
        typingTimers[ref]?.cancel()
        typingTimers[ref] = Task {
            try? await Task.sleep(for: .seconds(6))
            if !Task.isCancelled { typing[ref] = nil }
        }
    }

    private func stopTyping(_ ref: ThreadRef) {
        guard typing[ref] != nil else { return }
        typing[ref] = nil
        typingTimers.removeValue(forKey: ref)?.cancel()
    }

    // MARK: Problems

    /// Runs a request and tells about it when it fails.
    func perform(_ request: @escaping (ZaloAPI) async throws -> Void) {
        Task {
            do { try await request(api) } catch { report(error) }
        }
    }

    func report(_ error: any Error) {
        guard !(error is CancellationError) else { return }
        notice = Self.describe(error)
    }

    /// Never shows transport details such as "HTTP error: error sending request for url (…)".
    private static func describe(_ error: any Error) -> String {
        guard let error = error as? ZaloError else { return "Something went wrong" }
        if error.status == 409 { return "Not connected to Zalo" }
        let isTransport = ["HTTP error", "IO error", "WebSocket error"].contains { error.message.hasPrefix($0) }
        return isTransport ? "Can't reach Zalo" : error.message
    }
}
