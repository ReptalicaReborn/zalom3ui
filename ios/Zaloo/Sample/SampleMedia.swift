import Foundation

/// The sample chats' pictures and sounds are files in the app, behind links to a host that can't exist.
enum SampleMedia {
    static let host = "sample.invalid"

    static func file(for url: URL) -> URL? {
        guard url.host() == host else { return nil }
        return Bundle.main.url(forResource: url.deletingPathExtension().lastPathComponent, withExtension: url.pathExtension)
    }
}
