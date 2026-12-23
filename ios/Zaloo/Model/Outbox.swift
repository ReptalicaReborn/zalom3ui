import Foundation
import Observation

/// A message of mine on its way to Zalo.
struct QueuedMessage: Codable, Equatable, Identifiable, Sendable {
    enum State: Codable, Equatable, Sendable {
        /// Goes out once connected, after the messages before it.
        case waiting
        case sending
        /// Zalo took it. The message itself arrives as an event, usually within a second, and replaces this one.
        case sent(messageID: String?)
        /// Only sent again when asked: after a dropped connection nobody knows whether Zalo got it.
        case failed(String)
    }

    var id: String
    var ref: ThreadRef
    var text: String
    var quote: Quote?
    var ts: Int
    var state = State.waiting
}

/// My messages that Zalo hasn't confirmed yet, oldest first. Saved in a file, so that closing the app loses none.
@MainActor
@Observable
final class Outbox {
    private(set) var messages: [QueuedMessage] = []
    private let file: URL?

    /// `file` is nil when nothing should be saved.
    init(file: URL?) {
        self.file = file
        guard let file, let data = try? Data(contentsOf: file),
              let saved = try? JSONDecoder().decode([QueuedMessage].self, from: data) else { return }
        messages = saved.map { message in
            var message = message
            if message.state == .sending { message.state = .failed("The app was closed while this was being sent.") }
            return message
        }
    }

    func messages(in ref: ThreadRef) -> [QueuedMessage] {
        messages.filter { $0.ref == ref }
    }

    var nextWaiting: QueuedMessage? {
        messages.first { $0.state == .waiting }
    }

    func add(_ text: String, to ref: ThreadRef, quote: Quote?) {
        messages.append(QueuedMessage(id: UUID().uuidString, ref: ref, text: text, quote: quote, ts: Date().ms))
        save()
    }

    func set(_ state: QueuedMessage.State, for id: String) {
        guard let index = messages.firstIndex(where: { $0.id == id }) else { return }
        messages[index].state = state
        save()
    }

    func remove(_ id: String) {
        messages.removeAll { $0.id == id }
        save()
    }

    /// Drops the queued copies of messages that have now arrived from Zalo.
    func confirm(_ arrived: [ChatMessage]) {
        for message in arrived where message.isSelf {
            // The event can overtake the answer to the request, so an unanswered one is recognized by its text.
            let match = messages.firstIndex { $0.ref == message.ref && $0.state == .sent(messageID: message.id) }
                ?? messages.firstIndex {
                    $0.ref == message.ref && ($0.state == .sending || $0.state == .sent(messageID: nil))
                        && $0.text == message.text && message.ts > $0.ts - 120_000
                }
            guard let match else { continue }
            messages.remove(at: match)
            save()
        }
    }

    /// After a logout: nothing left here may go out by itself, the next login could be another account.
    func stopWaiting() {
        for index in messages.indices where messages[index].state == .waiting {
            messages[index].state = .failed("You were logged out before this was sent.")
        }
        save()
    }

    func removeAll() {
        messages = []
        save()
    }

    private func save() {
        guard let file else { return }
        let unsent = messages.filter { if case .sent = $0.state { false } else { true } }
        try? JSONEncoder().encode(unsent).write(to: file, options: .atomic)
    }
}
