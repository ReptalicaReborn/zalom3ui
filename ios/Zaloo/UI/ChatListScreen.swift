import SwiftUI

/// The chat list, with search over chats, people and messages.
struct ChatListScreen: View {
    @Bindable var app: AppModel
    /// Goes back from the sample chats to the login.
    var leaveSample: () -> Void

    @State private var query = ""
    @State private var hits: [SearchHit] = []
    /// What `hits` were found for.
    @State private var searchedWords: String?
    @State private var showsSettings = false
    @State private var muting: ThreadSummary?

    var body: some View {
        NavigationStack(path: $app.path) {
            List {
                if let words {
                    results(for: words)
                } else {
                    ConnectionBanner(app: app, leaveSample: leaveSample)
                    ForEach(app.threads.filter { $0.lastMessage != nil }) { thread in
                        link(to: thread)
                    }
                }
            }
            .listStyle(.plain)
            .overlay {
                if query.isEmpty, app.threads.allSatisfy({ $0.lastMessage == nil }) {
                    ContentUnavailableView(
                        "No chats yet", systemImage: "bubble.left.and.bubble.right",
                        description: Text("New messages appear here. Search to write to a friend or a group.")
                    )
                }
            }
            .navigationTitle("Chats")
            .searchable(text: $query, prompt: "Chats, people and messages")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { showsSettings = true } label: { OwnAvatar(status: app.status, size: 32) }
                        .accessibilityLabel("Settings")
                }
            }
            .navigationDestination(for: ChatRoute.self) { ChatScreen(app: app, route: $0) }
        }
        .task(id: words) { await search() }
        .sheet(isPresented: $showsSettings) { SettingsScreen(app: app, leaveSample: leaveSample) }
        .confirmationDialog("Mute", isPresented: isMuting, titleVisibility: .visible, presenting: muting) { thread in
            ForEach(MuteOption.allCases) { option in
                Button(option.label) { app.mute(thread, option) }
            }
        }
    }

    private var isMuting: Binding<Bool> {
        Binding { muting != nil } set: { if !$0 { muting = nil } }
    }

    /// Not a NavigationLink: before iOS 26, its arrow can't be hidden.
    private func row(opening route: ChatRoute, @ViewBuilder label: () -> some View) -> some View {
        Button {
            // A second tap can come before the chat does.
            if app.path.last != route { app.path.append(route) }
        } label: {
            label().foregroundStyle(Color.primary)
        }
    }

    private func link(to thread: ThreadSummary) -> some View {
        row(opening: ChatRoute(ref: thread.ref)) { ThreadRow(thread: thread, typing: app.typing[thread.ref]) }
        .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))
        .alignmentGuide(.listRowSeparatorLeading) { _ in 66 }
        .swipeActions(edge: .leading) {
            Button(thread.unread > 0 ? "Read" : "Unread", systemImage: thread.unread > 0 ? "envelope.open" : "envelope.badge") {
                app.setUnread(thread, thread.unread == 0)
            }
            .tint(.accentColor)
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(thread.isMuted ? "Unmute" : "Mute", systemImage: thread.isMuted ? "bell" : "bell.slash") {
                if thread.isMuted { app.mute(thread, nil) } else { muting = thread }
            }
            .tint(.indigo)
            Button(thread.pinned ? "Unpin" : "Pin", systemImage: thread.pinned ? "pin.slash" : "pin") {
                app.setPinned(thread, !thread.pinned)
            }
            .tint(.orange)
        }
    }

    // MARK: Search

    private var words: String? { query.nonBlank?.trimmingCharacters(in: .whitespaces) }

    @ViewBuilder
    private func results(for words: String) -> some View {
        let folded = words.foldedForSearch
        let threads = app.threads.filter { $0.name.foldedForSearch.contains(folded) }
        if !threads.isEmpty {
            Section("Chats") {
                ForEach(threads) { link(to: $0) }
            }
        }
        if !hits.isEmpty {
            Section("Messages") {
                ForEach(hits) { hit in
                    row(opening: ChatRoute(ref: hit.ref, place: .init(id: hit.message.id, ts: hit.message.ts))) { HitRow(hit: hit) }
                }
            }
        }
        if threads.isEmpty, hits.isEmpty, searchedWords == words {
            ContentUnavailableView.search(text: words).listRowSeparator(.hidden)
        }
    }

    private func search() async {
        let words = self.words
        var found: [SearchHit] = []
        if let words {
            // Waits for a pause in typing.
            try? await Task.sleep(for: .milliseconds(250))
            guard !Task.isCancelled else { return }
            found = (try? await app.api.search(words)) ?? []
        }
        guard !Task.isCancelled else { return }
        (hits, searchedWords) = (found, words)
    }
}

