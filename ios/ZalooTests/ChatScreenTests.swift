import SwiftUI
import XCTest
@testable import Zaloo

/// The chats on a real screen, opened from the chat list.
@MainActor
final class ChatScreenTests: XCTestCase {
    /// Whatever happens while a chat slides in, the app has to go on answering.
    func testTheAppNeverHangsWhileChatsOpenAndClose() async throws {
        let app = AppModel(core: SampleCore(), isSample: true)
        start(app)
        await eventually("the sample chats") { app.screen == .chats && !app.threads.isEmpty }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        let window = UIWindow(windowScene: scene)
        let screen = UIHostingController(rootView: ChatListScreen(app: app) {})
        window.rootViewController = screen
        window.makeKeyAndVisible()
        defer { window.isHidden = true }
        await eventually("the chat list is on screen") { screen.navigation != nil }
        let navigation = try XCTUnwrap(screen.navigation)

        let watch = HangWatch()
        var waits: [Double] = []
        for round in 1...3 {
            for thread in app.threads {
                watch.reset()
                app.path = [ChatRoute(ref: thread.ref)]
                await eventually("\(thread.name) is on screen") {
                    window.messageTable?.table.visibleCells.isEmpty == false && navigation.transitionCoordinator == nil
                }
                // Like the back button.
                navigation.popViewController(animated: true)
                await eventually("the chat list is back") { window.messageTable == nil && app.path.isEmpty }
                let longest = watch.longest
                waits.append(longest)
                // The first time, iOS loads fonts, symbols and emoji. On a busy Mac that alone can take half a minute.
                if round > 1 { XCTAssertLessThan(longest, 10, "\(thread.name), round \(round)") }
            }
        }
        print("Longest waits in seconds:", waits.map { String(format: "%.1f", $0) }.joined(separator: " "))
    }
}

/// Asks the main thread for an answer all the time and keeps the longest wait.
private final class HangWatch: @unchecked Sendable {
    private let lock = NSLock()
    private var last = Date()
    private var worst = 0.0
    private let timer = DispatchSource.makeTimerSource(queue: .main)

    init() {
        timer.schedule(deadline: .now(), repeating: 0.05)
        timer.setEventHandler { [weak self] in self?.answer() }
        timer.resume()
    }

    deinit { timer.cancel() }

    /// In seconds.
    var longest: Double { lock.withLock { max(worst, Date().timeIntervalSince(last)) } }

    func reset() { lock.withLock { (last, worst) = (Date(), 0) } }

    private func answer() {
        lock.withLock {
            worst = max(worst, Date().timeIntervalSince(last))
            last = Date()
        }
    }
}

private extension UIView {
    var messageTable: MessageTableView? {
        self as? MessageTableView ?? subviews.lazy.compactMap(\.messageTable).first
    }
}

private extension UIViewController {
    var navigation: UINavigationController? {
        self as? UINavigationController ?? children.lazy.compactMap(\.navigation).first
    }
}
