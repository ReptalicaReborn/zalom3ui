import XCTest
@testable import Zaloo

/// The real Rust core, logged out: no account and no network needed.
final class RustCoreTests: XCTestCase {
    func testTheAppTalksToTheRustCore() async throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let core = RustCore(dataDirectory: folder.appendingPathComponent("data"), logFile: folder.appendingPathComponent("core.log"))
        let api = ZaloAPI(core: core)

        let notRunning = await core.request("GET", "/api/status", body: nil)
        XCTAssertEqual(notRunning.status, 0)
        let started = await core.start()
        XCTAssertTrue(started)

        let status = try await api.status()
        XCTAssertEqual(status.state, .loggedOut)
        let threads = try await api.threads()
        XCTAssertEqual(threads, [])
        let prefs = try await api.update(Prefs(keepRecalled: true, readReceipts: false, sendTyping: true))
        XCTAssertEqual(prefs, Prefs(keepRecalled: true, readReceipts: false, sendTyping: true))
        let hits = try await api.search("Đức & bạn? 100%")
        XCTAssertEqual(hits, [])

        do {
            _ = try await api.send("Chào bạn", to: ThreadRef(kind: .user, id: "123"))
            XCTFail("Sending while logged out must fail")
        } catch let error as ZaloError {
            XCTAssertEqual(error.status, 409)
        }

        var events = core.events().makeAsyncIterator()
        let first = await events.next()
        let event = try JSONDecoder().decode(CoreEvent.self, from: XCTUnwrap(first))
        XCTAssertEqual(event, .status(status))

        await core.stop()
        let last = await events.next()
        XCTAssertNil(last, "The event stream ends when the core stops")
        XCTAssertTrue(FileManager.default.fileExists(atPath: core.logFile.path))
    }
}
