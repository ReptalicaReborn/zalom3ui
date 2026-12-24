import SwiftUI

/// One message with its bubble and reactions.
struct MessageRow: View {
    var message: ChatMessage
    var isFirst: Bool
    var isLast: Bool
    /// Groups: the sender's picture, known for friends.
    var senderPicture = ""
    var scroll: ChatScroll
    /// Scrolls to the message with this id.
    var jump: (String) -> Void

    @Environment(\.isOnlyMeasured) private var isOnlyMeasured
    private var isMine: Bool { message.isSelf }

    var body: some View {
        HStack(alignment: .bottom, spacing: 6) {
            if isMine {
                Spacer(minLength: 48)
            } else if message.threadKind == .group {
                Avatar(name: message.fromName, picture: senderPicture, ref: message.sender, size: 30).opacity(isLast ? 1 : 0)
            }
            VStack(alignment: isMine ? .trailing : .leading, spacing: 0) {
                Bubble(message: message, isFirst: isFirst, isLast: isLast, jump: jump)
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .named(ChatScroll.row)) } action: { frame in
                        if !isOnlyMeasured { scroll.bubbles[message.id] = frame }
                    }
                if !message.reactions.isEmpty {
                    Reactions(reactions: message.reactions)
                        .onGeometryChange(for: CGRect.self) { $0.frame(in: .named(ChatScroll.row)) } action: { frame in
                            if !isOnlyMeasured { scroll.reactions[message.id] = frame }
                        }
                        .padding(.horizontal, 10)
                        .padding(.top, -7)
                }
            }
            if !isMine { Spacer(minLength: 48) }
        }
        .padding(.top, isFirst ? 8 : 2)
    }
}

struct Bubble: View {
    var message: ChatMessage
    var isFirst: Bool
    var isLast: Bool
    var jump: (String) -> Void = { _ in }

    private var isMine: Bool { message.isSelf }
    private var fill: Color { isMine ? .outgoingBubble : .incomingBubble }
    private var senderName: String? {
        message.threadKind == .group && !isMine && isFirst ? message.fromName.nonBlank : nil
    }
    private var attachment: Attachment? { message.recalled ? nil : message.attachment }

    private var shape: some Shape { Self.shape(isMine: isMine, isFirst: isFirst, isLast: isLast) }

    static func shape(isMine: Bool, isFirst: Bool, isLast: Bool) -> some Shape {
        let (big, small): (CGFloat, CGFloat) = (19, 5)
        return UnevenRoundedRectangle(
            topLeadingRadius: isMine || isFirst ? big : small,
            bottomLeadingRadius: isMine || isLast ? big : small,
            bottomTrailingRadius: !isMine || isLast ? big : small,
            topTrailingRadius: !isMine || isFirst ? big : small,
            style: .continuous
        )
    }

    var body: some View {
        if let attachment, attachment.kind == "sticker" {
            VStack(alignment: isMine ? .trailing : .leading, spacing: 2) {
                sender
                Sticker(url: attachment.pictureURL)
                BubbleFooter(message: message, backdrop: .chatBackground).foregroundStyle(.secondary)
            }
        } else {
            content
                .foregroundStyle(isMine ? Color.white : Color.primary)
                .tint(isMine ? Color.white : Color.accentColor)
                .background(fill)
                .clipShape(shape)
        }
    }

