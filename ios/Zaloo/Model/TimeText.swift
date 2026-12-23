import Foundation

/// Times as the chat list and the chats show them. `clock` stands in for the current time, zone and language in tests.
struct TimeText {
    var now = Date()
    var calendar = Calendar.current
    var locale = Locale.current

    /// "14:05" today, "Mon" this week, "12/3/26" before that.
    func list(_ ms: Int) -> String {
        let date = Date(ms: ms)
        if calendar.isDate(date, inSameDayAs: now) { return clock(ms) }
        if now.timeIntervalSince(date) < 6 * Self.day { return date.formatted(style.weekday(.abbreviated)) }
        return date.formatted(style.day().month(.defaultDigits).year(.twoDigits))
    }

    /// "14:05"
    func clock(_ ms: Int) -> String {
        Date(ms: ms).formatted(style.hour().minute())
    }

    /// The line between two days: "Today", "Yesterday" or "Dec 3, 2026".
    func day(_ ms: Int) -> String {
        let date = Date(ms: ms)
        if calendar.isDate(date, inSameDayAs: now) { return "Today" }
        if isYesterday(date) { return "Yesterday" }
        return date.formatted(style.day().month(.abbreviated).year())
    }

    /// "Active now", "Active 5m ago", "Active yesterday" or "Active Dec 3". Zalo gives the time in seconds or in
    /// milliseconds.
    func presence(_ lastOnline: Int) -> String {
        let date = Date(ms: lastOnline < 100_000_000_000 ? lastOnline * 1000 : lastOnline)
        let age = max(0, now.timeIntervalSince(date))
        if age < 5 * Self.minute { return "Active now" }
        if age < Self.hour { return "Active \(Int(age / Self.minute))m ago" }
        if isYesterday(date) { return "Active yesterday" }
        if age < Self.day { return "Active \(Int(age / Self.hour))h ago" }
        if age < 7 * Self.day { return "Active \(Int(age / Self.day))d ago" }
        return "Active \(date.formatted(style.day().month(.abbreviated)))"
    }

    /// "4:05" for a voice message, video or call, without the part that was already `played` (0 to 1).
    static func duration(_ ms: Int, played: Double = 0) -> String {
        // The sender's app says how long it is: a huge number must not overflow.
        let seconds = Int((Double(ms) / 1000 * (1 - played)).rounded())
        return String(format: "%d:%02d", seconds / 60, seconds % 60)
    }

    private static let minute = 60.0
    private static let hour = 60 * minute
    private static let day = 24 * hour

    private var style: Date.FormatStyle {
        Date.FormatStyle(locale: locale, calendar: calendar, timeZone: calendar.timeZone)
    }

    private func isYesterday(_ date: Date) -> Bool {
        calendar.date(byAdding: .day, value: -1, to: now).map { calendar.isDate(date, inSameDayAs: $0) } ?? false
    }
}

extension Date {
    init(ms: Int) {
        self.init(timeIntervalSince1970: Double(ms) / 1000)
    }

    var ms: Int { Int(timeIntervalSince1970 * 1000) }
}
