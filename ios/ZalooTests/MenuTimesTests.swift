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
        let timeline = Timeline()
        var watched = IndexPath(row: 0, section: 0), isClosed = false
        timeline.watch()
        timeline.values = {
            let cell = table.cellForRow(at: watched)
            let height: CGFloat = cell?.frame.height ?? 0
            let shownHeight: CGFloat = cell?.layer.presentation()?.bounds.height ?? 0
            var original = "nowhere"
            if let cell { original = Self.place(of: cell.contentView) }
            var copies: [String] = []
            for window in scene.windows {
                for view in window.all(where: { "\(type(of: $0))".contains("Portal") }) {
                    let opacity: Float = (view.layer.presentation() ?? view.layer).opacity
                    copies.append(Self.place(of: view) + String(format: " alpha %.1f", opacity))
                }
            }
            let clips = cell?.clipsToBounds == true || cell?.layer.masksToBounds == true
            return [
                ("field", Self.place(of: field)),
                ("row, set", String(format: "%.1f", height)),
                ("row, seen", String(format: "%.0f", shownHeight)),
                ("clips", clips ? "yes" : "no"),
                ("original", original),
                ("copies", copies.joined(separator: " | ")),
            ]
        }
        MessageTableView.log = {
            timeline.note($0)
            if $0.contains("IS CLOSED") { isClosed = true }
        }
        defer { MessageTableView.log = { _ in } }
        for (row, id) in chat.rows.reversed().prefix(4).enumerated() { print("Row \(row): \(id.id)") }

        typealias Step = (
            name: String, row: Int, keyboard: Bool, room: Bool, rounded: Bool, compound: Bool, slow: Bool, heart: Bool
        )
        let steps: [Step] = [
            ("1 nothing chosen, exact", 0, false, false, true, false, true, false),
            ("2 heart, with room", 0, false, true, true, false, true, true),
            ("3 heart off", 0, false, true, true, false, true, true),
            ("4 heart, exact", 0, false, false, true, false, true, true),
            ("5 with a heart, compound path, nothing", 0, false, true, true, true, true, false),
            ("6 with a heart, true outline, heart off", 0, false, true, false, false, true, true),
            ("7 heart, with room, keyboard", 0, true, true, true, false, true, true),
            ("8 heart off, keyboard, normal speed", 0, true, true, true, false, false, true),
            ("9 heart, with room, keyboard, normal speed", 0, true, true, true, false, false, true),
            ("10 heart on my message, with room", 2, false, true, true, false, true, true),
        ]
        for step in steps {
            watched = IndexPath(row: step.row, section: 0)
            MessageTableView.hasRoom = step.room
            MessageTableView.isRounded = step.rounded
            MessageTableView.isCompound = step.compound
            _ = step.keyboard ? field.becomeFirstResponder() : field.resignFirstResponder()
            try await Task.sleep(for: .seconds(2))
            timeline.begin("OPEN: \(step.name)")
            let bubble = table.rectForRow(at: watched)
            present(interaction, at: CGPoint(x: step.row == 0 ? 40 : bubble.maxX - 40, y: bubble.midY))
            try await Task.sleep(for: .seconds(3))
            if step.slow { slowMotion(true, in: scene) }
            timeline.begin("CLOSE: \(step.name)")
            isClosed = false
            interaction.dismissMenu()
            // An answer from Zalo takes a moment.
            try await Task.sleep(for: .seconds(step.slow ? 1.5 : 0.15))
            if step.heart, case .message(let message, _, _)? = chat.rows.reversed().dropFirst(step.row).first {
                timeline.note("HEART")
                chat.react(.heart, to: message)
            }
            for _ in 0..<600 where !isClosed { try await Task.sleep(for: .seconds(0.1)) }
            try await Task.sleep(for: .seconds(step.slow ? 5 : 2))
            timeline.end()
            slowMotion(false, in: scene)
        }
        print(timeline.lines.joined(separator: "\n"))
    }

    /// Where a view is on screen right now, in the middle of an animation as well.
    private static func place(of view: UIView) -> String {
        guard let window = view.window else { return "no window" }
        let layer = view.layer.presentation() ?? view.layer
        let place = layer.convert(layer.bounds, to: window.layer.presentation() ?? window.layer)
        return String(format: "%.0f,%.0f %.0fx%.0f", place.minX, place.minY, place.width, place.height)
    }

    /// The simulator's "Slow Animations", ten times slower.
    private func slowMotion(_ isOn: Bool, in scene: UIWindowScene) {
        func find<Function>(_ name: String, as type: Function.Type) -> Function? {
            dlsym(UnsafeMutableRawPointer(bitPattern: -2), name).map { unsafeBitCast($0, to: type) }
        }
        typealias Register = @convention(c) (UnsafePointer<CChar>, UnsafeMutablePointer<Int32>) -> UInt32
        typealias SetState = @convention(c) (Int32, UInt64) -> UInt32
        typealias Post = @convention(c) (UnsafePointer<CChar>) -> UInt32
        typealias Factor = @convention(c) () -> Float
        let name = "com.apple.UIKit.SimulatorSlowMotionAnimationState"
        var token: Int32 = 0
        _ = find("notify_register_check", as: Register.self)?(name, &token)
        _ = find("notify_set_state", as: SetState.self)?(token, isOn ? 1 : 0)
        _ = find("notify_post", as: Post.self)?(name)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
        let factor = find("UIAnimationDragCoefficient", as: Factor.self)?() ?? 1
        // If that didn't work, slower layers do much the same.
        for window in scene.windows { window.layer.speed = isOn && factor < 2 ? 0.1 : 1 }
        print("Slow motion \(isOn): factor \(factor), layers \(scene.windows.map(\.layer.speed))")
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
    func all(where isWanted: (UIView) -> Bool) -> [UIView] {
        (isWanted(self) ? [self] : []) + subviews.flatMap { $0.all(where: isWanted) }
    }

    func first<Found: UIView>(_ type: Found.Type) -> Found? {
        self as? Found ?? subviews.lazy.compactMap { $0.first(type) }.first
    }
}
