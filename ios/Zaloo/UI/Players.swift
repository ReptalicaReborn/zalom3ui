import AVKit
import QuickLook
import SwiftUI

extension AVAudioSession {
    /// Without sound of its own, the app lets music in other apps play on.
    func playAlongside() { try? setCategory(.ambient) }

    /// For something the user asked to hear: also with the ring switch on silent.
    func playAloud() { try? setCategory(.playback) }
}

/// Plays voice messages, one at a time.
@MainActor
@Observable
final class VoicePlayer {
    static let shared = VoicePlayer()

    private(set) var url: URL?
    private(set) var isPlaying = false
    /// 0 to 1.
    private(set) var progress = 0.0

    @ObservationIgnored private var player: AVPlayer?
    @ObservationIgnored private var timer: Any?
    @ObservationIgnored private var end: NSObjectProtocol?

    /// Plays the message, or pauses it and goes on from there.
    func toggle(_ url: URL, duration: Int?) {
        if self.url == url, let player {
            isPlaying ? player.pause() : player.play()
            isPlaying.toggle()
            return
        }
        stop()
        AVAudioSession.sharedInstance().playAloud()
        let player = AVPlayer(url: SampleMedia.file(for: url) ?? url)
        self.player = player
        self.url = url
        let seconds = Double(duration ?? 0) / 1000
        timer = player.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 20), queue: .main) { [weak self] time in
            MainActor.assumeIsolated {
                self?.progress = seconds > 0 ? min(1, time.seconds / seconds) : 0
            }
        }
        end = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.didPlayToEndTimeNotification, object: player.currentItem, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.stop() }
        }
        player.play()
        isPlaying = true
    }

    func stop() {
        guard let player else { return }
        if let timer { player.removeTimeObserver(timer) }
        if let end { NotificationCenter.default.removeObserver(end) }
        player.pause()
        self.player = nil
        timer = nil
        end = nil
        url = nil
        isPlaying = false
        progress = 0
        // Music that was playing in another app may go on.
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        AVAudioSession.sharedInstance().playAlongside()
    }
}

/// A GIF that is really a video: plays muted, over and over.
struct LoopingVideo: UIViewRepresentable {
    var url: URL

    final class PlayerView: UIView {
        override static var layerClass: AnyClass { AVPlayerLayer.self }
        private let player = AVQueuePlayer()
        private let looper: AVPlayerLooper

        init(url: URL) {
            looper = AVPlayerLooper(player: player, templateItem: AVPlayerItem(url: url))
            super.init(frame: .zero)
            player.isMuted = true
            player.preventsDisplaySleepDuringVideoPlayback = false
            if let layer = self.layer as? AVPlayerLayer {
                layer.videoGravity = .resizeAspectFill
                layer.player = player
            }
            play()
            // iOS pauses the video when the app leaves the screen.
            NotificationCenter.default.addObserver(
                self, selector: #selector(play), name: UIApplication.didBecomeActiveNotification, object: nil
            )
        }

        @objc private func play() { player.play() }

        @available(*, unavailable)
        required init?(coder: NSCoder) { fatalError("Not used in a storyboard") }
    }

    func makeUIView(context: Context) -> PlayerView { PlayerView(url: url) }
    func updateUIView(_ view: PlayerView, context: Context) {}
}

/// Opens a video in the system player.
@MainActor
func playVideo(_ url: URL) {
    VoicePlayer.shared.stop()
    AVAudioSession.sharedInstance().playAloud()
    let controller = AVPlayerViewController()
    controller.player = AVPlayer(url: url)
    showOnTop(controller) { controller.player?.play() }
}

/// Shows a picture or a file in Quick Look, which can also share and save it.
@MainActor
func openFile(_ file: URL) {
    showOnTop(FilePreview(file: file))
}

private final class FilePreview: QLPreviewController, QLPreviewControllerDataSource {
    private let file: URL

    init(file: URL) {
        self.file = file
        super.init(nibName: nil, bundle: nil)
        dataSource = self
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("Not used in a storyboard") }

    func numberOfPreviewItems(in controller: QLPreviewController) -> Int { 1 }
    func previewController(_ controller: QLPreviewController, previewItemAt index: Int) -> QLPreviewItem { file as NSURL }
}

/// Shows a screen over everything else.
@MainActor
private func showOnTop(_ controller: UIViewController, then: (() -> Void)? = nil) {
    let window = UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first
    guard var top = window?.rootViewController else { return }
    while let presented = top.presentedViewController { top = presented }
    top.present(controller, animated: true, completion: then)
}
