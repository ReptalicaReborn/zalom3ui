import SwiftUI

struct SettingsScreen: View {
    var app: AppModel
    var leaveSample: () -> Void

    @AppStorage(Appearance.key) private var appearance = Appearance.system
    @Environment(\.dismiss) private var dismiss
    @State private var asksToLogOut = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack(spacing: 14) {
                        Avatar(name: app.status?.ownName ?? "", picture: app.status?.ownAvatar ?? "", key: app.status?.ownId ?? "", size: 60)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(verbatim: app.status?.ownName ?? "").font(.title3.weight(.semibold))
                            Text(verbatim: connection).font(.subheadline).foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 4)
                }
                Section("Appearance") {
                    Picker("Appearance", selection: $appearance) {
                        ForEach(Appearance.allCases) { Text($0.label).tag($0) }
                    }
                    .pickerStyle(.segmented)
                    .labelsHidden()
                }
                Section("Privacy") {
                    toggle("Keep recalled messages", "When someone unsends a message, you can still read it. They won't know.", \.keepRecalled)
                    toggle("Send “seen”", "Off: open chats without telling people you read them.", \.readReceipts)
                    toggle("Send “typing…”", "Off: people won't see when you are writing.", \.sendTyping)
                }
                if !app.isSample {
                    Section {
                        ShareLink(item: AppFiles.log) { Label("Share diagnostic log", systemImage: "ladybug") }
                    } footer: {
                        Text("For finding problems. It has no message text.")
                    }
                }
                Section {
                    if app.isSample {
                        Button("Leave the sample chats") {
                            dismiss()
                            leaveSample()
                        }
                    } else {
                        Button("Log out of Zalo", role: .destructive) { asksToLogOut = true }
                    }
                } footer: {
                    Text("Zalỏ \(Bundle.main.shortVersion). Unofficial, not affiliated with Zalo.")
                }
            }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
            .alert("Log out?", isPresented: $asksToLogOut) {
                Button("Log out", role: .destructive) {
                    dismiss()
                    app.logout()
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("This removes the login and the chats saved on this phone. Zalo can't give older 1:1 messages back.")
            }
        }
        .preferredColorScheme(appearance.colorScheme)
    }

    private var connection: String {
        if app.isSample { return "Sample account" }
        return app.status?.state == .ready ? "Connected to Zalo" : "Not connected"
    }

    private func toggle(_ title: LocalizedStringKey, _ details: LocalizedStringKey, _ pref: WritableKeyPath<Prefs, Bool>) -> some View {
        let isOn = Binding {
            app.prefs[keyPath: pref]
        } set: { on in
            var prefs = app.prefs
            prefs[keyPath: pref] = on
            app.update(prefs)
        }
        return Toggle(isOn: isOn) {
            Text(title)
            Text(details)
        }
    }
}

private extension Bundle {
    var shortVersion: String { infoDictionary?["CFBundleShortVersionString"] as? String ?? "" }
}
