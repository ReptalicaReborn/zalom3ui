/// A letter avatar's colors, as 0xRRGGBB: a soft tint behind a strong letter of the same hue. A chat has the same colors
/// as in the Android app (ui/Theme.kt).
struct AvatarTint: Equatable {
    var background: UInt32
    var letter: UInt32

    init(_ ref: ThreadRef) {
        self.init(key: "\(ref.kind.rawValue):\(ref.id)")
    }

    init(key: String) {
        // Java's String.hashCode, which the Android app picks the color with.
        let hash = key.utf16.reduce(Int32(0)) { $0 &* 31 &+ Int32($1) }
        let count = Int32(Self.palette.count)
        (background, letter) = Self.palette[Int((hash % count + count) % count)]
    }

    private static let palette: [(UInt32, UInt32)] = [
        (0xDCE5FD, 0x1F4FD1), // blue
        (0xD6ECF6, 0x0B6A96), // sky
        (0xCFEDE6, 0x0B6F5C), // teal
        (0xD9EDD3, 0x2E7A1E), // green
        (0xECEBCB, 0x6B6512), // olive
        (0xFCEBC8, 0x8A5A00), // amber
        (0xFDDFD0, 0xB24A12), // orange
        (0xFBD9DA, 0xB3261E), // red
        (0xF9D9EA, 0xA8216E), // pink
        (0xEBDDFB, 0x6D3CC4), // purple
        (0xE0E0F8, 0x4A4AB8), // indigo
        (0xDEE1E6, 0x4B5563), // slate
    ]
}
