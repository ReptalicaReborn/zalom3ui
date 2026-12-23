import Foundation

// What an attachment shows and which links it may use. Follows the Android app (ui/MediaKinds.kt, ui/MessageContent.kt).

/// How a photo, GIF or video is drawn.
enum PictureKind: Equatable {
    case photo
    /// A .gif or animated .webp file.
    case animation
    /// A GIF that Zalo delivers as a video file: plays by itself, muted, in a loop.
    case loopingVideo
    /// A video with a poster and a play button.
    case video
}

extension Attachment {
    var pictureKind: PictureKind? {
        switch kind {
        case "photo":
            return .photo
        case "gif":
            return Self.videoExtensions.contains(Self.fileExtension(href)) ? .loopingVideo : .animation
        case "video":
            // Zalo labels some GIFs as videos; only the file's own name says so.
            let isGIF = [Self.fileExtension(href), Self.fileExtension(title), fileExt?.lowercased()].contains("gif")
            return isGIF ? .animation : .video
        default:
            return nil
        }
    }

    /// The picture to load for a photo, GIF, sticker or video poster.
    var pictureURL: URL? {
        if pictureKind == .animation, ["gif", "webp"].contains(Self.fileExtension(href)) {
            return URL(media: href)
        }
        if pictureKind == .video || pictureKind == .loopingVideo || kind == "sticker" { return URL(media: thumb) }
        return URL(media: thumb) ?? URL(media: href)
    }

    /// The full-size picture, the video or the file itself.
    var mediaURL: URL? { URL(media: href) }

    /// Where a tap on a link, place or card goes.
    var link: URL? { URL(web: href) }

    /// "shop.example.com" for a link.
    var host: String? {
        domain?.nonBlank ?? link?.host().map { $0.hasPrefix("www.") ? String($0.dropFirst(4)) : $0 }
    }

    /// What the sender wrote under a photo or video. History from a phone puts the file's local path there instead.
    var caption: String? {
        guard pictureKind != nil, let title = title?.nonBlank, !Self.isLocalPath(title) else { return nil }
        return title
    }

    /// Whether the attachment is drawn as its own content. Otherwise the message shows its text label.
    var isShown: Bool {
        switch kind {
        case "photo", "gif", "video": true
        case "poll": poll != nil
        case "voice", "file", "link", "embed", "contact", "location", "call":
            [href, thumb, title, description, actionLabel].contains { $0 != nil }
        default: false
        }
    }

    /// Whether the picture fills the bubble, without a frame of its own around it.
    var isPicture: Bool { pictureKind != nil && (pictureURL != nil || mediaURL != nil) }

    /// Width divided by height of the picture's frame, kept between a tall portrait and a wide panorama.
    var aspectRatio: Double {
        guard let width, let height, width > 0, height > 0 else { return 4.0 / 3 }
        return min(max(Double(width) / Double(height), 0.75), 1.9)
    }

    private static let videoExtensions: Set = ["mp4", "m4v", "mov", "webm", "3gp", "mkv"]

    /// Lower-case extension of a link or file name, "" when it has none.
    static func fileExtension(_ value: String?) -> String {
        let path = (value ?? "").prefix { $0 != "?" && $0 != "#" }
        let name = path.split(separator: "/", omittingEmptySubsequences: false).last ?? ""
        guard let dot = name.lastIndex(of: ".") else { return "" }
        let ext = name[name.index(after: dot)...].lowercased()
        return (1...5).contains(ext.count) && ext.allSatisfy { $0.isLetter || $0.isNumber } ? ext : ""
    }

    private static func isLocalPath(_ text: String) -> Bool {
        let text = text.trimmingCharacters(in: .whitespaces).lowercased()
        return ["content://", "file://", "/storage/", "/sdcard/", "/data/", "/mnt/"].contains { text.hasPrefix($0) }
    }
}

extension URL {
    /// `text` as a web link. Anything else (local paths, other schemes) is never opened or loaded.
    init?(web text: String?) {
        guard let text = text?.trimmingCharacters(in: .whitespacesAndNewlines), let url = URL(string: text),
              ["http", "https"].contains(url.scheme?.lowercased()), url.host()?.isEmpty == false else { return nil }
        self = url
    }

    /// `text` as a link the app loads itself: always encrypted, iOS refuses the rest.
    init?(media text: String?) {
        guard let url = URL(web: text), var parts = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return nil }
        parts.scheme = "https"
        guard let secure = parts.url else { return nil }
        self = secure
    }
}

extension Int {
    /// "1.2 MB" for a file size.
    var fileSizeText: String {
        let units = [(1 << 30, "GB", 1), (1 << 20, "MB", 1), (1 << 10, "KB", 0)]
        for (size, name, digits) in units where self >= size {
            return String(format: "%.\(digits)f %@", Double(self) / Double(size), name)
        }
        return "\(self) B"
    }
}
