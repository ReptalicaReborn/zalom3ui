import XCTest
@testable import Zaloo

final class MessageTextTests: XCTestCase {
    private func message(_ text: String, type: String = "webchat", group: Bool = false, _ change: (inout ChatMessage) -> Void = { _ in }) -> ChatMessage {
        var message = ChatMessage(id: "1", threadId: "2", threadKind: group ? .group : .user, fromId: "2", fromName: "Minh Anh", ts: 0, msgType: type, text: text)
        change(&message)
        return message
    }

    func testServiceMessagesBecomeShortLines() {
        let lines = [
            "Các bạn đã trở thành bạn bè": "You are now connected on Zalo",
            "Bạn vừa kết bạn với  Đức Huy": "You are now connected with Đức Huy",
            "Thảo Vy đã tham gia nhóm": "Thảo Vy joined the group",
            "Thảo Vy đã rời khỏi nhóm": "Thảo Vy left the group",
            "Bạn đã rời khỏi nhóm": "You left the group",
            "Đăng nhập Zalo trên máy tính thành công": "Logged in to Zalo on PC",
            "Âm thanh cuộc gọi có vấn đề?": "Call audio issue?",
            "[System] Key changed": "Key changed",
        ]
        for (text, label) in lines { XCTAssertEqual(message(text).systemLabel, label) }
        XCTAssertEqual(message("Nhóm đã đổi tên", type: "group.event").systemLabel, "Nhóm đã đổi tên")
        XCTAssertEqual(message("", type: "chat.call.feedback").systemLabel, "Call audio issue?")
    }

    func testNormalMessagesStayBubbles() {
        XCTAssertNil(message("Mình đã tham gia rồi").systemLabel)
        XCTAssertNil(message("đã tham gia nhóm").systemLabel)
        XCTAssertNil(message("").systemLabel)
        XCTAssertNil(message("Thảo Vy đã tham gia nhóm") { $0.recalled = true }.systemLabel)
        XCTAssertNil(message("[Call]", type: "chat.system") { $0.attachment = Attachment(kind: "call") }.systemLabel)
    }

    func testPollEventsSayWhoAndWhich() {
        func event(_ question: String, _ change: (inout ChatMessage) -> Void = { _ in }) -> String? {
            message("[Poll]") {
                $0.attachment = Attachment(kind: "poll", poll: .init(pollId: 1, question: question, event: "vote"))
                change(&$0)
            }.systemLabel
        }
        XCTAssertEqual(event("Đi đâu?"), "Minh Anh updated the poll: Đi đâu?")
        XCTAssertEqual(event("") { $0.isSelf = true }, "You updated a poll")
        XCTAssertEqual(event("Đi đâu?") { $0.fromName = " " }, "Poll updated: Đi đâu?")
        XCTAssertNil(message("[Poll] Đi đâu?") { $0.attachment = Attachment(kind: "poll", poll: .init(pollId: 1)) }.systemLabel)
    }

    func testPreview() {
        XCTAssertEqual(message("Chào\n  bạn").preview, "Chào bạn")
        XCTAssertEqual(message("Chào", group: true).preview, "Minh Anh: Chào")
        XCTAssertEqual(message("Chào", group: true) { $0.isSelf = true }.preview, "You: Chào")
        XCTAssertEqual(message("Chào", group: true) { $0.fromName = "" }.preview, "Chào")
        XCTAssertEqual(message("Chào") { $0.recalled = true }.preview, "Message recalled")
        XCTAssertEqual(message("") { $0.attachment = Attachment(kind: "file", title: "a.pdf") }.preview, "📎 a.pdf")
        XCTAssertEqual(message(" ") { $0.attachment = Attachment(kind: "other") }.preview, "📎 Attachment")
        XCTAssertEqual(message("Thảo Vy đã tham gia nhóm", group: true).preview, "Thảo Vy joined the group")
    }

