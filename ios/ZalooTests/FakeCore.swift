import XCTest
@testable import Zaloo

/// A core that answers what a test tells it to and sends the events the test wants.
actor FakeCore: CoreTransport {
    struct Request: Equatable {
        var method: String
        var path: String
        var body: String

        init(_ method: String, _ path: String, _ body: String = "") {
            (self.method, self.path, self.body) = (method, path, body)
        }
    }

    typealias Handler = @Sendable (Request) async -> CoreResponse?

    private(set) var requests: [Request] = []
    private var handler: Handler
    private nonisolated let stream = AsyncStream<Data>.makeStream()

    init(_ handler: @escaping Handler = { _ in nil }) {
        self.handler = handler
    }

    func start() async -> Bool { true }
    nonisolated func events() -> AsyncStream<Data> { stream.stream }

    func request(_ method: String, _ path: String, body: Data?) async -> CoreResponse {
        let request = Request(method, path, body.map { String(decoding: $0, as: UTF8.self) } ?? "")
        requests.append(request)
        if let answer = await handler(request) { return answer }
        return .json(path == "/api/threads" ? "[]" : "{}")
    }

    /// The bodies of the messages sent so far.
    var sent: [String] {
        requests.filter { $0.method == "POST" && $0.path.hasSuffix("/messages") }.map(\.body)
    }

    nonisolated func emit(_ json: String) {
        stream.continuation.yield(Data(json.utf8))
    }

    nonisolated func emit(status: String) {
        emit(#"{"type":"status","status":{"state":"\#(status)"}}"#)
    }

    /// A message of mine coming back from Zalo.
    nonisolated func emitMine(_ text: String, id: String, to thread: String = "7") {
        emit(#"{"type":"message","message":{"id":"\#(id)","threadId":"\#(thread)","threadKind":"user","isSelf":true,"ts":\#(Date().ms),"text":"\#(text)"}}"#)
    }
}

extension CoreResponse {
    static func json(_ json: String, status: Int = 200) -> CoreResponse {
        CoreResponse(status: status, body: Data(json.utf8))
    }
}

@MainActor
extension XCTestCase {
    /// Waits until `condition` holds; fails after 30 seconds, because the Macs that run these tests can be very slow.
    func eventually(_ what: String, file: StaticString = #filePath, line: UInt = #line, _ condition: () async -> Bool) async {
        let deadline = Date().addingTimeInterval(30)
        while true {
            // Once more after the deadline: the test may have been kept waiting itself.
            let isLate = Date() >= deadline
            if await condition() { return }
            if isLate { break }
            try? await Task.sleep(for: .milliseconds(10))
        }
        XCTFail("Never happened: \(what)", file: file, line: line)
    }

    /// Runs `app` like the app's window does, until the test ends.
    func start(_ app: AppModel) {
        let task = Task { await app.start() }
        addTeardownBlock { task.cancel() }
    }
}
