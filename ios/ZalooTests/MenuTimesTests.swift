import SwiftUI
import XCTest
@testable import Zaloo

/// TEMPORARY, only to measure: what happens on screen while the menu of a message opens and closes.
@MainActor
final class MenuTimesTests: XCTestCase {
    func testTimes() async throws {
        let app = AppModel(core: SampleCore(), isSample: true)
        start(app)
        await eventually("the sample chats") { app.screen == .chats && !app.threads.isEmpty }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: ChatListScreen(app: app) {})
        window.makeKeyAndVisible()
        defer { window.isHidden = true }
        try await Task.sleep(for: .seconds(2))
        let thread = try XCTUnwrap(app.threads.first { $0.name == "Minh Anh" })
        app.path = [ChatRoute(ref: thread.ref)]
        await eventually("the chat") { window.first(MessageTableView.self)?.table.visibleCells.isEmpty == false }
        try await Task.sleep(for: .seconds(4))

        let table = try XCTUnwrap(window.first(MessageTableView.self)).table, chat = try XCTUnwrap(app.openChat)
        let field = try XCTUnwrap(window.first(UITextView.self))
        let interaction = try XCTUnwrap(table.contextMenuInteraction)
        let newest = IndexPath(row: 0, section: 0)
        let timeline = Timeline()
        timeline.watch()
        timeline.values = {
            let cell = table.cellForRow(at: newest)
            let shownField = (field.layer.presentation() ?? field.layer)
                .convert(field.layer.bounds, to: window.layer.presentation() ?? window.layer)
            return [
                ("field, set", String(format: "%.0f", field.convert(field.bounds, to: window).minY)),
                ("field, seen", String(format: "%.0f", shownField.minY)),
                ("row, set", String(format: "%.1f", cell?.frame.height ?? 0)),
                ("row, seen", String(format: "%.1f", cell?.layer.presentation()?.bounds.height ?? 0)),
                ("content", String(format: "%.1f", cell?.contentView.bounds.height ?? 0)),
                ("content is in", cell?.contentView.superview.map { "\(type(of: $0))" } ?? "nothing"),
                ("clips", "\(cell?.clipsToBounds == true) \(cell?.contentView.clipsToBounds == true)"),
                ("windows", scene.windows.map { window in
                    "\(type(of: window))(" + window.subviews.map { "\(type(of: $0))" }.joined(separator: ",") + ")"
                }.joined(separator: " ")),
            ]
        }
        MessageTableView.log = { timeline.note($0) }
        defer { MessageTableView.log = { _ in } }

        let react: () -> Void = { if let message = chat.messages.last { chat.react(.heart, to: message) } }
        let steps: [(name: String, atOnce: Bool, action: () -> Void)] = [
            ("nothing chosen", false, {}),
            ("heart, rows wait", false, react),
            ("heart off, rows wait", false, react),
            ("heart, rows at once", true, react),
            ("heart off, rows at once", true, react),
            ("reply", false, { chat.quoting = chat.messages.last }),
            ("heart, rows wait, again", false, react),
        ]
        for step in steps {
            MessageTableView.showsAtOnce = step.atOnce
            field.becomeFirstResponder()
            try await Task.sleep(for: .seconds(3))
            timeline.begin("OPEN: \(step.name)")
            present(interaction, at: CGPoint(x: 40, y: table.rectForRow(at: newest).midY))
            try await Task.sleep(for: .seconds(4))
            timeline.begin("CLOSE: \(step.name)")
            step.action()
            interaction.dismissMenu()
            try await Task.sleep(for: .seconds(4))
            timeline.end()
            chat.quoting = nil
        }
        print(timeline.lines.joined(separator: "\n"))
    }

    /// Like a long press.
    private func present(_ interaction: UIContextMenuInteraction, at point: CGPoint) {
        let selector = NSSelectorFromString("_presentMenuAtLocation:")
        guard interaction.responds(to: selector) else { return XCTFail("Can't open the menu") }
        typealias Present = @convention(c) (AnyObject, Selector, CGPoint) -> Void
        unsafeBitCast(interaction.method(for: selector), to: Present.self)(interaction, selector, point)
    }
}

/// Writes down when something changes on screen.
@MainActor
private final class Timeline: NSObject {
    private(set) var lines: [String] = []
    var values: () -> [(String, String)] = { [] }
    private var last: [String: String] = [:]
    private var began = CACurrentMediaTime()
    private var frames = 0
    private var isOn = false
    private var link: CADisplayLink?

    func watch() {
        let names = [
            UIResponder.keyboardWillShowNotification, UIResponder.keyboardDidShowNotification,
            UIResponder.keyboardWillHideNotification, UIResponder.keyboardDidHideNotification,
        ]
        for name in names {
            NotificationCenter.default.addObserver(self, selector: #selector(keyboard), name: name, object: nil)
        }
        link = CADisplayLink(target: self, selector: #selector(tick))
        link?.add(to: .main, forMode: .common)
    }

    func begin(_ name: String) {
        end()
        lines.append("==== \(name)")
        (last, frames, isOn, began) = ([:], 0, true, CACurrentMediaTime())
        look()
    }

    func end() {
        if isOn { note("\(frames) frames") }
        isOn = false
    }

    func note(_ text: String) {
        if isOn { lines.append(String(format: "%7.3f  ", CACurrentMediaTime() - began) + text) }
    }

    private func look() {
        for (name, value) in values() where last[name] != value {
            last[name] = value
            note("\(name): \(value)")
        }
    }

    @objc private func tick() {
        guard isOn else { return }
        frames += 1
        look()
    }

    @objc private func keyboard(_ notification: Notification) {
        let duration = notification.userInfo?[UIResponder.keyboardAnimationDurationUserInfoKey] as? Double ?? -1
        let frame = notification.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? CGRect ?? .zero
        note("\(notification.name.rawValue), \(duration) s, to \(Int(frame.minY))")
    }
}

private extension UIView {
    func first<Found: UIView>(_ type: Found.Type) -> Found? {
        self as? Found ?? subviews.lazy.compactMap { $0.first(type) }.first
    }
}
