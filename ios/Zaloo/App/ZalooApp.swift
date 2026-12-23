import AVFoundation
import SwiftUI

@main
struct ZalooApp: App {
    @State private var account = AppModel(core: RustCore(dataDirectory: AppFiles.data, logFile: AppFiles.log), outboxFile: AppFiles.outbox)

    init() {
        // TEMPORARY
        #if DEBUG && targetEnvironment(simulator) && arch(x86_64)
        Watchdog.start(writingTo: URL.applicationSupportDirectory.appending(path: "Zaloo/stuck.log"))
        #endif
        AVAudioSession.sharedInstance().playAlongside()
        AttributedString.getReadyToFindLinks()
    }

    var body: some Scene {
        WindowGroup {
            // The unit tests run inside the app and start their own cores.
            if ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] == nil {
                RootView(account: account)
            }
        }
    }
}

/// Shows the login or the chats, of the real account or of the sample.
struct RootView: View {
    var account: AppModel
    /// Set while the sample chats are being looked at.
    @State private var sample: AppModel?

    @AppStorage(Appearance.key) private var appearance = Appearance.system
    @Environment(\.scenePhase) private var scenePhase
    @State private var backgroundTime = BackgroundTime()

    var body: some View {
        let app = sample ?? account
        ZStack {
            switch app.screen {
            case .starting:
                Logo(size: 104)
            case .startFailed:
                ContentUnavailableView(
                    "Zalỏ couldn't start", systemImage: "exclamationmark.triangle",
                    description: Text("Close the app and open it again. If it keeps happening, free some space on this phone.")
                )
            case .login:
                LoginScreen(app: app) { sample = AppModel(core: SampleCore(), isSample: true) }
            case .chats:
                ChatListScreen(app: app) { sample = nil }
            }
        }
        .id(app.isSample)
        .animation(.default, value: app.screen)
        .overlay(alignment: .top) { NoticeView(app: app) }
        .onChange(of: appearance, initial: true) { appearance.apply() }
        .task(id: app.isSample) { await app.start() }
        .onChange(of: scenePhase) { _, phase in
            switch phase {
            case .active: backgroundTime.end(app)
            case .background: backgroundTime.begin(app)
            default: break
            }
        }
    }
}

/// Tells about a problem for a few seconds.
private struct NoticeView: View {
    var app: AppModel

    var body: some View {
        ZStack {
            if let notice = app.notice {
                Label { Text(verbatim: notice) } icon: { Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange) }
                    .font(.subheadline)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                    .background(.regularMaterial, in: .capsule)
                    .shadow(color: .black.opacity(0.12), radius: 12, y: 4)
                    .padding(.horizontal, 16)
                    .transition(.move(edge: .top).combined(with: .opacity))
                    .onTapGesture { app.notice = nil }
            }
        }
        .animation(.snappy, value: app.notice)
        .task(id: app.notice) {
            guard app.notice != nil else { return }
            try? await Task.sleep(for: .seconds(4))
            if !Task.isCancelled { app.notice = nil }
        }
    }
}
