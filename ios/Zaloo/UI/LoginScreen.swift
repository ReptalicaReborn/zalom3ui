import SwiftUI

/// Logging in with a QR code, like Zalo on a computer.
struct LoginScreen: View {
    var app: AppModel
    var showSample: () -> Void

    @State private var showsHelp = false

    var body: some View {
        let code = app.status?.qrImage.flatMap(Self.picture)
        ViewThatFits(in: .vertical) {
            page(code)
            ScrollView { page(code) }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background {
            LinearGradient(colors: [Color.accentColor.opacity(0.16), .clear], startPoint: .top, endPoint: .center).ignoresSafeArea()
        }
        .bottomBar(.background) { buttons(code).padding(.horizontal, 24).padding(.vertical, 12).frame(maxWidth: 480) }
        .sheet(isPresented: $showsHelp) { LoginHelp() }
    }

    private func page(_ code: UIImage?) -> some View {
        VStack(spacing: 16) {
            if let note = app.status?.loggedOutNote {
                Label(note, systemImage: "info.circle.fill")
                    .font(.subheadline)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(Color.accentColor.opacity(0.12), in: .capsule)
            }
            if let code {
                scan(code)
            } else if app.status?.state == .loggingIn {
                ProgressView().controlSize(.large)
                Text(app.status?.retrying == true ? "Waiting for a connection…" : "Logging in…").font(.headline)
            } else {
                Logo(size: 104).padding(.bottom, 12)
                Text("Chat with Zalo, your way").font(.largeTitle.bold())
                Text("Log in like Zalo on a computer: get a QR code here and confirm it in the Zalo app.")
                    .foregroundStyle(.secondary)
            }
            if let problem = app.status?.loginProblem {
                Label(problem, systemImage: "exclamationmark.triangle.fill")
                    .font(.subheadline)
                    .foregroundStyle(.red)
                    .accessibilityIdentifier("login-problem")
            }
        }
        .multilineTextAlignment(.center)
        .padding(.horizontal, 32)
        .padding(.vertical, 24)
        .frame(maxWidth: 520)
    }

    @ViewBuilder
    private func scan(_ code: UIImage) -> some View {
        Text("Scan to log in").font(.largeTitle.bold())
        if let name = app.status?.scannedBy {
            Text("Scanned by \(name). Tap “Log in” on the phone to finish.").font(.headline)
        } else {
            Text("Scan this code live with the QR scanner in the Zalo app (the QR icon next to search). Zalo doesn't accept a saved picture of it.")
                .foregroundStyle(.secondary)
        }
        Image(uiImage: code)
            .resizable()
            .frame(width: 270, height: 270)
            .opacity(app.status?.scannedBy == nil ? 1 : 0.15)
            .overlay {
                if app.status?.scannedBy != nil {
                    Image(systemName: "checkmark.circle.fill").font(.system(size: 72)).foregroundStyle(.green)
                }
            }
            .clipShape(.rect(cornerRadius: 28, style: .continuous))
            .shadow(color: .black.opacity(0.08), radius: 20, y: 8)
            .padding(.top, 8)
            .accessibilityElement()
            .accessibilityLabel("Login QR code")
            .accessibilityIdentifier("login-code")
            // The screen must not go dark while another phone looks for the code.
            .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
            .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
        Text("Zalo is on this phone? You can't scan your own screen: send the code to another screen, open it there and scan it with Zalo here.")
            .font(.footnote)
            .foregroundStyle(.secondary)
    }

    @ViewBuilder
    private func buttons(_ code: UIImage?) -> some View {
        VStack(spacing: 12) {
            if let code {
                let picture = Image(uiImage: code)
                ShareLink(item: picture, preview: SharePreview("Zalo login code", image: picture)) {
                    wide("Send to another screen", icon: "square.and.arrow.up")
                }
                .mainButtonStyle()
            } else if app.status?.state == .loggingIn {
                if app.status?.resuming == true {
                    Button { app.login() } label: { wide("Use a QR code instead", icon: "qrcode") }.secondaryButtonStyle()
                }
                if app.status?.retrying == true {
                    Button { app.retry() } label: { wide("Retry now", icon: "arrow.clockwise") }.mainButtonStyle()
                }
            } else {
                Button { app.login() } label: { wide("Get QR code", icon: "qrcode") }.mainButtonStyle()
            }
            Button(action: showSample) { wide("Look around with sample chats", icon: "theatermasks") }.secondaryButtonStyle()
            Button("How does this work?") { showsHelp = true }.font(.subheadline).padding(.top, 2)
        }
        .controlSize(.large)
    }

    private func wide(_ title: LocalizedStringKey, icon: String) -> some View {
        Label(title, systemImage: icon).font(.headline).frame(maxWidth: .infinity)
    }

    /// The QR code from its data URL, with the white border that scanners need: Zalo's picture has none.
    private static func picture(_ dataURL: String) -> UIImage? {
        guard let data = dataURL.split(separator: ",").last.flatMap({ Data(base64Encoded: String($0)) }),
              let code = UIImage(data: data) else { return nil }
        let frame = CGRect(x: 0, y: 0, width: 840, height: 840)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(bounds: frame, format: format).image { context in
            UIColor.white.setFill()
            context.fill(frame)
            // Sharp squares, no smoothing.
            context.cgContext.interpolationQuality = .none
            code.draw(in: frame.insetBy(dx: 80, dy: 80))
        }
    }
}

/// The app's icon.
struct Logo: View {
    var size: CGFloat

    var body: some View {
        Image(.logo).resizable().frame(width: size, height: size).accessibilityHidden(true)
    }
}

private struct LoginHelp: View {
    @Environment(\.dismiss) private var dismiss

    private let steps: [LocalizedStringKey] = [
        "Tap “Get QR code”.",
        "**Zalo is on another phone:** scan the code on this screen with that phone's Zalo QR scanner (the QR icon next to search).",
        "**Zalo is on this phone:** Zalo can't scan a saved picture, only a live code. Tap “Send to another screen”, open the code on a computer or another phone, and scan it with Zalo on this one.",
        "Confirm the login in Zalo, then come back here. Only one web session can be active, so this logs out Zalo Web elsewhere.",
    ]

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(steps.indices, id: \.self) { index in
                        Label { Text(steps[index]) } icon: { Image(systemName: "\(index + 1).circle.fill") }
                    }
                }
                Section {
                    Text("Zalỏ is unofficial and not affiliated with Zalo. Using it is against Zalo's terms, and Zalo may lock accounts that use it. Use a second account if you can.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("How to log in")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }
}
