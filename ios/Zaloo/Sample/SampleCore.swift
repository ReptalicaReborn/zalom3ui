import Foundation

/// Made-up chats behind the same requests and events as the real core, to look around without an account. Nothing is
/// sent anywhere and nothing is saved.
actor SampleCore: CoreTransport {
    private var chats = SampleChats.all(now: Date().ms)
    private var prefs = Prefs()
    private var listeners: [UUID: AsyncStream<Data>.Continuation] = [:]
    private var nextID = 9_000
    private var replies = SampleChats.replies[...]

    func start() async -> Bool { true }

    nonisolated func events() -> AsyncStream<Data> {
        AsyncStream { continuation in
            let id = UUID()
            continuation.onTermination = { _ in Task { await self.removeListener(id) } }
            Task { await self.addListener(id, continuation) }
        }
    }

    func request(_ method: String, _ path: String, body: Data?) async -> CoreResponse {
        let parts = URLComponents(string: path)
        let query = Dictionary((parts?.queryItems ?? []).map { ($0.name, $0.value ?? "") }, uniquingKeysWith: { $1 })
        let segments = (parts?.path ?? "").split(separator: "/").map(String.init)
        guard segments.first == "api" else { return Self.missing }

        switch (method, segments.dropFirst().first ?? "", segments.count) {
        case ("GET", "threads", 2):
            return Self.json(chats.map(\.summary))
        case ("GET", "search", 2):
            return Self.json(["results": search(query["q"] ?? "")])
        case ("GET", "prefs", 2):
            return Self.json(prefs)
        case ("PUT", "prefs", 2):
            if let body, let new = try? JSONDecoder().decode(Prefs.self, from: body) { prefs = new }
            return Self.json(prefs)
        case (_, "threads", 5...):
            guard let index = chats.firstIndex(where: { $0.summary.kind.rawValue == segments[2] && $0.summary.threadId == segments[3] }) else {
                return Self.missing
            }
            return request(method, Array(segments[4...]), query, fields(of: body), chat: index)
        case (_, "status", _), (_, "retry", _), (_, "reconnect", _), (_, "listener", _):
            return Self.json(SampleChats.status)
        default:
            return Self.missing
        }
    }

    private func request(
        _ method: String, _ route: [String], _ query: [String: String], _ body: [String: Any], chat: Int
    ) -> CoreResponse {
        switch (method, route.first, route.count) {
        case ("GET", "info", 1):
            return Self.json(chats[chat].details)
        case ("GET", "messages", 1):
            let before = query["before"].flatMap { Int($0) } ?? .max
            let page = chats[chat].messages.filter { $0.ts < before }.suffix(Int(query["limit"] ?? "") ?? 30)
            return Self.json(["messages": Array(page)])
        case ("POST", "messages", 1):
            let id = send(body["text"] as? String ?? "", quoting: body["quoteId"] as? String, chat: chat)
            return Self.json(["msgId": id], status: 201)
        case ("PUT", "messages", 3):
            changeMessage(route[1], chat: chat) { $0.setMyReaction((body["reaction"] as? String).flatMap(QuickReaction.init)) }
        case ("POST", "messages", 3):
            changeMessage(route[1], chat: chat) { $0.recalled = true }
        case ("DELETE", "messages", 2):
            chats[chat].messages.removeAll { $0.id == route[1] }
            let ref = chats[chat].summary.ref
            emit(["type": "message_deleted", "threadKind": ref.kind.rawValue, "threadId": ref.id, "id": route[1]])
        case ("POST", "read", 1):
            chats[chat].summary.unread = 0
        case ("POST", "unread", 1):
            chats[chat].summary.unread = max(1, chats[chat].summary.unread)
        case ("PUT", "pin", 1):
            chats[chat].summary.pinned = body["pinned"] as? Bool ?? false
        case ("PUT", "mute", 1):
            chats[chat].summary.mutedUntil = body["duration"] is String ? -1 : nil
        case ("POST", "typing", 1):
            return CoreResponse(status: 204, body: Data())
        default:
            return Self.missing
        }
        emit(["type": "threads"])
        return CoreResponse(status: 204, body: Data())
    }

    // MARK: Chatting

    /// Adds my message and plays the other side: delivered, seen and, in a chat with one person, an answer.
    private func send(_ text: String, quoting quoteID: String?, chat index: Int) -> String {
        let chat = chats[index]
        var message = newMessage(text, in: index, from: nil)
        message.quote = chat.messages.first { $0.id == quoteID }.map {
            Quote(msgId: $0.id, fromId: $0.fromId, fromName: $0.fromName, text: $0.preview)
        }
        let sent = message
        Task {
            try? await Task.sleep(for: .milliseconds(150))
            add(sent, to: index)
            for (status, delay) in [("delivered", 500), ("seen", 900)] {
                try? await Task.sleep(for: .milliseconds(delay))
                changeMessage(sent.id, chat: index) { $0.status = status }
            }
            guard chat.summary.kind == .user, !chat.summary.isOfficialAccount, let reply = nextReply() else { return }
            try? await Task.sleep(for: .milliseconds(600))
            emit(["type": "typing", "threadKind": "user", "threadId": chat.summary.threadId, "name": chat.summary.name])
            try? await Task.sleep(for: .milliseconds(2_200))
            add(newMessage(reply, in: index, from: chat.summary), to: index)
        }
        return sent.id
    }

    private func newMessage(_ text: String, in index: Int, from sender: ThreadSummary?) -> ChatMessage {
        nextID += 1
        let summary = chats[index].summary
        return ChatMessage(
            id: String(nextID), threadId: summary.threadId, threadKind: summary.kind,
            fromId: sender?.threadId ?? SampleChats.me.id, fromName: sender?.name ?? SampleChats.me.name, isSelf: sender == nil,
            ts: Date().ms, msgType: "webchat", text: text, status: sender == nil ? "sent" : nil
        )
    }

    private func nextReply() -> String? {
        if replies.isEmpty { replies = SampleChats.replies[...] }
        return replies.popFirst()
    }

    private func add(_ message: ChatMessage, to index: Int) {
        chats[index].messages.append(message)
        if !message.isSelf { chats[index].summary.unread += 1 }
        emit(message, as: "message")
    }

    private func changeMessage(_ id: String, chat: Int, _ change: (inout ChatMessage) -> Void) {
        guard let index = chats[chat].messages.firstIndex(where: { $0.id == id }) else { return }
        change(&chats[chat].messages[index])
        emit(chats[chat].messages[index], as: "message_updated")
    }

    private func search(_ query: String) -> [SearchHit] {
        let query = query.foldedForSearch
        return chats.flatMap { chat in
            chat.messages.filter { !$0.recalled && $0.text.foldedForSearch.contains(query) }.map {
                SearchHit(threadId: chat.summary.threadId, threadKind: chat.summary.kind, threadName: chat.summary.name, message: $0)
            }
        }
        .sorted { $0.message.ts > $1.message.ts }
    }

    // MARK: Events and answers

    private func addListener(_ id: UUID, _ continuation: AsyncStream<Data>.Continuation) {
        listeners[id] = continuation
        struct Event: Encodable { var type = "status"; var status = SampleChats.status }
        if let data = try? JSONEncoder().encode(Event()) { continuation.yield(data) }
    }

    private func removeListener(_ id: UUID) {
        listeners[id] = nil
    }

    private func emit(_ message: ChatMessage, as type: String) {
        struct Event: Encodable { var type: String; var message: ChatMessage }
        emitJSON(Event(type: type, message: message))
    }

    private func emit(_ fields: [String: String]) {
        emitJSON(fields)
    }

    private func emitJSON(_ event: some Encodable) {
        guard let data = try? JSONEncoder().encode(event) else { return }
        for listener in listeners.values { listener.yield(data) }
    }

    private func fields(of body: Data?) -> [String: Any] {
        body.flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] } ?? [:]
    }

    private static func json(_ value: some Encodable, status: Int = 200) -> CoreResponse {
        CoreResponse(status: status, body: (try? JSONEncoder().encode(value)) ?? Data())
    }

    private static let missing = CoreResponse(status: 404, body: Data(#"{"error":"Not part of the sample chats"}"#.utf8))
}

private extension ChatMessage {
    mutating func setMyReaction(_ new: QuickReaction?) {
        reactions = reactions.compactMap { reaction in
            guard reaction.mine else { return reaction }
            return reaction.count > 1 ? Reaction(key: reaction.key, emoji: reaction.emoji, count: reaction.count - 1) : nil
        }
        guard let new else { return }
        if let index = reactions.firstIndex(where: { $0.key == new.rawValue }) {
            reactions[index].count += 1
            reactions[index].mine = true
        } else {
            reactions.append(Reaction(key: new.rawValue, emoji: new.emoji, count: 1, mine: true))
        }
    }
}
