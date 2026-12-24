import XCTest

/// Uses the app like a person would, mostly with the sample chats. Saves a picture of every screen in the folder
/// $SCREENSHOT_DIR (TEST_RUNNER_SCREENSHOT_DIR for xcodebuild), or in the test report without one.
@MainActor
final class ScreensTests: XCTestCase {
    private let app = XCUIApplication()
    /// GitHub's Macs can be slow.
    private let patience = 30.0

    override func setUp() async throws {
        continueAfterFailure = false
    }

    // MARK: Login

    func testLogin() {
        app.launch()
        tap("How does this work?")
        XCTAssertTrue(app.navigationBars["How to log in"].waitForExistence(timeout: patience))
        shoot("login-help")
        tap("Done")
        XCTAssertTrue(app.buttons["Get QR code"].waitForExistence(timeout: patience))
        shoot("login")

        // A real code from Zalo, or the reason in plain words when this computer can't reach it. That can take a while:
        // the core makes four requests and gives each one 20 seconds to connect.
        tap("Get QR code")
        let code = element("login-code")
        let problem = element("login-problem")
        let answer = expectation(for: NSPredicate { _, _ in code.exists || problem.exists }, evaluatedWith: nil)
        wait(for: [answer], timeout: 90)
        shoot("login-code")
        XCTAssertFalse(problem.exists && problem.label.contains("http"), problem.label)
    }

    // MARK: Chats

    func testChatList() {
        openSample()
        shoot("chats")

        row("James Carter").swipeLeft()
        XCTAssertTrue(app.buttons["Pin"].waitForExistence(timeout: patience))
        shoot("chats-swipe")
        tap("Pin")
        // Pinned chats come first, ordered by their last message.
        let coffee = row("Cà phê cuối tuần ☕️"), james = row("James Carter"), minhAnh = row("Minh Anh")
        eventually { coffee.frame.minY < james.frame.minY && james.frame.minY < minhAnh.frame.minY }

        row("Dự án Hoa Sen").swipeLeft()
        tap("Unmute")
        eventually { !self.app.images["Muted"].exists && !self.row("Dự án Hoa Sen").label.contains("Muted") }
    }

