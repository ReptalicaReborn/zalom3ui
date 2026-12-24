import UIKit

/// iOS suspends an app seconds after it leaves the screen. This asks for the half minute it allows at most: enough for a
/// quick look at another app, for messages on their way out, and for confirming the login in the Zalo app.
@MainActor
final class BackgroundTime {
    private var id = UIBackgroundTaskIdentifier.invalid
    private var work: Task<Void, Never>?

    /// The app left the screen.
    func begin(_ app: AppModel) {
        finish()
        app.leftScreen()
        id = UIApplication.shared.beginBackgroundTask { [weak self] in self?.finish() }
        work = Task {
            try? await Task.sleep(for: .seconds(15))
            while app.isWaitingForLogin, !Task.isCancelled { try? await Task.sleep(for: .seconds(1)) }
            guard !Task.isCancelled else { return }
            await app.pause()
            finish()
        }
    }

    /// The app is on screen again.
    func end(_ app: AppModel) {
        finish()
        app.becameActive()
    }

    private func finish() {
        work?.cancel()
        work = nil
        guard id != .invalid else { return }
        UIApplication.shared.endBackgroundTask(id)
        id = .invalid
    }
}
