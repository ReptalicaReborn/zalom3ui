import SwiftUI

/// A photo, GIF or video that fills the width of its bubble. A tap opens it.
struct Picture: View {
    var attachment: Attachment

    @State private var failed = false
    @State private var isOpening = false
    @Environment(\.isOnlyMeasured) private var isOnlyMeasured

    var body: some View {
        Button(action: open) {
            ZStack {
                Color(.tertiarySystemFill)
                if !isOnlyMeasured { picture }
                if failed {
                    Image(systemName: "photo").font(.largeTitle).foregroundStyle(.secondary)
                }
                if attachment.pictureKind == .video {
                    Image(systemName: "play.fill")
                        .font(.title2)
                        .foregroundStyle(.white)
                        .padding(16)
                        .background(.black.opacity(0.5), in: .circle)
                }
                if isOpening {
                    ProgressView().tint(.white).padding(12).background(.black.opacity(0.5), in: .circle)
                }
            }
            .aspectRatio(attachment.aspectRatio, contentMode: .fit)
            .overlay(alignment: .bottomLeading) {
                if attachment.pictureKind == .video, let duration = attachment.duration {
                    Text(verbatim: TimeText.duration(duration))
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.white)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(.black.opacity(0.5), in: .capsule)
                        .padding(8)
                }
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(attachment.pictureKind == .video ? "Video" : "Photo")
    }

    @ViewBuilder
    private var picture: some View {
        if attachment.pictureKind == .loopingVideo, let url = attachment.mediaURL {
            LoopingVideo(url: url)
        } else if attachment.pictureKind == .animation, let url = attachment.pictureURL {
            AnimatedImage(url: url)
        } else if let url = attachment.pictureURL {
            RemoteImage(url: url, points: 340, failed: $failed)
        }
    }

    private func open() {
        guard let url = attachment.mediaURL ?? attachment.pictureURL, !isOpening else { return }
        if attachment.pictureKind == .video || attachment.pictureKind == .loopingVideo {
            playVideo(url)
            return
        }
        isOpening = true
        Task {
            let file = try? await MediaStore.shared.file(url, name: "Photo")
            if let file { openFile(file) }
            failed = file == nil
            isOpening = false
        }
    }
}

/// A sticker stands on its own, without a bubble.
struct Sticker: View {
    var url: URL?

    @Environment(\.isOnlyMeasured) private var isOnlyMeasured

    var body: some View {
        Group {
            if let url, !isOnlyMeasured {
                AnimatedImage(url: url, contentMode: .scaleAspectFit)
            } else {
                RoundedRectangle(cornerRadius: 16).fill(.quaternary)
            }
        }
        .frame(width: 130, height: 130)
        .accessibilityElement()
        .accessibilityLabel("Sticker")
    }
}

/// Everything else that comes with a message: files, links, voice messages, calls, ...
struct AttachmentCard: View {
    var attachment: Attachment
    var isMine: Bool

    @Environment(\.openURL) private var openURL
    @State private var failed = false
    @State private var isOpening = false

    var body: some View {
        switch attachment.kind {
        case "voice":
            VoiceMessage(attachment: attachment)
        case "link", "embed":
            linkCard
        case "file":
            row(
                failed ? "exclamationmark.triangle.fill" : "doc.fill", attachment.title ?? "File",
                fileDetails.map { failed ? "Couldn't load the file" : $0 }, isBusy: isOpening
            ) { download() }
        case "location":
            row("mappin.and.ellipse", attachment.title ?? "Location", attachment.description) { open(attachment.link) }
        case "contact":
            row("person.crop.circle.fill", attachment.title ?? "Contact", attachment.phone ?? "Contact card") {
                open(attachment.phone.flatMap { URL(string: "tel:" + $0.filter { "+0123456789".contains($0) }) })
            }
        case "call":
            callRow
        case "poll":
            row("chart.bar.fill", attachment.poll?.question.nonBlank ?? "Poll", "Poll · vote in the Zalo app")
        default:
            // A photo or video whose file is gone.
            row("photo", "Not available any more", nil)
        }
    }

    private var fileDetails: String? {
        [attachment.size?.fileSizeText, attachment.fileExt?.uppercased()].compactMap { $0 }.joined(separator: " · ").nonBlank
    }

    private var callRow: some View {
        let call = attachment.call ?? .init()
        let icon = switch (call.missed, call.video) {
        case (true, _): "phone.down.fill"
        case (false, true): "video.fill"
        case (false, false): "phone.fill"
        }
        return row(
            icon, attachment.title ?? (call.video ? "Video call" : "Voice call"), attachment.duration.map { TimeText.duration($0) },
            tint: call.missed && !isMine ? .red : nil
        )
    }

