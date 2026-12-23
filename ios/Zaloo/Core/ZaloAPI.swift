import Foundation

/// A request the core refused (409 while not logged in), or could not run at all (`status` 0).
struct ZaloError: LocalizedError, Equatable {
    var status: Int
    var message: String

    var errorDescription: String? { message }
}

/// Typed calls to the core's REST API (rust/zalo-server/src/dispatch.rs).
struct ZaloAPI: Sendable {
    let core: any CoreTransport

    // MARK: Session

    func status() async throws -> SessionStatus { try await fetch("GET", "/api/status") }
    /// Starts a QR login; the code arrives with the status events.
    func login() async throws { try await run("POST", "/api/login") }
    func logout() async throws { try await run("POST", "/api/logout") }
    /// Tries again right away instead of waiting for the next automatic try.
    func retry() async throws { try await run("POST", "/api/retry") }
    /// Takes the connection back after Zalo Web was opened somewhere else.
    func reconnect() async throws { try await run("POST", "/api/reconnect") }
    /// Stops receiving messages without logging out.
    func pause() async throws { try await run("POST", "/api/listener/pause") }
    func resume() async throws { try await run("POST", "/api/listener/resume") }

    func prefs() async throws -> Prefs { try await fetch("GET", "/api/prefs") }
    func update(_ prefs: Prefs) async throws -> Prefs { try await fetch("PUT", "/api/prefs", prefs) }

    // MARK: Chats

    func threads() async throws -> [ThreadSummary] { try await fetch("GET", "/api/threads") }
    func details(_ ref: ThreadRef) async throws -> ThreadDetails { try await fetch("GET", path(ref, "info")) }
    func markRead(_ ref: ThreadRef) async throws { try await run("POST", path(ref, "read")) }
    func markUnread(_ ref: ThreadRef) async throws { try await run("POST", path(ref, "unread")) }
    func sendTyping(_ ref: ThreadRef) async throws { try await run("POST", path(ref, "typing")) }
    func setPinned(_ ref: ThreadRef, _ pinned: Bool) async throws { try await run("PUT", path(ref, "pin"), ["pinned": pinned]) }

    /// Mutes a chat, or unmutes it with nil.
    func mute(_ ref: ThreadRef, _ option: MuteOption?) async throws {
        try await run("PUT", path(ref, "mute"), ["duration": option?.rawValue])
    }

    // MARK: Messages

    /// The newest messages, or the ones before `before`, oldest first.
    func messages(_ ref: ThreadRef, limit: Int, before: Int? = nil) async throws -> [ChatMessage] {
        struct Page: Decodable { var messages: [ChatMessage] }
        let query = "?limit=\(limit)" + (before.map { "&before=\($0)" } ?? "")
        let page: Page = try await fetch("GET", path(ref, "messages") + query)
        return page.messages
    }

    /// Sends a text message and returns its id, when Zalo says one.
    func send(_ text: String, to ref: ThreadRef, quoting quoteID: String? = nil) async throws -> String? {
        struct Body: Encodable { var text: String; var quoteId: String? }
        struct Sent: Decodable { var msgId: String? }
        let sent: Sent = try await fetch("POST", path(ref, "messages"), Body(text: text, quoteId: quoteID))
        return sent.msgId
    }

    /// Sets my reaction, or takes it back with nil.
    func react(_ ref: ThreadRef, _ messageID: String, _ reaction: QuickReaction?) async throws {
        try await run("PUT", path(ref, "messages", messageID, "reaction"), ["reaction": reaction?.rawValue])
    }

    /// Takes a message back for everyone.
    func recall(_ ref: ThreadRef, _ messageID: String) async throws {
        try await run("POST", path(ref, "messages", messageID, "recall"))
    }

    /// Deletes a message for me only.
    func delete(_ ref: ThreadRef, _ messageID: String) async throws {
        try await run("DELETE", path(ref, "messages", messageID))
    }

    func search(_ query: String, limit: Int = 30) async throws -> [SearchHit] {
        struct Results: Decodable { var results: [SearchHit] }
        let results: Results = try await fetch("GET", "/api/search?q=\(Self.escape(query))&limit=\(limit)")
        return results.results
    }

    // MARK: Plumbing

    private func path(_ ref: ThreadRef, _ parts: String...) -> String {
        (["/api/threads", ref.kind.rawValue] + ([ref.id] + parts).map(Self.escape)).joined(separator: "/")
    }

    private static func escape(_ text: String) -> String {
        text.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? text
    }

    private func fetch<Answer: Decodable>(_ method: String, _ path: String, _ body: (any Encodable)? = nil) async throws -> Answer {
        try JSONDecoder().decode(Answer.self, from: await answer(method, path, body))
    }

    private func run(_ method: String, _ path: String, _ body: (any Encodable)? = nil) async throws {
        _ = try await answer(method, path, body)
    }

    private func answer(_ method: String, _ path: String, _ body: (any Encodable)?) async throws -> Data {
        let response = await core.request(method, path, body: try body.map { try JSONEncoder().encode($0) })
        guard (200..<300).contains(response.status) else {
            throw ZaloError(status: response.status, message: Self.message(in: response.body))
        }
        return response.body
    }

    /// Errors are `{"error": "..."}`, or plain text.
    private static func message(in body: Data) -> String {
        struct Problem: Decodable { var error: String }
        if let problem = try? JSONDecoder().decode(Problem.self, from: body) { return problem.error }
        let text = String(decoding: body, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
        return text.isEmpty ? "Something went wrong" : text
    }
}