    func testSearch() {
        openSample()
        app.swipeDown()
        let field = app.searchFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: patience))
        // Without Vietnamese marks, on purpose.
        write("da nang", into: field)
        let hit = anything(containing: "Cậu đến Đà Nẵng chưa?")
        XCTAssertTrue(hit.waitForExistence(timeout: patience))
        shoot("search")
        openChat(hit)
        XCTAssertTrue(message("Cậu đến Đà Nẵng chưa?").waitForExistence(timeout: patience))
        eventually { self.isReadable(self.message("Cậu đến Đà Nẵng chưa?")) }
        shoot("search-hit")
    }

    func testConversation() {
        openSample()
        open("Minh Anh")
        XCTAssertTrue(message("Gửi thêm ảnh cho mình xem với nhé!").waitForExistence(timeout: patience))
        eventually { self.isReadable(self.message("Gửi thêm ảnh cho mình xem với nhé!")) }
        shoot("chat")

        write("Ok! Tối nay mình gửi nhé", into: element("message-field"))
        // The messages move up with the keyboard.
        eventually { self.isReadable(self.message("Gửi thêm ảnh cho mình xem với nhé!")) }
        shoot("chat-writing")
        tap("Send")
        // Minh Anh types from 2 to 4 seconds later. A slow Mac is too slow to look for that; the unit tests do.
        Thread.sleep(forTimeInterval: 2.4)
        save("chat-typing")
        XCTAssertTrue(message("Ok! Tối nay mình gửi nhé").waitForExistence(timeout: patience))
        eventually { self.isReadable(self.message("Ok! Tối nay mình gửi nhé")) }
        let reply = message("Tuyệt quá 🎉")
        XCTAssertTrue(reply.waitForExistence(timeout: patience))
        eventually { self.isReadable(reply) }
        shoot("chat-reply")

        reply.press(forDuration: 1.2)
        XCTAssertTrue(app.buttons["Reply"].waitForExistence(timeout: patience))
        shoot("chat-menu")
        app.buttons["heart"].firstMatch.tap()
        XCTAssertTrue(app.descendants(matching: .any)["❤️ 1"].firstMatch.waitForExistence(timeout: patience))

        reply.press(forDuration: 1.2)
        tap("Reply")
        XCTAssertTrue(app.buttons["Cancel reply"].waitForExistence(timeout: patience))
        shoot("chat-quoting")
    }

    /// Older messages load above the ones on screen, which must not move.
    func testOlderMessagesDontMoveTheChat() {
        openSample()
        open("Minh Anh")
        XCTAssertTrue(message("Gửi thêm ảnh cho mình xem với nhé!").waitForExistence(timeout: patience))
        for page in 1...7 {
            app.swipeDown()
            waitUntilStill(middle)
            let before = middle()
            Thread.sleep(forTimeInterval: 0.7)
            XCTAssertEqual(before, middle(), "The chat moved after swipe \(page)")
        }
        shoot("chat-oldest")
        XCTAssertTrue(app.buttons["Newest message"].isHittable)
        tap("Newest message")
        eventually { self.isReadable(self.message("Gửi thêm ảnh cho mình xem với nhé!")) }
    }

    func testCards() {
        openSample()
        open("Cà phê cuối tuần ☕️")
        XCTAssertTrue(message("Quán Tây Hồ nhé, gần nhà mình 😆").waitForExistence(timeout: patience))
        shoot("group")
        goBack()
        for (name, text, picture) in [
            ("Dự án Hoa Sen", "Kế hoạch quý 1.pdf", "file-and-link"), ("Mẹ", "Missed voice call", "photo-and-call"),
            ("James Carter", "Hoàn Kiếm, Hà Nội", "location"), ("Tiệm hoa Mai", "Xem đơn hàng", "official-account"),
        ] {
            open(name)
            XCTAssertTrue(anything(containing: text).waitForExistence(timeout: patience), name)
            shoot(picture)
            goBack()
        }
    }

    func testPhoto() {
        openSample()
        open("Mẹ")
        let photo = app.buttons["Photo"].firstMatch
        XCTAssertTrue(photo.waitForExistence(timeout: patience))
        photo.press(forDuration: 1.2)
        XCTAssertTrue(app.buttons["Reply"].waitForExistence(timeout: patience))
        shoot("photo-menu")
        tap("Reply")
        XCTAssertTrue(app.buttons["Cancel reply"].waitForExistence(timeout: patience))
        tap("Cancel reply")

        // Dragging the messages down into the keyboard closes it. That doesn't open the photo below the finger.
        let field = element("message-field")
        eventually { field.frame.maxY < self.app.frame.height * 0.7 }
        photo.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.85)))
        eventually { field.frame.minY > self.app.frame.height * 0.8 }
        XCTAssertFalse(isPhotoOpen())

        photo.tap()
        eventually { self.isPhotoOpen() }
        shoot("photo")
    }

    // MARK: Settings

    func testSettings() {
        openSample()
        tap("Settings")
        XCTAssertTrue(app.switches.firstMatch.waitForExistence(timeout: patience))
        shoot("settings")
        app.buttons["Dark"].firstMatch.tap()
        eventually { self.brightness() < 0.4 }
        shoot("settings-dark")
        app.buttons["System"].firstMatch.tap()
        eventually { self.brightness() > 0.6 }
        app.swipeUp()
        tap("Leave the sample chats")
        XCTAssertTrue(app.buttons["Get QR code"].waitForExistence(timeout: patience))
    }

    func testDarkMode() {
        app.launchArguments = ["-appearance", "dark"]
        openSample()
        shoot("dark-chats")
        open("Minh Anh")
        XCTAssertTrue(message("Gửi thêm ảnh cho mình xem với nhé!").waitForExistence(timeout: patience))
        shoot("dark-chat")
        goBack()
        open("Cà phê cuối tuần ☕️")
        XCTAssertTrue(message("Quán Tây Hồ nhé, gần nhà mình 😆").waitForExistence(timeout: patience))
        shoot("dark-group")
    }

    func testLargeText() {
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityL"]
        openSample()
        shoot("large-chats")
        open("Minh Anh")
        XCTAssertTrue(message("Gửi thêm ảnh cho mình xem với nhé!").waitForExistence(timeout: patience))
        shoot("large-chat")
    }

    // MARK: Helpers

    private func openSample() {
        app.launch()
        tap("Look around with sample chats")
        XCTAssertTrue(row("Minh Anh").waitForExistence(timeout: patience))
    }

    private func open(_ chat: String) {
        XCTAssertTrue(row(chat).waitForExistence(timeout: patience), "No chat \(chat)")
        openChat(row(chat))
    }

    /// Taps what opens a chat, then only looks at the screen until the chat is there. When a test asks the app something
    /// while the first chat slides in, the app can stand still for minutes on a slow Mac.
    private func openChat(_ link: XCUIElement) {
        let before = header()
        link.tap()
        eventually { self.header() != before }
        waitUntilStill(header, for: 1, atMost: patience)
    }

    private func goBack() {
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.navigationBars["Chats"].waitForExistence(timeout: patience))
    }

    private func tap(_ button: String) {
        let button = app.buttons[button].firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: patience), "No button \(button)")
        button.tap()
    }

    /// Tries again if nothing arrives: on a slow Mac, the simulator's keyboard can quit, and iOS then takes the cursor away.
    private func write(_ text: String, into field: XCUIElement) {
        let empty = field.value as? String
        for attempt in 1...3 {
            field.tap()
            // It can also just be late. Then it mustn't arrive twice.
            if attempt > 1, field.value as? String != empty { return }
            field.typeText(text)
            let end = Date(timeIntervalSinceNow: patience)
            while Date() < end {
                if field.value as? String != empty { return }
                Thread.sleep(forTimeInterval: 0.2)
            }
        }
    }

    /// A row of the chat list. All its texts can be one element, with the name first.
    private func row(_ name: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
    }

    private func anything(containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func element(_ identifier: String) -> XCUIElement {
        app.descendants(matching: .any)[identifier].firstMatch
    }

    /// The bubble with this text.
    private func message(_ text: String) -> XCUIElement {
        app.staticTexts.matching(NSPredicate(format: "label == %@", text)).firstMatch
    }

    /// Whether nothing covers a message: it is between the header and the message field. (`isHittable` would end the test
    /// when the message is just moving.)
    private func isReadable(_ message: XCUIElement) -> Bool {
        let field = element("message-field")
        guard message.exists, field.exists else { return false }
        let frame = message.frame
        return frame.minY > 90 && frame.maxY < field.frame.minY
    }

    private func eventually(_ condition: @escaping () -> Bool, line: UInt = #line) {
        let end = Date(timeIntervalSinceNow: patience)
        while Date() < end {
            if condition() { return }
            Thread.sleep(forTimeInterval: 0.1)
        }
        XCTFail("Didn't happen", line: line)
    }

    /// Whether a photo fills the screen from side to side. In a chat, there is little but background on the right, which
    /// makes a tiny file.
    private func isPhotoOpen() -> Bool { (pixels(x: 0.8...0.9, y: 0.35...0.65)?.count ?? 0) > 40_000 }

    /// The middle of the screen, without the scroll bar.
    private func middle() -> Data? { pixels(x: 0...0.9, y: 0.35...0.65) }

    /// The title of the chats or who a chat is with, without the clock above.
    private func header() -> Data? { pixels(x: 0...1, y: 0.075...0.12) }

    /// What a part of the screen looks like. This asks the app nothing.
    private func pixels(x: ClosedRange<CGFloat>, y: ClosedRange<CGFloat>) -> Data? {
        guard let image = XCUIScreen.main.screenshot().image.cgImage else { return nil }
        let (width, height) = (CGFloat(image.width), CGFloat(image.height))
        let area = CGRect(
            x: width * x.lowerBound, y: height * y.lowerBound,
            width: width * (x.upperBound - x.lowerBound), height: height * (y.upperBound - y.lowerBound)
        )
        return image.cropping(to: area).flatMap { UIImage(cgImage: $0).pngData() }
    }

    /// The average of the whole screen: 0 is black, 1 is white.
    private func brightness() -> Double {
        let context = CGContext(
            data: nil, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceGray(),
            bitmapInfo: CGImageAlphaInfo.none.rawValue
        )
        guard let context, let image = XCUIScreen.main.screenshot().image.cgImage else { return .nan }
        context.interpolationQuality = .high
        context.draw(image, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        return Double(context.data?.load(as: UInt8.self) ?? 0) / 255
    }

    /// Waits until a part of the screen has stood still for a while. Not forever: some things never do.
    private func waitUntilStill(_ part: () -> Data?, for time: Double = 0, atMost limit: Double = 10) {
        let end = Date(timeIntervalSinceNow: limit)
        var last = part(), since = Date()
        while Date() < end {
            Thread.sleep(forTimeInterval: 0.15)
            let now = part()
            if now != last {
                (last, since) = (now, Date())
            } else if Date().timeIntervalSince(since) >= time {
                return
            }
        }
    }

    /// Takes a picture once nothing moves any more.
    private func shoot(_ name: String) {
        Thread.sleep(forTimeInterval: 0.6)
        waitUntilStill(middle)
        save(name)
    }

    private func save(_ name: String) {
        let picture = XCUIScreen.main.screenshot()
        if let folder = ProcessInfo.processInfo.environment["SCREENSHOT_DIR"] {
            try? picture.pngRepresentation.write(to: URL(fileURLWithPath: folder).appendingPathComponent("\(name).png"))
        } else {
            let attachment = XCTAttachment(screenshot: picture)
            attachment.name = name
            attachment.lifetime = .keepAlways
            add(attachment)
        }
    }
}
