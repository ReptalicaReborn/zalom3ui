import XCTest
@testable import Zaloo

final class ChatRowTests: XCTestCase {
    private let calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        return calendar
    }()
    private let noon = 1_766_491_200_000 // December 23, 2025, 12:00 UTC

    private func message(_ id: String, _ from: String, minutes: Int, _ text: String = "Hi") -> ChatMessage {
        ChatMessage(id: id, threadId: "g", threadKind: .group, fromId: from, isSelf: from == "me", ts: noon + minutes * 60_000, text: text)
    }

    /// "day", "new", "system", "queued", or the message id with ( and ) around a run.
    private func outline(_ messages: [ChatMessage], queued: [QueuedMessage] = [], unread: String? = nil) -> [String] {
        ChatRow.rows(messages: messages, queued: queued, firstUnreadID: unread, calendar: calendar).map { row in
            switch row {
            case .day: "day"
            case .newMessages: "new"
            case .system: "system"
            case .message(let message, let first, let last): (first ? "(" : "") + message.id + (last ? ")" : "")
            case .queued: "queued"
            case .typing: "typing"
            }
        }
    }

    func testRunsOfOnePerson() {
        let messages = [
            message("1", "a", minutes: 0), message("2", "a", minutes: 1), message("3", "a", minutes: 5),
            message("4", "b", minutes: 6), message("5", "me", minutes: 7), message("6", "me", minutes: 13),
        ]
        XCTAssertEqual(outline(messages), ["day", "(1", "2", "3)", "(4)", "(5)", "(6)"])
    }

    func testDaysServiceLinesAndTheUnreadLineEndARun() {
        let messages = [
            message("1", "a", minutes: -13 * 60), message("2", "a", minutes: 0), message("3", "a", minutes: 1, "Vy đã tham gia nhóm"),
            message("4", "a", minutes: 2), message("5", "a", minutes: 3), message("6", "a", minutes: 4),
        ]
        XCTAssertEqual(outline(messages, unread: "5"), ["day", "(1)", "day", "(2)", "system", "(4)", "new", "(5", "6)"])
    }

    func testMidnightStartsANewDayInsideARun() {
        let messages = [message("1", "a", minutes: 12 * 60 - 1), message("2", "a", minutes: 12 * 60)]
        XCTAssertEqual(outline(messages), ["day", "(1)", "day", "(2)"])
    }

    func testQueuedMessagesComeLast() {
        let queued = QueuedMessage(id: "q", ref: ThreadRef(kind: .group, id: "g"), text: "Hi", ts: noon)
        XCTAssertEqual(outline([message("1", "me", minutes: 0)], queued: [queued]), ["day", "(1)", "queued"])
        XCTAssertEqual(outline([]), [])
    }

    func testRowIDsAreUnique() {
        let messages = (0..<50).map { message("\($0)", "\($0 % 3)", minutes: $0 * 200) }
        let rows = ChatRow.rows(messages: messages, firstUnreadID: "20", calendar: calendar)
        XCTAssertEqual(Set(rows.map(\.id)).count, rows.count)
    }

    func testMergingKeepsTheNewerCopyInOrder() {
        let old = [message("9", "a", minutes: 0, "old"), message("11", "a", minutes: 2)]
        let new = [message("10", "a", minutes: 0), message("9", "a", minutes: 0, "new"), message("8", "b", minutes: 1)]
        let merged = old.merging(new)
        XCTAssertEqual(merged.map(\.id), ["9", "10", "8", "11"])
        XCTAssertEqual(merged[0].text, "new")
    }
}