    /// The positions come from the sender's app, so they can be anything.
    func testAMentionThatDoesntFitIsIgnored() {
        let text = "@An chào 👋🏽 bạn"
        func marked(_ pos: Int, _ len: Int) -> String? {
            Mention(uid: "1", pos: pos, len: len).range(in: text).map { String(text[$0]) }
        }
        XCTAssertEqual(marked(0, 3), "@An")
        XCTAssertEqual(marked(9, 4), "👋🏽", "Counted in UTF-16 units")
        for (pos, len) in [(0, -1), (4, -2), (-1, 3), (0, 0), (5, 100), (100, 3), (.max, .max)] {
            XCTAssertNil(marked(pos, len), "\(len) at \(pos)")
        }
    }

    func testAnUnsupportedMessageNamesItsType() {
        XCTAssertEqual(message("[Unsupported message]", type: "chat.xyz").bubbleText, "[Unsupported message · chat.xyz]")
        XCTAssertEqual(message("[Unsupported message]", type: "").bubbleText, "[Unsupported message]")
        XCTAssertEqual(message("Hi", type: "chat.xyz").bubbleText, "Hi")
    }

    func testGroupsSayWhoIsTyping() {
        XCTAssertEqual(ThreadRef(kind: .user, id: "1").typingText("Vy"), "typing…")
        XCTAssertEqual(ThreadRef(kind: .group, id: "1").typingText("Vy"), "Vy is typing…")
        XCTAssertEqual(ThreadRef(kind: .group, id: "1").typingText(""), "typing…")
    }

    func testWhatCopyCopies() {
        XCTAssertEqual(message("Hi").copyText, "Hi")
        XCTAssertNil(message("[Photo]") { $0.attachment = Attachment(kind: "photo") }.copyText)
        XCTAssertEqual(message("[Photo]") { $0.attachment = Attachment(kind: "photo", title: "Biển") }.copyText, "Biển")
        XCTAssertEqual(message("[Link]") { $0.attachment = Attachment(kind: "link", href: "https://a.vn") }.copyText, "https://a.vn")
        XCTAssertEqual(message("Something new") { $0.attachment = Attachment(kind: "other") }.copyText, "Something new")
        XCTAssertNil(message("Hi") { $0.recalled = true }.copyText)
    }

    func testStatusLabel() {
        XCTAssertNil(message("Hi") { $0.status = "seen" }.statusLabel)
        XCTAssertEqual(message("Hi") { $0.isSelf = true; $0.status = "delivered" }.statusLabel, "Delivered")
        XCTAssertEqual(message("Hi", group: true) { $0.isSelf = true; $0.status = "sent"; $0.seenCount = 2 }.statusLabel, "Seen by 2")
        XCTAssertNil(message("Hi") { $0.isSelf = true; $0.status = "seen"; $0.recalled = true }.statusLabel)
    }

    func testSearchIgnoresVietnameseMarks() {
        XCTAssertEqual("Đức Huy".foldedForSearch, "duc huy")
        XCTAssertEqual("CÀ PHÊ SỮA ĐÁ".foldedForSearch, "ca phe sua da")
        XCTAssertEqual("Ca\u{0300} phe\u{0302}".foldedForSearch, "ca phe")
    }

    func testAvatarColorsMatchTheAndroidApp() {
        XCTAssertEqual(AvatarTint(key: "").letter, 0x1F4FD1) // hashCode 0
        XCTAssertEqual(AvatarTint(key: "abc").letter, 0xB24A12) // hashCode 96354
        XCTAssertEqual(AvatarTint(key: "Minh Anh").letter, 0x8A5A00) // hashCode -1297679599
        XCTAssertEqual(AvatarTint(key: "polygenelubricants").letter, 0x6B6512) // hashCode Int32.min
        XCTAssertEqual(AvatarTint(ThreadRef(kind: .group, id: "301")), AvatarTint(key: "group:301"))
    }
}
