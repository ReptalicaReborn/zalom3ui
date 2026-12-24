import XCTest
@testable import Zaloo

final class TimeTextTests: XCTestCase {
    private let calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Ho_Chi_Minh")!
        return calendar
    }()

    private func ms(_ day: Int, _ hour: Int, _ minute: Int = 0, month: Int = 12, year: Int = 2026) -> Int {
        calendar.date(from: DateComponents(year: year, month: month, day: day, hour: hour, minute: minute))!.ms
    }

    /// Wednesday, December 23, 2026 at 09:30.
    private var text: TimeText {
        TimeText(now: Date(ms: ms(23, 9, 30)), calendar: calendar, locale: Locale(identifier: "en_GB"))
    }

    func testListTimes() {
        XCTAssertEqual(text.list(ms(23, 0, 5)), "00:05")
        XCTAssertEqual(text.list(ms(22, 23, 59)), "Tue")
        XCTAssertEqual(text.list(ms(18, 9)), "Fri")
        XCTAssertEqual(text.list(ms(12, 9)), "12/12/26")
    }

    func testDayLines() {
        XCTAssertEqual(text.day(ms(23, 1)), "Today")
        XCTAssertEqual(text.day(ms(22, 23)), "Yesterday")
        XCTAssertEqual(text.day(ms(3, 8)), "3 Dec 2026")
    }

    func testPresence() {
        XCTAssertEqual(text.presence(ms(23, 9, 27)), "Active now")
        XCTAssertEqual(text.presence(ms(23, 9, 10)), "Active 20m ago")
        XCTAssertEqual(text.presence(ms(23, 2)), "Active 7h ago")
        XCTAssertEqual(text.presence(ms(22, 23)), "Active yesterday")
        XCTAssertEqual(text.presence(ms(20, 9)), "Active 3d ago")
        XCTAssertEqual(text.presence(ms(1, 9)), "Active 1 Dec")
        XCTAssertEqual(text.presence(ms(23, 9, 10) / 1000), "Active 20m ago", "Zalo also sends seconds")
        XCTAssertEqual(text.presence(ms(23, 12)), "Active now", "The phone's clock can be behind")
    }

    func testDurations() {
        XCTAssertEqual(TimeText.duration(6_400), "0:06")
        XCTAssertEqual(TimeText.duration(245_000), "4:05")
        XCTAssertEqual(TimeText.duration(59_600), "1:00")
        XCTAssertEqual(TimeText.duration(60_000, played: 0.5), "0:30")
        XCTAssertEqual(TimeText.duration(60_000, played: 1), "0:00")
        XCTAssertFalse(TimeText.duration(.max).isEmpty, "Must not crash")
    }

    func testFileSizes() {
        XCTAssertEqual(512.fileSizeText, "512 B")
        XCTAssertEqual(20_480.fileSizeText, "20 KB")
        XCTAssertEqual(2_516_582.fileSizeText, "2.4 MB")
        XCTAssertEqual((3 << 30).fileSizeText, "3.0 GB")
    }
}
