import Foundation

// Plain words for the state of the connection. Follows the Android app (ui/ConnectionText.kt).

extension SessionStatus {
    /// Why the last login didn't work. Zalo's own words are kept ("Login was declined on the phone. Try again.").
    var loginProblem: String? {
        guard !isLoggedIn, let error = error?.nonBlank else { return nil }
        let problem = connectionProblem
        if problem != Self.connectionLost { return problem }
        return ["HTTP error", "IO error", "WebSocket error"].contains { error.hasPrefix($0) } ? "Can't reach Zalo" : error
    }

    private static let connectionLost = "Connection lost. Reconnecting…"

    /// What went wrong with the connection, without transport details such as close codes.
    var connectionProblem: String {
        let text = (error ?? "").lowercased()
        func mentions(_ words: String...) -> Bool { words.contains { text.contains($0) } }
        if mentions("opened somewhere else") {
            return "Zalo Web was opened somewhere else. Only one web session can listen at a time."
        }
        if mentions("no internet", "failed to lookup", "dns error", "network is unreachable", "no address associated",
                    "nodename nor servname", "temporary failure in name resolution") {
            return "No internet connection"
        }
        if mentions("timed out", "timeout", "can't reach", "cannot reach", "connection refused", "failed to connect") {
            return "Can't reach Zalo"
        }
        return Self.connectionLost
    }

    /// Why the login screen is back, when Zalo ended the session.
    var loggedOutNote: String? {
        switch loggedOutReason {
        case "elsewhere": "You were logged out from another device."
        case "expired": "Your session expired."
        default: nil
        }
    }
}
