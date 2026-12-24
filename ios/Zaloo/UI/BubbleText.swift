import SwiftUI

extension ChatMessage {
    /// The text with its links and @mentions marked.
    var richText: AttributedString {
        var rich = AttributedString.linked(bubbleText)
        for mention in mentions {
            guard let range = mention.range(in: bubbleText), let marked = Range(range, in: rich) else { continue }
            rich[marked].inlinePresentationIntent = .stronglyEmphasized
        }
        // A message this app can't draw at least says what came with it.
        if let attachment, let label = attachment.title?.nonBlank ?? attachment.href, !bubbleText.hasSuffix(label) {
            rich += AttributedString((bubbleText.isEmpty ? "" : "\n") + "📎 " + label)
        }
        return rich
    }
}

extension AttributedString {
    private static let linkDetector = try? NSDataDetector(types: NSTextCheckingResult.CheckingType.link.rawValue)

    /// The first search reads iOS' language files from disk. That happens now and in the background, or the first chat
    /// would have to wait for it while it opens.
    static func getReadyToFindLinks() {
        Task.detached(priority: .userInitiated) { _ = linked("Xem ảnh ở https://zalo.me nhé.") }
    }

    /// `text` with its web and mail addresses as links. Nothing else: a tap on a message shouldn't start other apps.
    static func linked(_ text: String) -> AttributedString {
        var rich = AttributedString(text)
        // Most messages have no link: don't search every "ok".
        guard text.contains(where: { $0 == "." || $0 == ":" }) else { return rich }
        for match in linkDetector?.matches(in: text, range: NSRange(text.startIndex..., in: text)) ?? [] {
            guard let url = match.url, ["http", "https", "mailto"].contains(url.scheme?.lowercased()),
                  let range = Range(match.range, in: text), let marked = Range(range, in: rich) else { continue }
            rich[marked].link = url
            rich[marked].underlineStyle = Text.LineStyle.single
        }
        return rich
    }
}

/// How far my message got: one circle when sent, two when delivered, two filled ones when seen.
struct DeliveryIcon: View {
    var message: ChatMessage
    /// The color behind the icon: the front circle covers the back one with it.
    var backdrop: Color

    var body: some View {
        if let label = message.statusLabel {
            let isSeen = label.hasPrefix("Seen")
            HStack(spacing: -4) {
                circle(isFilled: isSeen)
                if label != "Sent" {
                    circle(isFilled: isSeen).background { Circle().fill(backdrop).padding(-1) }
                }
            }
            .accessibilityElement()
            .accessibilityLabel(label)
        }
    }

    private func circle(isFilled: Bool) -> some View {
        Image(systemName: isFilled ? "checkmark.circle.fill" : "checkmark.circle")
    }
}

/// The time in the corner of a bubble, with the delivery icon on my messages.
struct BubbleFooter: View {
    var message: ChatMessage
    var backdrop: Color

    var body: some View {
        HStack(spacing: 4) {
            Text(verbatim: TimeText().clock(message.ts))
            DeliveryIcon(message: message, backdrop: backdrop)
        }
        .font(.caption2)
        .lineLimit(1)
        .fixedSize()
    }
}

/// Text that leaves room at its end for the footer, which `bubbleFooter` puts there: in the last line, or below it when
/// that line is full.
struct BubbleText: View {
    var text: AttributedString
    var message: ChatMessage

    var body: some View {
        (Text(text) + message.footerSpace)
            .accessibilityLabel(Text(text))
            .accessibilityHidden(text.characters.isEmpty)
    }
}

extension View {
    /// Puts the time and the delivery icon in the lower right corner.
    func bubbleFooter(_ message: ChatMessage, backdrop: Color) -> some View {
        overlay(alignment: .bottomTrailing) {
            BubbleFooter(message: message, backdrop: backdrop).opacity(0.75)
        }
    }
}

extension ChatMessage {
    /// Invisible text as wide as the footer, with the same icons in it. Only its start may go to the next line.
    var footerSpace: Text {
        let time = TimeText().clock(ts).replacingOccurrences(of: " ", with: "\u{A0}")
        var space = Text(verbatim: " \u{A0}" + time)
        if let label = statusLabel {
            for _ in 0..<(label == "Sent" ? 1 : 2) {
                space = space + Text(verbatim: "\u{2060}") + Text(Image(systemName: "checkmark.circle"))
            }
            space = space + Text(verbatim: "\u{2060}\u{A0}")
        }
        return space.font(.caption2).foregroundColor(.clear)
    }
}
