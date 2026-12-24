import Foundation

/// An answer from the core: an HTTP status and a body (JSON, or plain text for some errors).
struct CoreResponse: Sendable {
    /// 0 when the call itself failed; the body then says why.
    var status: Int
    var body: Data
}

/// The REST requests and the event stream of the Zalo core. `RustCore` is the real one; `SampleCore` answers with
/// made-up chats, so the app can be looked at without an account.
protocol CoreTransport: AnyObject, Sendable {
    /// Starts the core; does nothing when it already runs. False when it couldn't start.
    func start() async -> Bool
    func request(_ method: String, _ path: String, body: Data?) async -> CoreResponse
    /// JSON events until the core stops or the reading task is cancelled. The first one is the session status.
    func events() -> AsyncStream<Data>
}
