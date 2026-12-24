import XCTest
@testable import Zaloo

/// The sample chats, through the same models as the real ones.
@MainActor
final class SampleCoreTests: XCTestCase {
    private func openSample(_ name: String) async -> (AppModel, ChatModel) {
        let app = AppModel(core: SampleCore(), isSample: true)
        start(app)
        await eventually("the sample chats") { app.screen == .chats && !app.threads.isEmpty }
        let chat = ChatModel(ref: app.threads.first { $0.name == name }!.ref, app: app)
        app.openChat = chat
        await chat.open()
        return (app, chat)
    }

    func testTheChatListIsFilled() async {
        let app = AppModel(core: SampleCore(), isSample: true)
        start(app)
        await eventually("the sample chats") { app.screen == .chats && !app.threads.isEmpty }
        XCTAssertEqual(app.threads.first?.pinned, true)
        XCTAssertEqual(app.threads.count, SampleChats.all(now: 0).count)
        XCTAssertTrue(app.threads.allSatisfy { $0.lastMessage != nil })
    }

    func testOlderMessagesLoadPageByPage() async {
        let (_, chat) = await openSample("Minh Anh")
        XCTAssertEqual(chat.messages.count, 30)
        XCTAssertTrue(chat.hasOlder)
        XCTAssertNotNil(chat.firstUnreadID)
        await chat.loadOlder()
        XCTAssertEqual(chat.messages.count, 47)
        XCTAssertFalse(chat.hasOlder)
        XCTAssertEqual(chat.messages.map(\.ts), chat.messages.map(\.ts).sorted())
        XCTAssertEqual(Set(chat.messages.map(\.id)).count, 47)
    }

    func testAMessageIsSentSeenAndAnswered() async {
        let (app, chat) = await openSample("Minh Anh")
        chat.quoting = chat.messages.last
        chat.draft = "  Chào cậu!  "
        chat.send()
        XCTAssertEqual(chat.draft, "")
        XCTAssertNil(chat.quoting)
        guard case .queued(let queued)? = chat.rows.last else { return XCTFail("The message shows right away") }
        XCTAssertEqual(queued.text, "Chào cậu!")
        await eventually("my message") { chat.messages.last?.text == "Chào cậu!" && app.outbox.messages.isEmpty }
        XCTAssertNotNil(chat.messages.last?.quote)
        await eventually("seen") { chat.messages.last?.status == "seen" }
        await eventually("typing") { app.typing[chat.ref] != nil }
        await eventually("an answer") { chat.messages.last?.isSelf == false }
        await eventually("read") { app.thread(chat.ref)?.unread == 0 }
    }

    func testReactingRecallingAndDeleting() async {
        let (_, chat) = await openSample("Minh Anh")
        let message = chat.messages.last { $0.isSelf }!
        func current() -> ChatMessage? { chat.messages.first { $0.id == message.id } }
        chat.react(.haha, to: message)
        await eventually("my reaction") { current()?.reactions == [Reaction(key: "haha", emoji: "😆", count: 1, mine: true)] }
        chat.react(.haha, to: current()!)
        await eventually("no reaction") { current()?.reactions == [] }
        chat.recall(message)
        await eventually("recalled") { current()?.recalled == true }
        chat.delete(message)
        await eventually("deleted") { current() == nil }
    }

    func testASearchResultIsLoadedInItsPlace() async throws {
        let (app, chat) = await openSample("Minh Anh")
        let hits = try await app.api.search("sach")
        let oldest = try XCTUnwrap(hits.last)
        XCTAssertTrue(oldest.message.text.contains("sách"))
        XCTAssertFalse(chat.messages.contains { $0.id == oldest.message.id })
        let found = await chat.load(backTo: oldest.message.id, ts: oldest.message.ts)
        XCTAssertTrue(found)
        XCTAssertTrue(chat.messages.contains { $0.id == oldest.message.id })
        let missing = await chat.load(backTo: "no such message")
        XCTAssertFalse(missing)
    }

    func testPinningMutingAndUnread() async {
        let app = AppModel(core: SampleCore(), isSample: true)
        start(app)
        await eventually("the sample chats") { !app.threads.isEmpty }
        let thread = app.threads.last!
        app.setPinned(thread, true)
        XCTAssertEqual(app.thread(thread.ref)?.pinned, true, "Shown before the core answers")
        app.mute(thread, .oneHour)
        app.setUnread(thread, true)
        await eventually("the pinned chat moves up") {
            app.threads.prefix(2).contains { $0.ref == thread.ref && $0.pinned && $0.isMuted && $0.unread == 1 }
        }
        XCTAssertNil(app.notice)
    }
}
