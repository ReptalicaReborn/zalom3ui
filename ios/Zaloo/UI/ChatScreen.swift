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
        MessageList(app: app, chat: chat, rows: chat.rows, place: route.place) { confirming = $0 }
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
    var rows: [ChatRow]
    /// Where to scroll to first, when the chat was opened from a search.
    var place: ChatRoute.Place?
    var confirm: (MessageAction) -> Void

    /// The row at the bottom of the screen.
    @State private var bottomID: String?
    @State private var highlightedID: String?

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 0) {
                    if chat.hasOlder {
                        // Not before the user has scrolled: opening the chat must not load page after page.
                        ProgressView().padding().task(id: rows.first?.id) { if bottomID != nil { await chat.loadOlder() } }
                    }
                    ForEach(rows) { row in
                        view(for: row) { id in Task { await show(id, proxy) } }
                            .padding(.horizontal, 12)
                            .background(Color.accentColor.opacity(row.id == highlightedID ? 0.18 : 0))
                    }
                }
                .scrollTargetLayout()
                .padding(.vertical, 8)
            }
            .defaultScrollAnchor(.bottom)
            .scrollPosition(id: $bottomID, anchor: .bottom)
            .scrollDismissesKeyboard(.interactively)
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
                if !isAtBottom(of: rows.last?.id) { jumpToLatest }
            }
            .onChange(of: rows.last?.id) { oldLast, newLast in
                // Follows the conversation, unless the user is reading further up. The first page just appears.
                guard oldLast != nil else { return }
                var isMine = false
                if case .queued? = rows.last { isMine = true }
                if isMine || isAtBottom(of: oldLast) { withAnimation(.snappy) { bottomID = newLast } }
            }
            .onChange(of: bottomID) {
                // Loads the next page before the user gets there.
                guard chat.hasOlder, let index = rows.firstIndex(where: { $0.id == bottomID }), index < 20 else { return }
                Task { await chat.loadOlder() }
            }
            .task(id: chat.isLoading) {
                guard let place, !chat.isLoading, highlightedID == nil else { return }
                await show(place.id, ts: place.ts, proxy)
            }
        }
    }

    @ViewBuilder
    private func view(for row: ChatRow, jump: @escaping (String) -> Void) -> some View {
        switch row {
        case .day(let ts):
            Text(verbatim: TimeText().day(ts))
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity)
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
                .frame(maxWidth: .infinity)
                .padding(.vertical, 6)
        case .message(let message, let isFirst, let isLast):
            MessageRow(
                message: message, isFirst: isFirst, isLast: isLast, chat: chat,
                senderPicture: app.thread(message.sender)?.avatar ?? "", jump: jump, confirm: confirm
            )
        case .queued(let message):
            QueuedRow(message: message) { app.sendAgain(message) } delete: { app.outbox.remove(message.id) }
        case .typing(let name):
            TypingRow(name: name, showsName: chat.ref.kind == .group)
        }
    }

    private func isAtBottom(of last: String?) -> Bool {
        bottomID == nil || bottomID == last
    }

    private var jumpToLatest: some View {
        Button("Newest message", systemImage: "chevron.down") {
            withAnimation(.snappy) { bottomID = rows.last?.id }
        }
        .labelStyle(.iconOnly)
        .font(.body.weight(.semibold))
        .secondaryButtonStyle()
        .buttonBorderShape(.circle)
        .controlSize(.large)
        .padding(12)
    }

    /// Scrolls to a message and marks it for a moment.
    private func show(_ id: String, ts: Int = 0, _ proxy: ScrollViewProxy) async {
        guard await chat.load(backTo: id, ts: ts) else { return }
        withAnimation(.snappy) {
            proxy.scrollTo(id, anchor: .center)
            highlightedID = id
        }
        try? await Task.sleep(for: .seconds(1.5))
        withAnimation { highlightedID = nil }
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