private struct ThreadRow: View {
    var thread: ThreadSummary
    var typing: String?

    var body: some View {
        let isUnread = thread.unread > 0
        HStack(spacing: 12) {
            Avatar(name: thread.name, picture: thread.avatar, ref: thread.ref)
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 5) {
                    Text(verbatim: thread.name).font(.body.weight(isUnread ? .bold : .semibold)).lineLimit(1)
                    if thread.isOfficialAccount {
                        Image(systemName: "checkmark.seal.fill").font(.caption).foregroundStyle(.tint).accessibilityLabel("Official account")
                    }
                    if thread.isMuted {
                        Image(systemName: "bell.slash.fill").font(.caption2).foregroundStyle(.secondary).accessibilityLabel("Muted")
                    }
                    Spacer(minLength: 4)
                    if let message = thread.lastMessage {
                        DeliveryIcon(message: message, backdrop: Color(.systemBackground)).font(.caption).foregroundStyle(.secondary)
                        Text(verbatim: TimeText().list(message.ts))
                            .font(.subheadline)
                            .foregroundStyle(isUnread && !thread.isMuted ? AnyShapeStyle(.tint) : AnyShapeStyle(.secondary))
                            .fixedSize()
                    }
                }
                HStack(spacing: 6) {
                    if let typing {
                        Text(verbatim: thread.ref.typingText(typing)).foregroundStyle(.tint)
                    } else {
                        Text(verbatim: thread.lastMessage?.preview ?? "")
                            .foregroundStyle(isUnread ? AnyShapeStyle(.primary) : AnyShapeStyle(.secondary))
                            .italic(thread.lastMessage?.recalled == true)
                    }
                    Spacer(minLength: 4)
                    if thread.pinned {
                        Image(systemName: "pin.fill").font(.caption2).foregroundStyle(.secondary).accessibilityLabel("Pinned")
                    }
                    if isUnread { badge }
                }
                .font(.subheadline)
                .lineLimit(1)
            }
        }
    }

    private var badge: some View {
        HStack(spacing: 4) {
            if thread.lastMessage?.mentionsMe == true { pill("@") }
            pill(thread.unread > 99 ? "99+" : "\(thread.unread)")
        }
        .accessibilityElement()
        .accessibilityLabel(thread.unread == 1 ? "1 unread message" : "\(thread.unread) unread messages")
    }

    private func pill(_ text: String) -> some View {
        Text(verbatim: text)
            .font(.caption2.weight(.bold).monospacedDigit())
            .foregroundStyle(.white)
            .padding(.horizontal, 6)
            .frame(minWidth: 20, minHeight: 20)
            .background(thread.isMuted ? Color.secondary : Color.accentColor, in: .capsule)
    }
}

private struct HitRow: View {
    var hit: SearchHit

    var body: some View {
        HStack(spacing: 12) {
            Avatar(name: hit.threadName, picture: hit.threadAvatar, ref: hit.ref, size: 40)
            VStack(alignment: .leading, spacing: 2) {
                HStack {
                    Text(verbatim: hit.threadName).font(.subheadline.weight(.semibold)).lineLimit(1)
                    Spacer()
                    Text(verbatim: TimeText().list(hit.message.ts)).font(.caption).foregroundStyle(.secondary)
                }
                Text(verbatim: hit.message.preview).font(.subheadline).foregroundStyle(.secondary).lineLimit(2)
            }
        }
    }
}

/// Above the chats, when there is something to say about the connection.
private struct ConnectionBanner: View {
    var app: AppModel
    var leaveSample: () -> Void

    var body: some View {
        if app.isSample {
            banner("Sample chats. Nothing is sent.", icon: "theatermasks.fill", color: .accentColor, button: "Log in", action: leaveSample)
        } else if let status = app.status {
            if status.isResumingSavedSession {
                banner(status.retrying ? "Waiting for a connection…" : "Connecting…", icon: "arrow.triangle.2.circlepath", color: .secondary)
            } else if status.state == .disconnected {
                banner(status.connectionProblem, icon: "wifi.exclamationmark", color: .red, button: "Reconnect") { app.reconnect() }
            }
        }
    }

    private func banner(
        _ text: String, icon: String, color: Color, button: LocalizedStringKey? = nil, action: @escaping () -> Void = {}
    ) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon).foregroundStyle(color)
            Text(verbatim: text).font(.subheadline)
            Spacer(minLength: 8)
            if let button {
                Button(button, action: action).font(.subheadline.weight(.semibold)).buttonStyle(.borderless)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(color.opacity(0.1), in: .rect(cornerRadius: 14, style: .continuous))
        .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 8, trailing: 16))
        .listRowSeparator(.hidden)
    }
}
