package com.zalom3ui.app.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayOutputStream
import java.net.URI

/** Parsed deep-link pairing request from a Zalỏ Windows Relay QR code (`zalom3ui://connect?url=...&token=...`). */
data class RelayPairingRequest(
    val serverUrl: String,
    val token: String,
)

private const val RELAY_PAIRING_SCHEME = "zalom3ui"
private const val RELAY_PAIRING_HOST = "connect"

/**
 * Parses and validates a Zalỏ Relay pairing deep-link URI.
 *
 * Accepts `zalom3ui://connect?url=<encoded_url>&token=<encoded_token>` (case-insensitive scheme and host),
 * requiring an `http://` or `https://` server URL with a valid host and a non-blank token without control characters.
 * Returns `null` for any non-matching, malformed, or unsafe URI.
 */
fun parseRelayPairingUri(rawUri: String?): RelayPairingRequest? {
    val trimmed = rawUri?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    if (!uri.scheme.equals(RELAY_PAIRING_SCHEME, ignoreCase = true)) return null
    if (!uri.host.equals(RELAY_PAIRING_HOST, ignoreCase = true)) return null
    if (uri.port != -1 || uri.rawUserInfo != null) return null
    if (!uri.rawPath.isNullOrEmpty() && uri.rawPath != "/") return null

    val rawQuery = uri.rawQuery ?: return null
    val params = parseQueryParams(rawQuery) ?: return null

    val rawUrlParam = params["url"] ?: return null
    if (hasControlChars(rawUrlParam)) return null
    val rawUrl = rawUrlParam.trim()
    if (rawUrl.isEmpty()) return null
    if (!rawUrl.startsWith("http://", ignoreCase = true) && !rawUrl.startsWith("https://", ignoreCase = true)) {
        return null
    }
    val parsedUrl = rawUrl.toHttpUrlOrNull() ?: return null
    if (parsedUrl.scheme != "http" && parsedUrl.scheme != "https") return null
    if (parsedUrl.host.isBlank()) return null
    if (parsedUrl.username.isNotEmpty() || parsedUrl.password.isNotEmpty()) return null
    if (parsedUrl.query != null || parsedUrl.fragment != null) return null
    val normalized = ApiClient.normalizeServerUrl(parsedUrl.toString()) ?: return null

    val rawTokenParam = params["token"] ?: return null
    if (hasControlChars(rawTokenParam)) return null
    val token = rawTokenParam.trim()
    if (token.isEmpty()) return null

    return RelayPairingRequest(
        serverUrl = normalized.toString().trimEnd('/'),
        token = token,
    )
}

private fun parseQueryParams(rawQuery: String): Map<String, String>? {
    if (rawQuery.isBlank()) return null
    val params = LinkedHashMap<String, String>()
    for (part in rawQuery.split('&')) {
        val eq = part.indexOf('=')
        if (eq <= 0) return null
        val key = percentDecode(part.substring(0, eq)) ?: return null
        val value = percentDecode(part.substring(eq + 1)) ?: return null
        if (key.isEmpty() || params.containsKey(key)) return null
        params[key] = value
    }
    return params
}

/** RFC 3986 percent-decoding (UTF-8). Unlike `URLDecoder`, preserves literal `+` in tokens and rejects invalid `%` escapes. */
private fun percentDecode(input: String): String? {
    if ('%' !in input) return input
    val out = ByteArrayOutputStream(input.length)
    var i = 0
    while (i < input.length) {
        if (input[i] == '%') {
            if (i + 2 >= input.length) return null
            val hi = Character.digit(input[i + 1], 16)
            val lo = Character.digit(input[i + 2], 16)
            if (hi < 0 || lo < 0) return null
            out.write((hi shl 4) or lo)
            i += 3
        } else {
            val next = input.indexOf('%', i).let { if (it < 0) input.length else it }
            out.write(input.substring(i, next).toByteArray(Charsets.UTF_8))
            i = next
        }
    }
    return String(out.toByteArray(), Charsets.UTF_8)
}

private fun hasControlChars(value: String): Boolean =
    value.any { it.code < 0x20 || it.code == 0x7F }
