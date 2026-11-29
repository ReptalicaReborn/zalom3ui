package com.zalom3ui.app.ui

import com.zalom3ui.app.data.Attachment
import com.zalom3ui.app.data.ChatMessage
import com.zalom3ui.app.data.isLocalMediaUri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** A photo to download for the zip: where from, and the name it gets under photos/. */
data class ExportPhoto(val msgId: String, val url: String, val fileName: String)

/**
 * Turns saved messages into the text of an exported chat. Plain Kotlin so it can be unit tested: no network and
 * nothing written. Photos are only named here (see [planPhotos]); the exporter downloads them.
 */
object ChatExportFormat {
    private const val INDENT = "    "

    /** Oldest first, with ties kept in the order Zalo gave them. */
    fun sorted(messages: List<ChatMessage>): List<ChatMessage> = messages.sortedBy { it.ts }

    /** The photos worth downloading, in message order, with unique file names ("20261129-101830-1.jpg"). */
    fun planPhotos(messages: List<ChatMessage>, zone: TimeZone = TimeZone.getDefault()): List<ExportPhoto> {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = zone }
        val out = mutableListOf<ExportPhoto>()
        for (m in sorted(messages)) {
            if (m.recalled) continue
            val a = m.attachment ?: continue
            if (a.kind != "photo") continue
            val url = (a.remoteHref ?: a.remoteThumb)?.trim() ?: continue
            out += ExportPhoto(m.id, url, "${stamp.format(Date(m.ts))}-${out.size + 1}.${extensionOf(url)}")
        }
        return out
    }

    /**
     * The whole chat.txt. [photoFiles] maps a message id to the file saved for its photo (only photos that really
     * downloaded); any other photo is listed with its URL.
     */
    fun format(
        chatName: String,
        messages: List<ChatMessage>,
        exportedAt: Long,
        photoFiles: Map<String, String> = emptyMap(),
        zone: TimeZone = TimeZone.getDefault(),
    ): String {
        val ordered = sorted(messages)
        val day = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = zone }
        val sb = StringBuilder()
        sb.append("Chat: ").append(chatName).append('\n')
        sb.append("Exported: ").append(day.format(Date(exportedAt))).append('\n')
        sb.append("Messages: ").append(ordered.size).append('\n')
        sb.append("Note: only the history saved by Zalỏ is included, so older messages may be missing.\n")
        sb.append('\n')
        for (m in ordered) {
            val prefix = "[${day.format(Date(m.ts))}] "
            val system = if (m.recalled) null else systemMessageLabel(m)
            if (system != null) {
                sb.append(prefix).append("* ").append(system).append('\n')
                continue
            }
            val lines = bodyLines(m, photoFiles[m.id])
            val sender = when {
                m.isSelf -> "You"
                m.fromName.isNotBlank() -> m.fromName.trim()
                else -> chatName
            }
            sb.append(prefix).append(sender).append(": ").append(lines[0]).append('\n')
            for (extra in lines.drop(1)) sb.append(INDENT).append(extra).append('\n')
        }
        return sb.toString()
    }

    /** The lines of one message after "Name: "; the caller indents all but the first. Never empty. */
    private fun bodyLines(m: ChatMessage, photoFile: String?): List<String> {
        if (m.recalled) return listOf("Message recalled")
        val out = mutableListOf<String>()
        m.quote?.let { q ->
            val who = q.fromName.ifBlank { "message" }
            val first = q.text.lines().firstOrNull { it.isNotBlank() }.orEmpty().trim()
            out += "> $who: $first".trimEnd()
        }
        out += splitLines(m.text)
        m.attachment?.let { out += describe(it, photoFile) }
        return out.ifEmpty { listOf("[Unsupported message]") }
    }

    private fun splitLines(text: String): List<String> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').trim('\n').split('\n').map { it.trimEnd() }
        return if (lines.size == 1 && lines[0].isEmpty()) emptyList() else lines
    }

    private fun describe(a: Attachment, photoFile: String?): List<String> {
        val title = a.title?.trim().orEmpty().let { if (isLocalMediaUri(it)) "" else it }
        val url = (a.remoteHref ?: a.remoteThumb).orEmpty()
        val length = a.duration?.takeIf { it > 0 }?.let { " ${formatDuration(it)}" }.orEmpty()
        return when (a.kind) {
            "photo" -> {
                val where = if (photoFile != null) "photos/$photoFile" else url
                listOfNotNull(joinNonBlank("[Photo]", where), title.takeIf { it.isNotEmpty() })
            }
            "gif" -> listOf(joinNonBlank("[GIF]", url))
            "sticker" -> listOf("[Sticker]")
            "video" -> listOfNotNull(joinNonBlank("[Video$length]", url), title.takeIf { it.isNotEmpty() })
            "voice" -> listOf(joinNonBlank("[Voice message$length]", url))
            "file" -> listOf(
                joinNonBlank("[File]", title.ifEmpty { "file" } + (a.size?.let { " (${formatSize(it)})" } ?: ""), url),
            )
            "location" -> listOf(joinNonBlank("[Location]", title, a.description.orEmpty().trim(), url))
            "call" -> listOf("[Call] " + callLabel(a))
            "poll" -> listOf(joinNonBlank("[Poll]", a.poll?.question?.trim().orEmpty().ifEmpty { title }))
            "link", "embed" -> listOf(joinNonBlank("[Link]", title, url))
            "contact" -> listOf(joinNonBlank("[Contact]", title, a.phone.orEmpty()))
            else -> listOf(joinNonBlank("[Attachment]", title, url))
        }
    }

    private fun callLabel(a: Attachment): String {
        val c = a.call ?: return a.title?.trim().orEmpty().ifEmpty { "Call" }
        val kind = if (c.video) "video call" else "voice call"
        return when {
            c.missed && c.outgoing -> "Outgoing $kind, no answer"
            c.missed -> "Missed $kind"
            c.outgoing -> "Outgoing $kind"
            else -> "Incoming $kind"
        }
    }

    private fun joinNonBlank(vararg parts: String): String = parts.filter { it.isNotBlank() }.joinToString(" ")

    private fun extensionOf(url: String): String {
        val path = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        val ext = path.substringAfterLast('.', "").lowercase(Locale.US)
        return if (ext.length in 2..4 && ext.all { it.isLetterOrDigit() }) ext else "jpg"
    }
}
