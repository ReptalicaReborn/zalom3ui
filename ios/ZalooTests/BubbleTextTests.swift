import XCTest
@testable import Zaloo

final class BubbleTextTests: XCTestCase {
    /// What is a link in `text`, and where each one leads.
    private func links(_ text: String) -> [String: String] {
        let rich = AttributedString.linked(text)
        return rich.runs.reduce(into: [:]) { links, run in
            if let link = run.link { links[String(rich[run.range].characters)] = link.absoluteString }
        }
    }

    func testWebAndMailAddressesBecomeLinks() {
        XCTAssertEqual(links("Xem ảnh ở https://zalo.me/a?b=1 nhé."), ["https://zalo.me/a?b=1": "https://zalo.me/a?b=1"])
        XCTAssertEqual(links("👋🏽 zalo.me, an@example.com").keys.sorted(), ["an@example.com", "zalo.me"])
        XCTAssertEqual(links("Không, ấm lắm. Hẹn 12:30 nhé"), [:])
    }

    func testALinkStartsNoOtherApp() {
        for text in ["zalo://conversation?id=1", "itms-services://?action=download-manifest", "tel:0901234567", "facetime://an"] {
            XCTAssertEqual(links("Bấm vào \(text) nhé"), [:])
        }
    }

    func testMentionsStandOut() {
        var message = ChatMessage(
            id: "1", threadId: "2", threadKind: .group, fromId: "2", fromName: "Minh Anh", ts: 0, msgType: "webchat",
            text: "👋🏽 @An Nguyễn xem zalo.me"
        )
        message.mentions = [Mention(uid: "1", pos: 5, len: 10), Mention(uid: "2", pos: 50, len: 3)]
        let rich = message.richText
        let strong = rich.runs.filter { $0.inlinePresentationIntent == .stronglyEmphasized }.map { String(rich[$0.range].characters) }
        XCTAssertEqual(strong, ["@An Nguyễn"], "The one that doesn't fit is ignored")
    }

    func testAnUnknownAttachmentIsNamed() {
        func text(_ text: String, _ attachment: Attachment) -> String {
            var message = ChatMessage(
                id: "1", threadId: "2", threadKind: .user, fromId: "2", fromName: "Minh Anh", ts: 0, msgType: "webchat", text: text
            )
            message.attachment = attachment
            return String(message.richText.characters)
        }
        XCTAssertEqual(text("Hi", Attachment(kind: "other", title: "a.pdf")), "Hi\n📎 a.pdf")
        XCTAssertEqual(text("", Attachment(kind: "other", title: "a.pdf")), "📎 a.pdf")
        XCTAssertEqual(text("[File] a.pdf", Attachment(kind: "other", title: "a.pdf")), "[File] a.pdf", "Not twice")
    }
}
