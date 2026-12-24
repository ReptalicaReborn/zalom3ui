import Foundation

/// One line of the conversation screen.
enum ChatRow: Equatable, Identifiable {
    /// The line between two days; `ts` is the first message of the day.
    case day(ts: Int)
    case newMessages
    case system(ChatMessage, label: String)
    /// A bubble. `first` and `last` say where it stands in a run of messages from one person.
    case message(ChatMessage, first: Bool, last: Bool)
    /// A message of mine that hasn't come back from Zalo yet.
    case queued(QueuedMessage)
    case typing(name: String)

    var id: String {
        switch self {
        case .day(let ts): "day-\(ts)"
        case .newMessages: "new-messages"
        case .system(let message, _), .message(let message, _, _): message.id
        case .queued(let message): message.id
        case .typing: "typing"
        }
    }

    /// Messages further apart than this don't share a run.
    private static let runGap = 5 * 60_000

    /// Lays out `messages` (oldest first), with the "new messages" line above `firstUnreadID`, followed by `queued` and
    /// the name of whoever is typing.
    static func rows(
        messages: [ChatMessage], queued: [QueuedMessage] = [], firstUnreadID: String? = nil, typing: String? = nil,
        calendar: Calendar = .current
    ) -> [ChatRow] {
        var rows: [ChatRow] = []
        rows.reserveCapacity(messages.count + queued.count + 8)
        /// The message above, if the next bubble may join its run.
        var previous: ChatMessage?
        var day: DateInterval?

        for message in messages {
            let date = Date(ms: message.ts)
            if day.map({ date < $0.start || date >= $0.end }) ?? true {
                day = calendar.dateInterval(of: .day, for: date)
                rows.append(.day(ts: message.ts))
                previous = nil
            }
            if message.id == firstUnreadID {
                rows.append(.newMessages)
                previous = nil
            }
            if let label = message.systemLabel {
                rows.append(.system(message, label: label))
                previous = nil
                continue
            }
            var first = true
            if let previous, previous.isSelf == message.isSelf, previous.fromId == message.fromId,
               message.ts - previous.ts <= runGap, case .message(let above, let aboveFirst, _)? = rows.last {
                first = false
                rows[rows.count - 1] = .message(above, first: aboveFirst, last: false)
            }
            rows.append(.message(message, first: first, last: true))
            previous = message
        }
        rows += queued.map(ChatRow.queued)
        if let typing { rows.append(.typing(name: typing)) }
        return rows
    }
}

extension [ChatMessage] {
    /// These messages with `newer` added, oldest first. When a message is in both, the copy from `newer` wins.
    func merging(_ newer: [ChatMessage]) -> [ChatMessage] {
        var byID = Dictionary(map { ($0.id, $0) }, uniquingKeysWith: { $1 })
        for message in newer { byID[message.id] = message }
        return byID.values.sorted { ($0.ts, $0.id.count, $0.id) < ($1.ts, $1.id.count, $1.id) }
    }
}
