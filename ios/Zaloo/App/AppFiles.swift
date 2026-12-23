import Foundation

/// The app's files. Only this app can read them, and they stay out of backups: whoever restores the login of a backup is
/// logged in as you.
enum AppFiles {
    /// The Rust core's login, chats and settings.
    static let data = folder.appending(path: "core")
    static let log = folder.appending(path: "zaloo.log")
    static let outbox = folder.appending(path: "outbox.json")

    private static let folder: URL = {
        var folder = URL.applicationSupportDirectory.appending(path: "Zaloo")
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? folder.setResourceValues(values)
        return folder
    }()
}
