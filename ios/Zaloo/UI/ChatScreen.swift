import SwiftUI

/// A conversation.
struct ChatScreen: View {
    var app: AppModel
    var route: ChatRoute

    @State private var chat: ChatModel
    @State private var confirming: MessageAction?

    init(app: AppModel, route: ChatRoute) {
        self.app = app
        self.route = route
        _chat = State(initialValue: ChatModel(ref: route.ref, app: app))
    }

    var body: some View {
        let name = app.thread(chat.ref)?.name.nonBlank ?? "Chat"
        MessageList(app: app, chat: chat, place: route.place) { confirming = $0 }
            .background(Color.chatBackground)
            .bottomBar { Composer(chat: chat) }
            .navigationTitle(Text(verbatim: name))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .principal) { ChatHeader(app: app, chat: chat, name: name) }
            }
            .task {
                app.openChat = chat
                await chat.open()
            }
            .onDisappear {
                if app.openChat === chat { app.openChat = nil }
                VoicePlayer.shared.stop()
            }
            .alert(item: $confirming) { action in
                switch action {
                case .recall(let message):
                    Alert(
                        title: Text("Recall this message?"), message: Text("It disappears for everyone in this chat."),
                        primaryButton: .destructive(Text("Recall")) { chat.recall(message) }, secondaryButton: .cancel()
                    )
                case .delete(let message):
                    Alert(
                        title: Text("Delete this message?"), message: Text("It disappears only for you."),
                        primaryButton: .destructive(Text("Delete")) { chat.delete(message) }, secondaryButton: .cancel()
                    )
                }
            }
    }
}

/// The name with what is going on below it: the connection, someone typing, or when they were last here.
private struct ChatHeader: View {
    var app: AppModel
    var chat: ChatModel
    var name: String

    var body: some View {
        let thread = app.thread(chat.ref)
        HStack(spacing: 8) {
            Avatar(name: name, picture: thread?.avatar ?? "", ref: chat.ref, size: 34)
            VStack(alignment: .leading, spacing: 0) {
                Text(verbatim: name).font(.headline).lineLimit(1)
                if let line {
                    Text(verbatim: line)
                        .font(.caption)
                        .foregroundStyle(app.typing[chat.ref] == nil ? AnyShapeStyle(.secondary) : AnyShapeStyle(.tint))
                        .lineLimit(1)
                }
            }
        }
        .accessibilityElement(children: .combine)
    }

    private var line: String? {
        if let status = app.status, status.isResumingSavedSession { return "Connecting…" }
        if app.status?.state == .disconnected { return "Not connected" }
        if let typing = app.typing[chat.ref] { return chat.ref.typingText(typing) }
        return chat.subtitle
    }
}

private struct MessageList: View {
    var app: AppModel
    var chat: ChatModel
    /// Where to scroll to first, when the chat was opened from a search.
    var place: ChatRoute.Place?
    var confirm: (MessageAction) -> Void

    @State private var scroll = ChatScroll()
    @State private var wentToPlace = false

    var body: some View {
        let rows = chat.rows
        GeometryReader { screen in
            let covered = screen.safeAreaInsets
            MessageTable(
                rows: rows, hasOlder: chat.hasOlder, covered: covered, scroll: scroll, target: scroll.target,
                loadOlder: { Task { await chat.loadOlder() } }, menu: { messageMenu($0, chat: chat, confirm: confirm) }
            ) { row in
                ChatRowView(row: row, app: app, chat: chat, scroll: scroll) { id in Task { await show(id) } }
            }
            // The messages fade out at the bars, which stay readable that way.
            .overlay(alignment: .top) { fade(from: covered.top, to: covered.top + 16, .top, .bottom) }
            .overlay(alignment: .bottom) { fade(from: covered.bottom * 0.6, to: covered.bottom, .bottom, .top) }
            .ignoresSafeArea(edges: .vertical)
        }
        .toolbarBackground(.hidden, for: .navigationBar)
        .overlay {
            if rows.isEmpty {
                if chat.isLoading {
                    ProgressView()
                } else {
                    ContentUnavailableView("No messages yet", systemImage: "bubble.left.and.bubble.right")
                }
            }
        }
        .overlay(alignment: .bottomTrailing) {
            if !scroll.isAtNewest {
                Button("Newest message", systemImage: "chevron.down") { scroll.target = .newest }
                    .labelStyle(.iconOnly)
                    .font(.body.weight(.semibold))
                    .secondaryButtonStyle()
                    .buttonBorderShape(.circle)
                    .controlSize(.large)
                    .floating()
                    .padding(12)
            }
        }
        .task(id: chat.isLoading) {
            guard let place, !chat.isLoading, !wentToPlace else { return }
            wentToPlace = true
            await show(place.id, ts: place.ts)
        }
    }

    /// Hides what is up to `start` points from an edge, then less and less of it up to `end`.
    private func fade(from start: CGFloat, to end: CGFloat, _ edge: UnitPoint, _ opposite: UnitPoint) -> some View {
        LinearGradient(
            stops: [
                .init(color: .chatBackground, location: start / max(end, 1)), .init(color: .chatBackground.opacity(0), location: 1),
            ],
            startPoint: edge, endPoint: opposite
        )
        .frame(height: end)
        .allowsHitTesting(false)
    }

