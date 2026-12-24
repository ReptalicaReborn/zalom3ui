import XCTest
@testable import Zaloo

final class AttachmentRulesTests: XCTestCase {
    func testPictureKinds() {
        XCTAssertEqual(Attachment(kind: "photo", href: "https://a.vn/x.jpg").pictureKind, .photo)
        XCTAssertEqual(Attachment(kind: "gif", href: "https://a.vn/x.gif").pictureKind, .animation)
        XCTAssertEqual(Attachment(kind: "gif", href: "https://a.vn/x.mp4?a=1").pictureKind, .loopingVideo)
        XCTAssertEqual(Attachment(kind: "video", href: "https://a.vn/x.mp4").pictureKind, .video)
        XCTAssertEqual(Attachment(kind: "video", href: "https://a.vn/x.gif").pictureKind, .animation)
        XCTAssertNil(Attachment(kind: "file", href: "https://a.vn/x.gif").pictureKind)
    }

    func testWhichPictureIsLoaded() {
        let (big, small) = ("https://a.vn/big.jpg", "https://a.vn/small.jpg")
        XCTAssertEqual(Attachment(kind: "photo", href: big, thumb: small).pictureURL?.absoluteString, small)
        XCTAssertEqual(Attachment(kind: "photo", href: big).pictureURL?.absoluteString, big)
        XCTAssertEqual(Attachment(kind: "gif", href: "https://a.vn/x.gif", thumb: small).pictureURL?.absoluteString, "https://a.vn/x.gif")
        XCTAssertEqual(Attachment(kind: "gif", href: "https://a.vn/x", thumb: small).pictureURL?.absoluteString, small)
        XCTAssertEqual(Attachment(kind: "sticker", href: big, thumb: small).pictureURL?.absoluteString, small)
        XCTAssertNil(Attachment(kind: "video", href: "https://a.vn/x.mp4").pictureURL, "A video is no picture")
    }

    func testOnlyWebLinksAreUsedAndMediaIsEncrypted() {
        XCTAssertNil(Attachment(kind: "photo", href: "content://media/1").pictureURL)
        XCTAssertNil(Attachment(kind: "photo", href: "file:///etc/hosts").mediaURL)
        XCTAssertNil(Attachment(kind: "link", href: "javascript:alert(1)").link)
        XCTAssertNil(Attachment(kind: "link", href: "https://").link)
        XCTAssertEqual(Attachment(kind: "photo", href: " http://a.vn/x.jpg?a=b ").mediaURL?.absoluteString, "https://a.vn/x.jpg?a=b")
        XCTAssertEqual(Attachment(kind: "link", href: "http://a.vn/x").link?.absoluteString, "http://a.vn/x", "Safari may open it as it is")
    }

    func testCaptions() {
        XCTAssertEqual(Attachment(kind: "photo", title: "Vừa tới nơi!").caption, "Vừa tới nơi!")
        XCTAssertNil(Attachment(kind: "photo", title: "/storage/emulated/0/a.jpg").caption)
        XCTAssertNil(Attachment(kind: "photo", title: " ").caption)
        XCTAssertNil(Attachment(kind: "file", title: "a.pdf").caption)
    }

    func testWhatIsDrawn() {
        XCTAssertTrue(Attachment(kind: "photo").isShown)
        XCTAssertFalse(Attachment(kind: "photo").isPicture)
        XCTAssertTrue(Attachment(kind: "video", href: "https://a.vn/x.mp4").isPicture)
        XCTAssertTrue(Attachment(kind: "file", title: "a.pdf").isShown)
        XCTAssertFalse(Attachment(kind: "file").isShown)
        XCTAssertFalse(Attachment(kind: "poll").isShown)
        XCTAssertFalse(Attachment(kind: "other", title: "x").isShown)
        XCTAssertFalse(Attachment(title: "x", href: "https://a.vn").isShown, "Old messages have no kind")
    }

    func testFramesAndHosts() {
        XCTAssertEqual(Attachment(width: 100, height: 1000).aspectRatio, 0.75)
        XCTAssertEqual(Attachment(width: 1000, height: 100).aspectRatio, 1.9)
        XCTAssertEqual(Attachment(width: 0, height: 100).aspectRatio, 4.0 / 3)
        XCTAssertEqual(Attachment(href: "https://www.a.vn/x").host, "a.vn")
        XCTAssertEqual(Attachment(href: "https://a.vn/x", domain: "Báo Mới").host, "Báo Mới")
        XCTAssertEqual(Attachment.fileExtension("Kế hoạch.PDF"), "pdf")
        XCTAssertEqual(Attachment.fileExtension("https://a.vn/v1.2/file"), "")
    }

    func testEveryAttachmentFieldIsOptional() throws {
        let json = #"{"id":"1","threadId":"2","threadKind":"user","ts":5,"text":"x","attachment":{"kind":"call","call":{}},"quote":null,"mentions":null}"#
        let message = try JSONDecoder().decode(ChatMessage.self, from: Data(json.utf8))
        XCTAssertEqual(message.attachment?.call, Attachment.Call())
        XCTAssertEqual(message.mentions, [])
        XCTAssertNil(message.quote)
    }

    /// Or one odd message would keep its whole chat from loading.
    func testAnUnreadableAttachmentLeavesTheMessage() throws {
        let json = #"{"id":"1","threadId":"2","threadKind":"user","ts":5,"text":"x","attachment":{"kind":"file","size":18446744073709551615}}"#
        let message = try JSONDecoder().decode(ChatMessage.self, from: Data(json.utf8))
        XCTAssertEqual(message.text, "x")
        XCTAssertNil(message.attachment)
    }
}