    @ViewBuilder
    private var content: some View {
        if let attachment, attachment.isPicture {
            VStack(alignment: .leading, spacing: 0) {
                if senderName != nil || message.quote != nil {
                    VStack(alignment: .leading, spacing: 4) {
                        sender
                        quote
                    }
                    .padding(EdgeInsets(top: 8, leading: 12, bottom: 6, trailing: 12))
                }
                Picture(attachment: attachment)
                    .overlay(alignment: .bottomTrailing) {
                        if attachment.caption == nil {
                            BubbleFooter(message: message, backdrop: .black)
                                .foregroundStyle(.white)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(.black.opacity(0.5), in: .capsule)
                                .padding(8)
                        }
                    }
                if let caption = attachment.caption {
                    BubbleText(text: .linked(caption), message: message)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .bubbleFooter(message, backdrop: fill)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                }
            }
            .frame(maxWidth: 264)
        } else {
            BubbleColumn {
                sender
                quote
                if message.recalled {
                    recalled
                } else if let attachment, attachment.isShown {
                    AttachmentCard(attachment: attachment, isMine: isMine)
                    BubbleText(text: "", message: message)
                } else {
                    BubbleText(text: message.richText, message: message)
                }
            }
            .bubbleFooter(message, backdrop: fill)
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
        }
    }

    @ViewBuilder
    private var sender: some View {
        if let senderName {
            let tint = AvatarTint(message.sender)
            Text(verbatim: senderName)
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Color(light: tint.letter, dark: tint.background))
        }
    }

    @ViewBuilder
    private var quote: some View {
        if let quote = message.quote {
            Button { jump(quote.msgId) } label: {
                QuoteLines(name: quote.fromName, text: quote.text, color: isMine ? .white : .accentColor)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(isMine ? Color.white.opacity(0.18) : Color.primary.opacity(0.06), in: .rect(cornerRadius: 10))
            }
            .buttonStyle(.plain)
        }
    }

    /// A recalled message; what it said stays readable when it was kept.
    @ViewBuilder
    private var recalled: some View {
        let kept = message.recalledText?.nonBlank ?? message.recalledAttachment?.caption
        if let kept {
            Label("Recalled", systemImage: "arrow.uturn.backward").font(.caption2.italic()).opacity(0.75)
            BubbleText(text: .linked(kept), message: message).opacity(0.7)
        } else {
            BubbleText(text: "Message recalled", message: message).italic().opacity(0.75)
        }
    }
}

/// A column as wide as its widest view needs, which the views that can stretch then fill.
private struct BubbleColumn: Layout {
    var spacing: CGFloat = 4

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let offered = ProposedViewSize(width: proposal.width, height: nil)
        let width = subviews.map { min($0.sizeThatFits(.unspecified).width, $0.sizeThatFits(offered).width) }.max() ?? 0
        let heights = subviews.map { $0.sizeThatFits(ProposedViewSize(width: width, height: nil)).height }
        return CGSize(width: width, height: heights.reduce(0, +) + spacing * CGFloat(max(0, heights.count - 1)))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let offered = ProposedViewSize(width: bounds.width, height: nil)
        var y = bounds.minY
        for view in subviews {
            view.place(at: CGPoint(x: bounds.minX, y: y), proposal: offered)
            y += view.sizeThatFits(offered).height + spacing
        }
    }
}

/// Who a reply answers and what they said, beside a colored line.
struct QuoteLines: View {
    var name: String
    var text: String
    var color: Color

    var body: some View {
        HStack(spacing: 8) {
            Capsule().fill(color).frame(width: 3)
            VStack(alignment: .leading, spacing: 1) {
                Text(verbatim: name.nonBlank ?? "Message").font(.footnote.weight(.semibold)).foregroundStyle(color)
                Text(verbatim: text.collapsedSpaces).font(.footnote).opacity(0.8)
            }
            .lineLimit(1)
        }
        .fixedSize(horizontal: false, vertical: true)
    }
}

/// The reactions below a bubble: the emoji and how many there are.
private struct Reactions: View {
    var reactions: [Reaction]

    var body: some View {
        let count = reactions.reduce(0) { $0 + $1.count }
        HStack(spacing: 2) {
            Text(verbatim: reactions.sorted { $0.count > $1.count }.prefix(3).map(\.emoji).joined())
            if count > 1 {
                Text(verbatim: "\(count)").foregroundStyle(.secondary)
            }
        }
        .font(.caption)
        .padding(.horizontal, 7)
        .padding(.vertical, 3)
        .background(reactions.contains(where: \.mine) ? Color(light: 0xDCE6FF, dark: 0x24407F) : .incomingBubble, in: .capsule)
        .overlay { Capsule().strokeBorder(Color.chatBackground, lineWidth: 1.5) }
        .accessibilityElement()
        .accessibilityLabel(reactions.map { "\($0.emoji) \($0.count)" }.joined(separator: ", "))
    }
}

