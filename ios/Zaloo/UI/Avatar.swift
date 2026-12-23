import SwiftUI

/// A person's or group's picture, or the first letter of the name on a tint that stays the same everywhere. People are
/// round, groups are rounded squares.
struct Avatar: View {
    var name: String
    var picture = ""
    var ref: ThreadRef
    var size: CGFloat = 54

    var body: some View {
        let tint = AvatarTint(ref)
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
        .clipShape(.rect(cornerRadius: ref.kind == .group ? size * 0.3 : size / 2, style: .continuous))
        .accessibilityHidden(true)
    }
}

/// My own picture.
struct OwnAvatar: View {
    var status: SessionStatus?
    var size: CGFloat

    var body: some View {
        Avatar(
            name: status?.ownName ?? "", picture: status?.ownAvatar ?? "", ref: ThreadRef(kind: .user, id: status?.ownId ?? ""),
            size: size
        )
    }
}
