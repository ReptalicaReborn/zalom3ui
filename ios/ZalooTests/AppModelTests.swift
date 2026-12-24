import XCTest
@testable import Zaloo

@MainActor
final class AppModelTests: XCTestCase {
    private let chat = ThreadRef(kind: .user, id: "7")
    private nonisolated static let oneThread = #"[{"id":"7","kind":"user","name":"Vy","lastMessage":{"id":"1","threadId":"7","threadKind":"user","ts":1,"text":"Hi"}}]"#

    // MARK: Which screen

    func testASavedSessionOpensStraightIntoTheSavedChats() async {
        let core = FakeCore { $0.path == "/api/threads" ? .json(Self.oneThread) : nil }
        let app = AppModel(core: core)
        XCTAssertEqual(app.screen, .starting)
        start(app)
        core.emit(#"{"type":"status","status":{"state":"logging_in","resuming":true}}"#)
        await eventually("chats") { app.screen == .chats }
        XCTAssertEqual(app.threads.map(\.name), ["Vy"])
    }

    func testWithoutSavedChatsTheLoginScreenWaits() async {
        let core = FakeCore()
        let app = AppModel(core: core)
        start(app)
        core.emit(#"{"type":"status","status":{"state":"logging_in","resuming":true}}"#)
        await eventually("login") { app.screen == .login }
        XCTAssertFalse(app.isWaitingForLogin, "Coming back by itself, nobody has to confirm anything")
        core.emit(#"{"type":"status","status":{"state":"awaiting_qr_scan","qrImage":"data:,"}}"#)
        await eventually("the QR code") { app.isWaitingForLogin }
    }

    func testBeingLoggedOutElsewhereClosesTheChatAndShowsTheLogin() async {
        let core = FakeCore { $0.path == "/api/threads" ? .json(Self.oneThread) : nil }
        let app = AppModel(core: core)
        start(app)
        core.emit(status: "ready")
        await eventually("chats") { app.screen == .chats && !app.threads.isEmpty }
        app.path = [ChatRoute(ref: chat)]
        core.emit(#"{"type":"status","status":{"state":"logged_out","loggedOutReason":"elsewhere"}}"#)
        await eventually("login") { app.screen == .login }
        XCTAssertEqual(app.path, [])
        XCTAssertEqual(app.threads, [], "The next login can be another account")
        XCTAssertEqual(app.status?.loggedOutNote, "You were logged out from another device.")
    }

    // MARK: Chat list

    func testPinnedChatsComeFirstThenTheNewest() async {
        func thread(_ id: String, _ ts: Int, pinned: Bool = false) -> String {
            #"{"id":"\#(id)","kind":"user","name":"\#(id)","pinned":\#(pinned),"lastMessage":{"id":"m","threadId":"\#(id)","threadKind":"user","ts":\#(ts),"text":""}}"#
        }
        let list = "[" + [thread("a", 5), thread("b", 1, pinned: true), thread("c", 9), thread("d", 3, pinned: true)].joined(separator: ",") + "]"
        let app = AppModel(core: FakeCore { $0.path == "/api/threads" ? .json(list) : nil })
        start(app)
        await eventually("four chats") { app.threads.count == 4 }
        XCTAssertEqual(app.threads.map(\.name), ["d", "b", "c", "a"])
    }

    func testABurstOfEventsLoadsTheChatListOnlyAFewTimes() async {
        let core = FakeCore()
        let app = AppModel(core: core)
        start(app)
        for _ in 0..<200 { core.emit(#"{"type":"threads"}"#) }
        core.emit(status: "ready")
        await eventually("ready") { app.status?.state == .ready }
        try? await Task.sleep(for: .milliseconds(400))
        let loads = await core.requests.filter { $0.path == "/api/threads" }.count
        XCTAssertLessThan(loads, 8)
    }

    func testTypingEndsWithTheMessage() async {
        let core = FakeCore()
        let app = AppModel(core: core)
        start(app)
        core.emit(#"{"type":"typing","threadKind":"user","threadId":"7","uid":"7","name":"Vy"}"#)
        await eventually("typing") { app.typing[self.chat] == "Vy" }
        core.emit(#"{"type":"message","message":{"id":"2","threadId":"7","threadKind":"user","ts":5,"text":"Hi"}}"#)
        await eventually("no typing") { app.typing.isEmpty }
    }

    // MARK: Sending

    func testMessagesWaitForTheConnectionAndGoOutInOrder() async {
        let core = FakeCore { request in
            guard request.path.hasSuffix("/messages") else { return nil }
            try? await Task.sleep(for: .milliseconds(request.body.contains("one") ? 80 : 5))
            return .json(#"{"msgId":null}"#, status: 201)
        }
        let app = AppModel(core: core)
        start(app)
        core.emit(status: "disconnected")
        await eventually("offline") { app.status?.state == .disconnected }
        for text in ["one", "two", "three"] { app.send(text, to: chat) }
        XCTAssertEqual(app.outbox.messages.map(\.state), [.waiting, .waiting, .waiting])
        core.emit(status: "ready")
        await eventually("all sent") { app.outbox.messages.allSatisfy { $0.state == .sent(messageID: nil) } }
        let sent = await core.sent
        XCTAssertEqual(sent, [#"{"text":"one"}"#, #"{"text":"two"}"#, #"{"text":"three"}"#])
    }

    func testTheMessageFromZaloReplacesTheQueuedOne() async {
        let core = FakeCore { $0.path.hasSuffix("/messages") ? .json(#"{"msgId":"55"}"#, status: 201) : nil }
        let app = AppModel(core: core)
        start(app)
        core.emit(status: "ready")
        await eventually("ready") { app.status?.state == .ready }
        app.send("Hi", to: chat)
        await eventually("sent") { app.outbox.messages.first?.state == .sent(messageID: "55") }
        core.emitMine("Hi", id: "54")
        core.emitMine("Hi", id: "55")
        await eventually("confirmed") { app.outbox.messages.isEmpty }
    }

    func testTheMessageCanArriveBeforeTheAnswer() async {
        let core = FakeCore { request in
            guard request.path.hasSuffix("/messages") else { return nil }
            try? await Task.sleep(for: .milliseconds(150))
            return .json(#"{"msgId":"55"}"#, status: 201)
        }
        let app = AppModel(core: core)
        start(app)
        core.emit(status: "ready")
        await eventually("ready") { app.status?.state == .ready }
        app.send("Hi", to: chat)
        app.send("Hi", to: chat)
        await eventually("sending") { app.outbox.messages.first?.state == .sending }
        core.emitMine("Hi", id: "55")
        await eventually("one left") { app.outbox.messages.count == 1 }
        await eventually("the second one goes out too") { app.outbox.messages.first?.state == .sent(messageID: "55") }
    }

    func testAFailedMessageIsOnlySentAgainWhenAsked() async {
        let failures = Counter()
        let core = FakeCore { request in
            guard request.path.hasSuffix("/messages") else { return nil }
            if await failures.next() == 1 {
                return .json(#"{"error":"HTTP error: error sending request for url (https://x)"}"#, status: 502)
            }
            return .json(#"{"msgId":"55"}"#, status: 201)
        }
        let app = AppModel(core: core)
        start(app)
        core.emit(status: "ready")
        await eventually("ready") { app.status?.state == .ready }
        app.send("Hi", to: chat)
        await eventually("failed") { app.outbox.messages.first?.state == .failed("Can't reach Zalo") }
        core.emit(status: "ready")
        try? await Task.sleep(for: .milliseconds(100))
        let sent = await core.sent.count
        XCTAssertEqual(sent, 1)
        app.sendAgain(app.outbox.messages[0])
        await eventually("sent") { app.outbox.messages.first?.state == .sent(messageID: "55") }
    }

    func testNothingLeftOverGoesOutAfterALogout() async {
        let core = FakeCore()
        let app = AppModel(core: core)
        start(app)
        core.emit(status: "disconnected")
        await eventually("offline") { app.status?.state == .disconnected }
        app.send("Hi", to: chat)
        core.emit(#"{"type":"status","status":{"state":"logged_out","loggedOutReason":"expired"}}"#)
        core.emit(status: "ready")
        await eventually("logged in again") { app.status?.state == .ready }
        XCTAssertEqual(app.outbox.messages.map(\.state), [.failed("You were logged out before this was sent.")])
        let sent = await core.sent
        XCTAssertEqual(sent, [])
    }

    func testUnsentMessagesSurviveARestart() {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        addTeardownBlock { try? FileManager.default.removeItem(at: file) }
        let before = Outbox(file: file)
        for text in ["waiting", "sending", "sent"] { before.add(text, to: chat, quote: nil) }
        before.set(.sending, for: before.messages[1].id)
        before.set(.sent(messageID: "1"), for: before.messages[2].id)

        let after = Outbox(file: file)
        XCTAssertEqual(after.messages.map(\.text), ["waiting", "sending"])
        XCTAssertEqual(after.messages.map(\.state), [.waiting, .failed("The app was closed while this was being sent.")])
    }

    // MARK: The open chat

    func testTheOpenChatIsMarkedReadOnlyWhileTheAppIsOnScreen() async {
        let core = FakeCore()
        let app = AppModel(core: core)
        start(app)
        core.emit(status: "ready")
        await eventually("ready") { app.status?.state == .ready }
        let open = ChatModel(ref: chat, app: app)
        app.openChat = open
        app.leftScreen()
        core.emit(#"{"type":"message","message":{"id":"2","threadId":"7","threadKind":"user","ts":5,"text":"Hi"}}"#)
        await eventually("the message") { open.messages.count == 1 }
        let read = FakeCore.Request("POST", "/api/threads/user/7/read")
        let early = await core.requests.contains(read)
        XCTAssertFalse(early)
        app.becameActive()
        await eventually("read") { await core.requests.contains(read) }
    }

    func testThePauseOfTheBackgroundEndsOnScreen() async {
        let core = FakeCore()
        let app = AppModel(core: core)
        start(app)
        let resume = FakeCore.Request("POST", "/api/listener/resume")
        func resumes() async -> Int { await core.requests.filter { $0 == resume }.count }

        app.leftScreen()
        core.emit(status: "paused")
        await eventually("paused") { app.status?.state == .paused }
        let inTheBackground = await resumes()
        XCTAssertEqual(inTheBackground, 0)

        app.becameActive()
        await eventually("resumed") { await resumes() == 1 }
        core.emit(status: "ready")
        // The pause was already on its way and arrives after all.
        core.emit(status: "paused")
        await eventually("resumed again") { await resumes() == 2 }
    }

    func testTheMemberCountIncludesMe() async {
        let group = ThreadRef(kind: .group, id: "9")
        let core = FakeCore { request in
            switch request.path {
            case "/api/threads/group/9/info": .json(#"{"members":[{"id":"1","name":"Vy"},{"id":"2","name":"Huy"}]}"#)
            case "/api/threads/user/7/info": .json(#"{"lastOnline":null}"#)
            case let path where path.contains("/messages"): .json(#"{"messages":[]}"#)
            default: nil
            }
        }
        let app = AppModel(core: core)
        for (ref, subtitle) in [(group, "3 members"), (chat, nil)] {
            let open = ChatModel(ref: ref, app: app)
            await open.open()
            XCTAssertEqual(open.subtitle, subtitle)
            XCTAssertNil(app.notice)
        }
    }

    /// After being offline, everything missed comes as one event.
    func testMessagesThatComeTogetherReachTheOpenChat() async {
        func message(_ id: String, _ text: String, in thread: String = "7") -> String {
            #"{"id":"\#(id)","threadId":"\#(thread)","threadKind":"user","ts":\#(id),"text":"\#(text)"}"#
        }
        let core = FakeCore()
        let app = AppModel(core: core)
        start(app)
        let open = ChatModel(ref: chat, app: app)
        app.openChat = open
        let missed = [message("2", "Two"), message("3", "Other chat", in: "8"), message("1", "One")]
        core.emit(#"{"type":"messages","events":["# + missed.map { #"{"type":"message","message":\#($0)}"# }.joined(separator: ",") + "]}")
        await eventually("both messages") { open.messages.map(\.text) == ["One", "Two"] }
        core.emit(#"{"type":"messages_updated","messages":[\#(message("1", "One!")),\#(message("2", "Two!"))]}"#)
        await eventually("both changes") { open.messages.map(\.text) == ["One!", "Two!"] }
        core.emit(#"{"type":"message_deleted","threadKind":"user","threadId":"7","id":"1"}"#)
        await eventually("one left") { open.messages.map(\.text) == ["Two!"] }
    }

    func testLoginProblemsInPlainWords() {
        func text(_ error: String?) -> String? { SessionStatus(state: .loggedOut, error: error).loginProblem }
        XCTAssertNil(text(nil))
        XCTAssertEqual(text("Login was declined on the phone. Try again."), "Login was declined on the phone. Try again.")
        XCTAssertEqual(text("no internet connection"), "No internet connection")
        XCTAssertEqual(text("HTTP error: error sending request for url (https://id.zalo.me)"), "Can't reach Zalo")
        XCTAssertNil(SessionStatus(state: .disconnected, error: "Connection closed").loginProblem)
    }

    func testConnectionProblemsInPlainWords() {
        func text(_ error: String?) -> String { SessionStatus(state: .disconnected, error: error).connectionProblem }
        XCTAssertEqual(text("Connection closed (1006: IO error: peer closed connection)"), "Connection lost. Reconnecting…")
        XCTAssertEqual(text("no internet connection"), "No internet connection")
        XCTAssertEqual(text("connection timed out"), "Can't reach Zalo")
        XCTAssertEqual(text(nil), "Connection lost. Reconnecting…")
        XCTAssertTrue(text("Zalo Web was opened somewhere else").hasPrefix("Zalo Web was opened somewhere else."))
    }
}

private actor Counter {
    private var count = 0

    func next() -> Int {
        count += 1
        return count
    }
}