/// A message of mine that Zalo hasn't confirmed yet.
struct QueuedRow: View {
    var message: QueuedMessage
    var sendAgain: () -> Void
    var delete: () -> Void

    var body: some View {
        VStack(alignment: .trailing, spacing: 4) {
            VStack(alignment: .leading, spacing: 4) {
                if let quote = message.quote { QuoteLines(name: quote.fromName, text: quote.text, color: .white) }
                Text(verbatim: message.text)
            }
            .foregroundStyle(.white)
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(Color.outgoingBubble, in: .rect(cornerRadius: 19, style: .continuous))
            .opacity(isSent ? 1 : 0.6)
            if case .failed(let reason) = message.state {
                Menu {
                    Button("Send again", systemImage: "arrow.clockwise", action: sendAgain)
                    Button("Delete", systemImage: "trash", role: .destructive, action: delete)
                } label: {
                    Label("Not sent: \(reason)", systemImage: "exclamationmark.circle.fill")
                        .font(.caption)
                        .multilineTextAlignment(.trailing)
                }
                .tint(.red)
            } else {
                Text(note).font(.caption2).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .trailing)
        .padding(.leading, 48)
        .padding(.top, 8)
    }

    private var isSent: Bool {
        if case .sent = message.state { true } else { false }
    }

    private var note: LocalizedStringKey {
        switch message.state {
        case .waiting: "Waiting to be sent"
        case .sent: "Sent"
        case .sending, .failed: "Sending…"
        }
    }
}

/// Something to confirm before it happens to a message.
enum MessageAction: Identifiable {
    case recall(ChatMessage), delete(ChatMessage)

    var id: String {
        switch self {
        case .recall(let message): "recall \(message.id)"
        case .delete(let message): "delete \(message.id)"
        }
    }
}

/// The menu of a long press on a message.
@MainActor
func messageMenu(_ message: ChatMessage, chat: ChatModel, confirm: @escaping (MessageAction) -> Void) -> UIMenu {
    func item(_ title: String, _ icon: String, _ attributes: UIMenuElement.Attributes = [], action: @escaping () -> Void) -> UIAction {
        UIAction(title: title, image: UIImage(systemName: icon), attributes: attributes) { _ in action() }
    }
    var items: [UIMenuElement] = []
    if !message.recalled {
        let reactions = QuickReaction.allCases.map { reaction in
            let isMine = message.reactions.contains { $0.mine && $0.key == reaction.rawValue }
            return UIAction(title: reaction.rawValue, image: reaction.picture, state: isMine ? .on : .off) { _ in
                chat.react(reaction, to: message)
            }
        }
        items.append(UIMenu(options: [.displayInline, .displayAsPalette], children: reactions))
        items.append(item("Reply", "arrowshape.turn.up.left") { chat.quoting = message })
        if let text = message.copyText {
            items.append(item("Copy", "doc.on.doc") { UIPasteboard.general.string = text })
        }
        if message.isSelf {
            items.append(item("Recall for everyone", "arrow.uturn.backward", .destructive) { confirm(.recall(message)) })
        }
    }
    items.append(item("Delete for me", "trash", .destructive) { confirm(.delete(message)) })
    return UIMenu(children: items)
}

private extension QuickReaction {
    /// Menus only show pictures, so the emoji is drawn into one.
    var picture: UIImage {
        let text = emoji as NSString
        let font: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 24)]
        let size = text.size(withAttributes: font)
        return UIGraphicsImageRenderer(size: size)
            .image { _ in text.draw(at: .zero, withAttributes: font) }
            .withRenderingMode(.alwaysOriginal)
    }
}
