import Foundation

/// The Rust core running in this process (rust/zalo-ios, declared in zalo_ios.h). Its functions block, so every call
/// runs on a background thread.
final class RustCore: CoreTransport {
    let dataDirectory: URL
    let logFile: URL
    private let queue = DispatchQueue(label: "zalo.core", qos: .userInitiated, attributes: .concurrent)

    init(dataDirectory: URL, logFile: URL) {
        self.dataDirectory = dataDirectory
        self.logFile = logFile
    }

    func start() async -> Bool {
        let (data, log) = (dataDirectory.path, logFile.path)
        return await run { zalo_core_start(data, log) == 0 }
    }

    /// Stops the core and saves everything. The app never needs this (iOS just ends the process); tests do.
    func stop() async {
        await run { zalo_core_stop() }
    }

    func request(_ method: String, _ path: String, body: Data?) async -> CoreResponse {
        await run {
            var out = ZaloBytes()
            let status = (body ?? Data()).withUnsafeBytes { bytes in
                zalo_core_request(method, path, bytes.bindMemory(to: UInt8.self).baseAddress, bytes.count, &out)
            }
            return CoreResponse(status: Int(status), body: Self.take(out))
        }
    }

    func events() -> AsyncStream<Data> {
        AsyncStream { continuation in
            let handle = zalo_events_open()
            guard handle > 0 else {
                continuation.finish()
                return
            }
            // Closing the subscription wakes the waiting thread below, which then ends.
            continuation.onTermination = { _ in zalo_events_close(handle) }
            let thread = Thread {
                while true {
                    var out = ZaloBytes()
                    switch zalo_events_next(handle, 60_000, &out) {
                    case 1:
                        continuation.yield(Self.take(out))
                    case 0:
                        continue
                    default:
                        continuation.finish()
                        return
                    }
                }
            }
            thread.name = "zalo.events"
            thread.start()
        }
    }

    private func run<T: Sendable>(_ work: @escaping @Sendable () -> T) async -> T {
        await withCheckedContinuation { continuation in
            queue.async { continuation.resume(returning: work()) }
        }
    }

    /// Copies the core's bytes and gives them back to it.
    private static func take(_ bytes: ZaloBytes) -> Data {
        defer { zalo_bytes_free(bytes) }
        guard let pointer = bytes.ptr else { return Data() }
        return Data(bytes: pointer, count: bytes.len)
    }
}
