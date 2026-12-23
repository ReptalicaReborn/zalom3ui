import SwiftUI

/// A person's or group's picture, or the first letter of the name on a tint that stays the same everywhere. People are
/// round, groups are rounded squares.
struct Avatar: View {
    var name: String
    var picture = ""
    /// The id that picks the tint.
    var key: String
    var isGroup = false
    var size: CGFloat = 54

    var body: some View {
        let tint = AvatarTint(key: key)
        ZStack {
            Color(hex: tint.background)
            Text(verbatim: name.trimmingCharacters(in: .whitespaces).first.map { $0.uppercased() } ?? "?")
                .font(.system(size: size * 0.42, weight: .semibold, design: .rounded))
                .foregroundStyle(Color(hex: tint.letter))
            if let url = URL(media: picture) {
                RemoteImage(url: url, points: size)
            }
        }
        .frame(width: size, height: size)
        .clipShape(.rect(cornerRadius: isGroup ? size * 0.3 : size / 2, style: .continuous))
        .accessibilityHidden(true)
    }
}
