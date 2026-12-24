import XCTest
@testable import Zaloo

/// The message list on a real screen: what the user is reading must not move, whatever else happens in the chat.
@MainActor
final class MessageTableTests: XCTestCase {
    private var window: UIWindow!
    private var view: MessageTableView!
    private let scroll = ChatScroll()

    override func setUp() async throws {
        let app = AppModel(core: SampleCore(), isSample: true)
        let chat = ChatModel(ref: ThreadRef(kind: .user, id: "1"), app: app)
        view = MessageTableView(scroll: scroll)
        view.content = { [scroll] in ChatRowView(row: $0, app: app, chat: chat, scroll: scroll) { _ in } }
        view.covered = UIEdgeInsets(top: 100, left: 0, bottom: 80, right: 0)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 800)
        view.frame = window.bounds
        window.addSubview(view)
        window.isHidden = false
    }

    override func tearDown() async throws {
        window.isHidden = true
    }

    func testOpensAtTheNewestMessage() throws {
        show(100...160)
        XCTAssertEqual(try bottom(of: "160"), 712, accuracy: 1, "Right above what the message field covers")
        XCTAssertTrue(scroll.isAtNewest)
    }

    /// Also near the edges of the screen, where iOS likes to leave room for its bars.
    func testEveryRowIsAsHighAsItsBubble() throws {
        show(100...160)
        settle()
        try checkRows()
        _ = try scrollUp()
        try checkRows()
    }

    func testAMessageThatGrowsPushesTheOthersUp() throws {
        show(100...160)
        let height = try frame(of: "160").height, above = try bottom(of: "159")
        view.show(rows(100...159) + [message(160, text: String(repeating: "More than before. ", count: 20))])
        settle()
        let grown = try frame(of: "160")
        XCTAssertGreaterThan(grown.height, height + 60)
        XCTAssertEqual(grown.maxY, 712, accuracy: 1)
        XCTAssertEqual(try bottom(of: "159"), above - (grown.height - height), accuracy: 1)
        try checkRows()

        // Below what the user reads, nobody notices.
        let id = try scrollUp()
        let before = try bottom(of: id)
        show(100...160)
        settle()
        XCTAssertEqual(try bottom(of: id), before, accuracy: 1)
    }

    func testOlderMessagesDontMoveTheOthers() throws {
        show(100...160)
        let id = try scrollUp()
        let before = try bottom(of: id)
        show(40...160)
        XCTAssertEqual(try bottom(of: id), before, accuracy: 1)
        settle()
        XCTAssertEqual(try bottom(of: id), before, accuracy: 1)
        XCTAssertFalse(scroll.isAtNewest)
    }

    func testNewMessagesDontMoveTheOthersWhileReadingFurtherUp() throws {
        show(100...160)
        let id = try scrollUp()
        let before = try bottom(of: id)
        for newest in 161...165 { show(100...newest) }
        XCTAssertEqual(try bottom(of: id), before, accuracy: 1)
        settle()
        XCTAssertEqual(try bottom(of: id), before, accuracy: 1)
    }

    func testNewMessagesPushTheOthersUpAtTheBottom() throws {
        show(100...160)
        show(100...161)
        settle()
        XCTAssertEqual(try bottom(of: "161"), 712, accuracy: 1)
        XCTAssertLessThan(try bottom(of: "160"), 690)
    }

    func testMyOwnMessageScrollsToTheBottom() throws {
        show(100...160)
        _ = try scrollUp()
        let mine = QueuedMessage(id: "mine", ref: ThreadRef(kind: .user, id: "1"), text: "Hi", ts: 1_700_100_000_000)
        view.show(rows(100...160) + [.queued(mine)])
        settle()
        XCTAssertEqual(try bottom(of: "mine"), 712, accuracy: 1)
        XCTAssertTrue(scroll.isAtNewest)
    }

    func testMovesWithTheKeyboard() throws {
        show(100...160)
        view.covered.bottom = 380
        XCTAssertEqual(try bottom(of: "160"), 412, accuracy: 1)
        view.covered.bottom = 80
        XCTAssertEqual(try bottom(of: "160"), 712, accuracy: 1)

        let id = try scrollUp()
        let before = try bottom(of: id)
        view.covered.bottom = 380
        XCTAssertEqual(try bottom(of: id), before - 300, accuracy: 1)
        view.covered.bottom = 80
        XCTAssertEqual(try bottom(of: id), before, accuracy: 1)
    }

    func testScrollsToAMessageAndBack() throws {
        show(1...160)
        XCTAssertTrue(view.scroll(to: .message("20")))
        settle()
        let place = try frame(of: "20")
        XCTAssertEqual(place.midY, (100 + 720) / 2, accuracy: 5, "In the middle between the bars")
        XCTAssertFalse(view.scroll(to: .message("unknown")))

        // The rows below were never on screen: scrolling there must not jump.
        for step in 1...60 {
            let id = try inTheMiddle()
            let before = try bottom(of: id)
            view.table.contentOffset.y -= 40
            view.table.layoutIfNeeded()
            XCTAssertEqual(try bottom(of: id), before - 40, accuracy: 1, "Step \(step)")
        }

        XCTAssertTrue(view.scroll(to: .newest))
        settle()
        XCTAssertEqual(try bottom(of: "160"), 712, accuracy: 1)
    }

    func testTurningThePhoneAndLargerText() throws {
        show(100...160)
        let height = try frame(of: "158").height
        view.frame.size.width = 700
        view.layoutIfNeeded()
        settle()
        XCTAssertLessThan(try frame(of: "158").height, height)
        XCTAssertEqual(try bottom(of: "160"), 712, accuracy: 1)
        try checkRows()

        view.frame.size.width = 390
        view.layoutIfNeeded()
        view.traitOverrides.preferredContentSizeCategory = .accessibilityExtraLarge
        view.updateTraitsIfNeeded()
        settle()
        XCTAssertGreaterThan(try frame(of: "158").height, height)
        XCTAssertEqual(try bottom(of: "160"), 712, accuracy: 1)
        try checkRows()

        // Further up, the lowest message on screen stays where it is.
        _ = try scrollUp()
        let lowest = try XCTUnwrap(view.table.indexPathsForVisibleRows?.min().flatMap { view.source.itemIdentifier(for: $0) })
        let before = try bottom(of: lowest)
        view.traitOverrides.preferredContentSizeCategory = .large
        view.updateTraitsIfNeeded()
        settle()
        XCTAssertEqual(try bottom(of: lowest), before, accuracy: 1)
        try checkRows()
    }

    func testALongPressCountsOnlyOnTheBubble() throws {
        view.menu = { _ in UIMenu() }
        show(100...160)
        settle()
        XCTAssertNotNil(try longPress("160") { $0.midX })
        XCTAssertNil(try longPress("160") { $0.maxX + 10 }, "Beside the bubble")
    }

    func testAMessageIsLiftedFromItsPlaceWithItsReactions() throws {
        view.menu = { _ in UIMenu() }
        for reactions in [[], [heart]] {
            view.show([message(159, text: "Một"), message(160, text: "Hai", reactions: reactions)])
            settle()
            for id in ["159", "160"] {
                let configuration = try XCTUnwrap(longPress(id) { $0.midX }), row = try frame(of: id)
                var part = try XCTUnwrap(scroll.bubbles[id])
                if id == "160", !reactions.isEmpty { part = part.union(try XCTUnwrap(scroll.reactions[id])) }
                part = part.offsetBy(dx: row.minX, dy: row.minY)

                let open = try XCTUnwrap(
                    view.tableView(view.table, previewForHighlightingContextMenuWithConfiguration: configuration)
                )
                XCTAssertTrue(isSame(place(of: open.view), part), "\(place(of: open.view)) for \(part)")
                XCTAssertTrue(isSame(place(of: open.view.subviews[0]), row), "What the row shows hasn't moved")
                XCTAssertEqual(open.target.center.x, part.midX, accuracy: 1)
                XCTAssertEqual(open.target.center.y, part.midY, accuracy: 1)
                let outline = try XCTUnwrap(open.parameters.visiblePath)
                XCTAssertTrue(isSame(outline.bounds, open.view.bounds), "Or iOS 26 puts it in the wrong place")
                XCTAssertTrue(outline.contains(CGPoint(x: outline.bounds.midX, y: outline.bounds.minY + 20)))
                XCTAssertFalse(outline.contains(CGPoint(x: outline.bounds.minX + 2, y: outline.bounds.minY + 2)), "Round corners")

                let closing = try XCTUnwrap(
                    view.tableView(view.table, previewForDismissingContextMenuWithConfiguration: configuration)
                )
                XCTAssertEqual(closing.target.center.y, open.target.center.y, accuracy: 1)
                XCTAssertTrue(isSame(place(of: closing.view.subviews[0]), row))
            }
        }
    }

    func testALiftedMessageChangesOnceItIsBack() throws {
        view.menu = { _ in UIMenu() }
        view.show([message(159, text: "Một"), message(160, text: "Hai")])
        settle()
        let height = try frame(of: "160").height
        let configuration = try XCTUnwrap(longPress("160") { $0.midX }), closing = Animator()
        let lifted = try XCTUnwrap(
            view.tableView(view.table, previewForHighlightingContextMenuWithConfiguration: configuration)
        ).view
        view.tableView(view.table, willDisplayContextMenu: configuration, animator: nil)
        view.tableView(view.table, willEndContextMenuInteraction: configuration, animator: closing)
        view.show([
            message(159, text: "Một", reactions: [heart]), message(160, text: "Hai", reactions: [heart]),
            message(161, text: "Ba"),
        ])
        settle()
        XCTAssertEqual(try frame(of: "160").height, height, "The menu isn't gone yet")
        XCTAssertNotNil(scroll.reactions["159"], "The others don't wait")
        XCTAssertEqual(try bottom(of: "161"), 712, accuracy: 1)

        closing.completions.forEach { $0() }
        settle()
        XCTAssertGreaterThan(try frame(of: "160").height, height)
        XCTAssertTrue(isSame(place(of: lifted), try frame(of: "160")), "The row is whole again")
        XCTAssertEqual(try bottom(of: "161"), 712, accuracy: 1)
    }

    func testTheMessagesStayWhereTheyAreWhileAMenuHidesTheKeyboard() throws {
        view.menu = { _ in UIMenu() }
        show(100...160)
        view.covered.bottom = 380
        settle()
        XCTAssertEqual(try bottom(of: "160"), 412, accuracy: 1)
        let configuration = try XCTUnwrap(longPress("160") { $0.midX }), closing = Animator()
        view.tableView(view.table, willDisplayContextMenu: configuration, animator: nil)
        view.covered.bottom = 80
        XCTAssertEqual(try bottom(of: "160"), 412, accuracy: 1)
        view.tableView(view.table, willEndContextMenuInteraction: configuration, animator: closing)
        view.covered.bottom = 430
        XCTAssertEqual(try bottom(of: "160"), 362, accuracy: 1, "It came back, with a quote above the message field")
        view.covered.bottom = 80
        XCTAssertEqual(try bottom(of: "160"), 362, accuracy: 1)
        closing.completions.forEach { $0() }
        settle()
        XCTAssertEqual(try bottom(of: "160"), 712, accuracy: 1, "It didn't come back")
    }

    func testAMessageThatComesTwiceIsShownOnce() throws {
        view.show(rows(1...5) + rows(3...5))
        XCTAssertEqual(view.source.snapshot().numberOfItems, 5)
    }

    // MARK: Helpers

    private let heart = Reaction(key: "/-heart", emoji: "❤️", count: 1)

    private func place(of view: UIView) -> CGRect { view.convert(view.bounds, to: self.view) }

    private func isSame(_ one: CGRect, _ other: CGRect) -> Bool {
        abs(one.minX - other.minX) < 1 && abs(one.minY - other.minY) < 1
            && abs(one.maxX - other.maxX) < 1 && abs(one.maxY - other.maxY) < 1
    }

    private func rows(_ ids: ClosedRange<Int>) -> [ChatRow] {
        ids.map { message($0, text: String(repeating: "Tin nhắn số \($0). ", count: 1 + $0 * 7 % 11)) }
    }

    private func message(_ id: Int, text: String, reactions: [Reaction] = []) -> ChatRow {
        .message(
            ChatMessage(
                id: String(id), threadId: "1", threadKind: .user, fromId: "1", fromName: "Minh Anh", isSelf: id % 3 == 0,
                ts: 1_700_000_000_000 + id * 60_000, msgType: "webchat", text: text, reactions: reactions
            ), first: true, last: true
        )
    }

    /// What a long press on the message's row brings up.
    private func longPress(_ id: String, x: (_ bubble: CGRect) -> CGFloat) throws -> UIContextMenuConfiguration? {
        let path = try XCTUnwrap(view.source.indexPath(for: id)), bubble = try XCTUnwrap(scroll.bubbles[id])
        let point = CGPoint(x: x(bubble), y: view.table.rectForRow(at: path).midY)
        return view.tableView(view.table, contextMenuConfigurationForRowAt: path, point: point)
    }

    private func show(_ ids: ClosedRange<Int>) {
        view.show(rows(ids))
        view.layoutIfNeeded()
        view.table.layoutIfNeeded()
    }

    /// Scrolls to older messages. Returns the one that is then in the middle of the screen.
    private func scrollUp() throws -> String {
        view.table.contentOffset.y += 700
        settle()
        return try inTheMiddle()
    }

    private func inTheMiddle() throws -> String {
        let middle = view.table.convert(CGPoint(x: view.bounds.midX, y: view.bounds.midY), from: view)
        return try XCTUnwrap(view.table.indexPathForRow(at: middle).flatMap { view.source.itemIdentifier(for: $0) })
    }

    /// Every bubble on screen fills its row, below the 8 points that are above each.
    private func checkRows(line: UInt = #line) throws {
        let paths = try XCTUnwrap(view.table.indexPathsForVisibleRows)
        XCTAssertGreaterThan(paths.count, 1, line: line)
        for path in paths {
            let id = try XCTUnwrap(view.source.itemIdentifier(for: path))
            let row = view.table.rectForRow(at: path), bubble = try XCTUnwrap(scroll.bubbles[id])
            let cell = try XCTUnwrap(view.table.cellForRow(at: path))
            XCTAssertEqual(bubble.minY, 8, accuracy: 1, "Message \(id), safe area \(cell.safeAreaInsets)", line: line)
            XCTAssertEqual(row.height, bubble.maxY, accuracy: 1, "Message \(id), safe area \(cell.safeAreaInsets)", line: line)
        }
    }

    /// Lets animations and layout end: until nothing has moved for half a second.
    private func settle() {
        var last = CGFloat.nan, still = 0
        for _ in 0..<50 where still < 5 {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
            still = view.table.contentOffset.y == last ? still + 1 : 0
            last = view.table.contentOffset.y
        }
        view.table.layoutIfNeeded()
    }

    private func bottom(of id: String) throws -> CGFloat { try frame(of: id).maxY }

    private func frame(of id: String) throws -> CGRect {
        let path = try XCTUnwrap(view.source.indexPath(for: id))
        return view.convert(view.table.rectForRow(at: path), from: view.table)
    }
}

/// The end of a menu.
private final class Animator: NSObject, UIContextMenuInteractionAnimating {
    let previewViewController: UIViewController? = nil
    private(set) var completions: [() -> Void] = []

    func addAnimations(_ animations: @escaping () -> Void) {}
    func addCompletion(_ completion: @escaping () -> Void) { completions.append(completion) }
}
