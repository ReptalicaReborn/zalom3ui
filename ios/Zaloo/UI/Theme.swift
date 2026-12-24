import SwiftUI

extension Color {
    /// 0xRRGGBB
    init(hex: UInt32) {
        self.init(
            .sRGB, red: Double(hex >> 16 & 0xFF) / 255, green: Double(hex >> 8 & 0xFF) / 255, blue: Double(hex & 0xFF) / 255
        )
    }

    /// One color in light mode, another in dark mode.
    init(light: UInt32, dark: UInt32) {
        self.init(uiColor: UIColor { UIColor(Color(hex: $0.userInterfaceStyle == .dark ? dark : light)) })
    }

    static let chatBackground = Color(light: 0xEEF2FB, dark: 0x11151E)
    static let outgoingBubble = Color(hex: 0x2C6BED)
    static let incomingBubble = Color(light: 0xFFFFFF, dark: 0x262930)
}

/// The Appearance setting.
enum Appearance: String, CaseIterable, Identifiable {
    case system, light, dark

    /// Where the setting is stored.
    static let key = "appearance"

    var id: String { rawValue }

    var label: LocalizedStringKey {
        switch self {
        case .system: "System"
        case .light: "Light"
        case .dark: "Dark"
        }
    }

    private var style: UIUserInterfaceStyle {
        switch self {
        case .system: .unspecified
        case .light: .light
        case .dark: .dark
        }
    }

    /// Changes the app's windows, with every sheet in them. (`preferredColorScheme` leaves an open sheet dark when the
    /// setting goes back to the system's.)
    @MainActor
    func apply() {
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            for window in scene.windows { window.overrideUserInterfaceStyle = style }
        }
    }
}

extension View {
    /// The one main button of a screen: glass on iOS 26, filled before that.
    @ViewBuilder
    func mainButtonStyle() -> some View {
        if #available(iOS 26, *) {
            buttonStyle(.glassProminent)
        } else {
            buttonStyle(.borderedProminent)
        }
    }

    @ViewBuilder
    func secondaryButtonStyle() -> some View {
        if #available(iOS 26, *) {
            buttonStyle(.glass)
        } else {
            buttonStyle(.bordered)
        }
    }

    /// For a round button above other things. Before iOS 26, they would show through it.
    @ViewBuilder
    func floating() -> some View {
        if #available(iOS 26, *) {
            self
        } else {
            background(.regularMaterial, in: .circle).shadow(color: .black.opacity(0.12), radius: 8, y: 3)
        }
    }

    /// Keeps `bar` below a scrolling view, which shows through behind it. `background` is for iOS before 26.
    @ViewBuilder
    func bottomBar(_ background: some ShapeStyle = .bar, @ViewBuilder _ bar: () -> some View) -> some View {
        if #available(iOS 26, *) {
            safeAreaBar(edge: .bottom, spacing: 0, content: bar)
        } else {
            safeAreaInset(edge: .bottom, spacing: 0) { bar().frame(maxWidth: .infinity).background(background) }
        }
    }

    /// The background of the message field.
    @ViewBuilder
    func fieldBackground() -> some View {
        let shape = RoundedRectangle(cornerRadius: 22, style: .continuous)
        if #available(iOS 26, *) {
            glassEffect(.regular.interactive(), in: shape)
        } else {
            background(Color(.secondarySystemBackground), in: shape)
        }
    }
}
