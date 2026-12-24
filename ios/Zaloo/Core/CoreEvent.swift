import Foundation

/// What the core reports on its event stream (rust/zalo-server/src/types.rs). Kinds this app doesn't use yet (calls,
/// polls, uploads, history sync) are `other`.
enum CoreEvent: Equatable, Sendable {
    case status(SessionStatus)
    /// New messages: one, or many that arrived together after a reconnect.
    case messages([ChatMessage])
    /// Messages that changed: reactions, receipts, recalls.
    case updated([ChatMessage])
    case deleted(ThreadRef, messageID: String)
    case typing(ThreadRef, name: String)
    /// A chat was read, or something else in the chat list changed.
    case threadsChanged
    case other
}

extension CoreEvent: Decodable {
    private enum Key: String, CodingKey {
        case type, status, message, messages, events, threadKind, threadId, id, name
    }

    private struct Batched: Decodable {
        var message: ChatMessage
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Key.self)
        func ref() throws -> ThreadRef {
            ThreadRef(kind: try c.decode(ThreadKind.self, forKey: .threadKind), id: try c.decode(String.self, forKey: .threadId))
        }
        switch try c.decode(String.self, forKey: .type) {
        case "status":
            self = .status(try c.decode(SessionStatus.self, forKey: .status))
        case "message":
            self = .messages([try c.decode(ChatMessage.self, forKey: .message)])
        case "messages":
            self = .messages(try c.decode([Batched].self, forKey: .events).map(\.message))
        case "message_updated":
            self = .updated([try c.decode(ChatMessage.self, forKey: .message)])
        case "messages_updated":
            self = .updated(try c.decode([ChatMessage].self, forKey: .messages))
        case "message_deleted":
            self = .deleted(try ref(), messageID: try c.decode(String.self, forKey: .id))
        case "typing":
            self = .typing(try ref(), name: try c.decodeIfPresent(String.self, forKey: .name) ?? "")
        case "read", "threads", "labels":
            self = .threadsChanged
        default:
            self = .other
        }
    }
}
