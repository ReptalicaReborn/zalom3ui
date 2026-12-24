import ImageIO
import SwiftUI
import UniformTypeIdentifiers

/// Loads pictures and files from the web and keeps them: pictures in memory while the app runs, everything on disk as
/// long as iOS has room.
final class MediaStore: @unchecked Sendable {
    static let shared = MediaStore()

    private let pictures = NSCache<NSString, UIImage>()
    /// Made with the first download and not with the store, which is made while a screen is drawn: that can't wait for files.
    private static let session: URLSession = {
        let configuration = URLSessionConfiguration.default
        configuration.urlCache = URLCache(memoryCapacity: 8 << 20, diskCapacity: 300 << 20)
        // A picture's link never changes its content.
        configuration.requestCachePolicy = .returnCacheDataElseLoad
        return URLSession(configuration: configuration)
    }()
    /// The folder for downloaded files, without the ones of the last time.
    private static let previews: URL = {
        let folder = FileManager.default.temporaryDirectory.appending(path: "previews")
        try? FileManager.default.removeItem(at: folder)
        return folder
    }()

    private init() {
        pictures.totalCostLimit = 80 << 20
    }

    /// The picture if it is already in memory.
    func loadedPicture(_ url: URL, pixels: Int) -> UIImage? {
        pictures.object(forKey: Self.key(url, pixels))
    }

    /// The picture, no larger than `pixels` on its longer side.
    func picture(_ url: URL, pixels: Int) async throws -> UIImage {
        if let loaded = loadedPicture(url, pixels: pixels) { return loaded }
        let picture = try Self.decode(try await data(url), pixels: pixels)
        pictures.setObject(picture, forKey: Self.key(url, pixels), cost: Int(picture.size.width * picture.size.height * 4))
        return picture
    }

    func data(_ url: URL) async throws -> Data {
        if let file = SampleMedia.file(for: url) { return try Data(contentsOf: file) }
        let (data, response) = try await Self.session.data(from: url)
        try Self.check(response)
        return data
    }

    /// Downloads a file under its own name, for Quick Look and sharing.
    func file(_ url: URL, name: String) async throws -> URL {
        let source: URL
        var type: UTType?
        if let sample = SampleMedia.file(for: url) {
            source = sample
        } else {
            let (download, response) = try await Self.session.download(from: url)
            try Self.check(response)
            source = download
            type = response.mimeType.flatMap { UTType(mimeType: $0) }
        }
        let folder = Self.previews.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var target = folder.appending(path: name.replacingOccurrences(of: "/", with: "-"))
        // Quick Look goes by the extension.
        if target.pathExtension.isEmpty {
            target.appendPathExtension(Attachment.fileExtension(url.path()).nonBlank ?? type?.preferredFilenameExtension ?? "bin")
        }
        try FileManager.default.copyItem(at: source, to: target)
        return target
    }

    private static func key(_ url: URL, _ pixels: Int) -> NSString {
        "\(pixels) \(url.absoluteString)" as NSString
    }

    private static func check(_ response: URLResponse) throws {
        if let status = (response as? HTTPURLResponse)?.statusCode, !(200..<300).contains(status) {
            throw URLError(.badServerResponse)
        }
    }

    private static func decode(_ data: Data, pixels: Int) throws -> UIImage {
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: pixels,
        ]
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else {
            throw URLError(.cannotDecodeContentData)
        }
        return UIImage(cgImage: image)
    }
}

/// A picture from the web that fills its frame, or fits into it. Shows nothing until it is loaded.
struct RemoteImage: View {
    var url: URL
    /// The longer side of its frame.
    var points: CGFloat
    var contentMode = ContentMode.fill
    /// Set when loading failed.
    var failed: Binding<Bool>?

    @State private var picture: UIImage?
    @Environment(\.displayScale) private var scale

    var body: some View {
        let pixels = Int(points * scale)
        Color.clear
            .overlay {
                if let picture = picture ?? MediaStore.shared.loadedPicture(url, pixels: pixels) {
                    Image(uiImage: picture).resizable().aspectRatio(contentMode: contentMode)
                }
            }
            .clipped()
            .task(id: url) {
                failed?.wrappedValue = false
                do {
                    picture = try await MediaStore.shared.picture(url, pixels: pixels)
                } catch where !Task.isCancelled {
                    failed?.wrappedValue = true
                } catch {}
            }
    }
}

/// A GIF or animated WebP, playing. A still picture just shows.
struct AnimatedImage: UIViewRepresentable {
    var url: URL
    var contentMode = UIView.ContentMode.scaleAspectFill

    func makeUIView(context: Context) -> UIImageView {
        let view = UIImageView()
        view.contentMode = contentMode
        view.clipsToBounds = true
        // SwiftUI decides the size, not the picture.
        view.setContentHuggingPriority(.defaultLow, for: .horizontal)
        view.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        view.setContentCompressionResistancePriority(.defaultLow, for: .vertical)
        context.coordinator.play(url, in: view)
        return view
    }

    func updateUIView(_ view: UIImageView, context: Context) {
        context.coordinator.play(url, in: view)
    }

    static func dismantleUIView(_ view: UIImageView, coordinator: Coordinator) {
        coordinator.stop()
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    @MainActor
    final class Coordinator {
        /// Tells a running animation to end.
        private final class Playback { var isStopped = false }

        private var url: URL?
        private var playback = Playback()
        private var loading: Task<Void, Never>?

        func play(_ url: URL, in view: UIImageView) {
            guard url != self.url else { return }
            stop()
            self.url = url
            let playback = Playback()
            self.playback = playback
            loading = Task { [weak view] in
                guard let data = try? await MediaStore.shared.data(url), !playback.isStopped else { return }
                // Decodes one frame at a time, so a long GIF doesn't fill the memory.
                let options = [kCGImageAnimationLoopCount: Double.infinity] as CFDictionary
                let status = CGAnimateImageDataWithBlock(data as CFData, options) { [weak view] _, frame, stop in
                    if playback.isStopped || view == nil { stop.pointee = true }
                    view?.image = UIImage(cgImage: frame)
                }
                if status != noErr { view?.image = UIImage(data: data) }
            }
        }

        func stop() {
            playback.isStopped = true
            loading?.cancel()
        }
    }
}