    /// An icon with a title and details. A button if there is something to open.
    @ViewBuilder
    private func row(
        _ icon: String, _ title: String, _ details: String?, isBusy: Bool = false, tint: Color? = nil, action: (() -> Void)? = nil
    ) -> some View {
        let label = HStack(spacing: 10) {
            ZStack {
                if isBusy {
                    ProgressView().tint(isMine ? .white : .accentColor)
                } else {
                    Image(systemName: icon).font(.body.weight(.semibold)).accessibilityHidden(true)
                }
            }
            .foregroundStyle(tint ?? (isMine ? .white : .accentColor))
            .frame(width: 40, height: 40)
            .background(isMine ? Color.white.opacity(0.2) : (tint ?? .accentColor).opacity(0.14), in: .circle)
            VStack(alignment: .leading, spacing: 1) {
                Text(verbatim: title).font(.subheadline.weight(.semibold)).lineLimit(2)
                if let details { Text(verbatim: details).font(.footnote).opacity(0.75).lineLimit(1) }
            }
        }
        .multilineTextAlignment(.leading)
        .contentShape(.rect)
        if let action {
            Button(action: action) { label }.buttonStyle(.plain)
        } else {
            label
        }
    }

    private var linkCard: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let picture = attachment.pictureURL, attachment.thumb != nil {
                RemoteImage(url: picture, points: 260).frame(height: 140)
            }
            VStack(alignment: .leading, spacing: 4) {
                if let host = attachment.host {
                    Label { Text(verbatim: host) } icon: { Image(systemName: "link") }.font(.caption).opacity(0.75).lineLimit(1)
                }
                if let title = attachment.title?.nonBlank {
                    Text(verbatim: title).font(.subheadline.weight(.semibold)).lineLimit(3)
                }
                if let description = attachment.description?.nonBlank {
                    Text(verbatim: description).font(.footnote).opacity(0.85).lineLimit(6)
                }
                if let label = attachment.actionLabel?.nonBlank {
                    Text(verbatim: label)
                        .font(.footnote.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(isMine ? Color.white.opacity(0.2) : Color.accentColor.opacity(0.14), in: .capsule)
                        .foregroundStyle(isMine ? Color.white : Color.accentColor)
                        .padding(.top, 6)
                }
            }
            .padding(10)
        }
        .frame(maxWidth: 260, alignment: .leading)
        .background(isMine ? Color.white.opacity(0.18) : Color.primary.opacity(0.05), in: .rect(cornerRadius: 12))
        .clipShape(.rect(cornerRadius: 12))
        .contentShape(.rect)
        .onTapGesture { open(attachment.link) }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isLink)
    }

    private func open(_ url: URL?) {
        if let url { openURL(url) }
    }

    /// Downloads the file and shows it.
    private func download() {
        guard let url = attachment.mediaURL, !isOpening else { return }
        isOpening = true
        Task {
            let file = try? await MediaStore.shared.file(url, name: attachment.title?.nonBlank ?? "File")
            if let file { openFile(file) }
            failed = file == nil
            isOpening = false
        }
    }
}

private struct VoiceMessage: View {
    var attachment: Attachment
    private let player = VoicePlayer.shared

    var body: some View {
        let url = attachment.mediaURL
        let isCurrent = url != nil && player.url == url
        HStack(spacing: 10) {
            Button {
                if let url { player.toggle(url, duration: attachment.duration) }
            } label: {
                Image(systemName: isCurrent && player.isPlaying ? "pause.circle.fill" : "play.circle.fill")
                    .font(.system(size: 36))
                    .symbolRenderingMode(.hierarchical)
            }
            .buttonStyle(.plain)
            .foregroundStyle(.tint)
            .accessibilityLabel(isCurrent && player.isPlaying ? "Pause voice message" : "Play voice message")
            Waveform(seed: attachment.href ?? "", progress: isCurrent ? player.progress : 0)
                .frame(minWidth: 60, maxWidth: 120)
                .frame(height: 24)
            Text(verbatim: TimeText.duration(attachment.duration ?? 0, played: isCurrent ? player.progress : 0))
                .font(.caption.monospacedDigit())
                .opacity(0.75)
        }
    }
}

/// Bars that fill up while a voice message plays. Zalo sends no loudness, so their heights are only decoration.
private struct Waveform: View {
    var seed: String
    var progress: Double

    var body: some View {
        let bars = 26
        // The same message always looks the same.
        var state = seed.utf8.reduce(UInt32(7)) { $0 &* 31 &+ UInt32($1) }
        let heights = (0..<bars).map { _ in
            state = state &* 1_103_515_245 &+ 12_345
            return 0.25 + 0.75 * Double(state >> 16 & 0xFF) / 255
        }
        return HStack(spacing: 2) {
            ForEach(0..<bars, id: \.self) { bar in
                Capsule()
                    .opacity(Double(bar) < progress * Double(bars) ? 1 : 0.35)
                    .frame(maxHeight: 24 * heights[bar])
            }
        }
        .accessibilityHidden(true)
    }
}