    /// Scrolls to a message and marks it for a moment.
    private func show(_ id: String, ts: Int = 0) async {
        guard await chat.load(backTo: id, ts: ts) else { return }
        scroll.target = .message(id)
        scroll.highlightedID = id
        try? await Task.sleep(for: .seconds(1.5))
        if scroll.highlightedID == id { scroll.highlightedID = nil }
    }
}

/// One row of a conversation.
struct ChatRowView: View {
    var row: ChatRow
    var app: AppModel
    var chat: ChatModel
    var scroll: ChatScroll
    /// Scrolls to the message with this id.
    var jump: (String) -> Void

    var body: some View {
        let isHighlighted = scroll.highlightedID == row.id
        content
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 12)
            .background(Color.accentColor.opacity(isHighlighted ? 0.18 : 0))
            .animation(.easeInOut(duration: 0.3), value: isHighlighted)
            .coordinateSpace(.named(ChatScroll.row))
    }

    @ViewBuilder
    private var content: some View {
        switch row {
        case .day(let ts):
            Text(verbatim: TimeText().day(ts))
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.secondary)
                .padding(.top, 16)
                .padding(.bottom, 4)
        case .newMessages:
            HStack(spacing: 10) {
                VStack { Divider().overlay(Color.accentColor) }
                Text("New messages").font(.caption.weight(.semibold)).foregroundStyle(.tint).fixedSize()
                VStack { Divider().overlay(Color.accentColor) }
            }
            .padding(.top, 14)
            .padding(.bottom, 4)
        case .system(let message, let label):
            Text(verbatim: "\(label) · \(TimeText().clock(message.ts))")
                .font(.caption)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 12)
                .padding(.vertical, 5)
                .background(Color.primary.opacity(0.05), in: .capsule)
                .padding(.vertical, 6)
        case .message(let message, let isFirst, let isLast):
            MessageRow(
                message: message, isFirst: isFirst, isLast: isLast, senderPicture: app.thread(message.sender)?.avatar ?? "",
                scroll: scroll, jump: jump
            )
        case .queued(let message):
            QueuedRow(message: message) { app.sendAgain(message) } delete: { app.outbox.remove(message.id) }
        case .typing(let name):
            TypingRow(name: name, showsName: chat.ref.kind == .group)
        }
    }
}

/// Three dots that take turns while someone is typing.
private struct TypingRow: View {
    var name: String
    var showsName: Bool

    var body: some View {
        HStack(spacing: 8) {
            PhaseAnimator([0, 1, 2]) { active in
                HStack(spacing: 4) {
                    ForEach(0..<3, id: \.self) { dot in
                        Circle().frame(width: 7, height: 7).opacity(dot == active ? 1 : 0.35)
                    }
                }
            } animation: { _ in
                .easeInOut(duration: 0.35)
            }
            .foregroundStyle(.secondary)
            .padding(.horizontal, 14)
            .padding(.vertical, 13)
            .background(Color.incomingBubble, in: .rect(cornerRadius: 19, style: .continuous))
            if showsName { Text(verbatim: name).font(.caption).foregroundStyle(.secondary) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.top, 8)
        .accessibilityElement()
        .accessibilityLabel("\(name) is typing")
    }
}

/// The message field, with the message being replied to above it.
private struct Composer: View {
    @Bindable var chat: ChatModel
    @FocusState private var isWriting: Bool

    var body: some View {
        let isEmpty = chat.draft.nonBlank == nil
        VStack(spacing: 8) {
            if let quoting = chat.quoting {
                HStack {
                    QuoteLines(name: quoting.isSelf ? "You" : quoting.fromName, text: quoting.preview, color: .accentColor)
                    Spacer(minLength: 8)
                    Button("Cancel reply", systemImage: "xmark.circle.fill") { chat.quoting = nil }
                        .labelStyle(.iconOnly)
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .fieldBackground()
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
            HStack(alignment: .bottom, spacing: 8) {
                TextField("Message", text: $chat.draft, axis: .vertical)
                    .lineLimit(1...6)
                    .focused($isWriting)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 11)
                    .fieldBackground()
                    .accessibilityIdentifier("message-field")
                if !isEmpty {
                    Button("Send", systemImage: "arrow.up") { chat.send() }
                        .labelStyle(.iconOnly)
                        .font(.body.weight(.bold))
                        .mainButtonStyle()
                        .buttonBorderShape(.circle)
                        .controlSize(.large)
                        .transition(.scale.combined(with: .opacity))
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .animation(.snappy(duration: 0.2), value: isEmpty)
        .animation(.snappy(duration: 0.2), value: chat.quoting?.id)
        .onChange(of: chat.draft) { if !chat.draft.isEmpty { chat.userIsTyping() } }
        .onChange(of: chat.quoting?.id) { if chat.quoting != nil { isWriting = true } }
    }
}
