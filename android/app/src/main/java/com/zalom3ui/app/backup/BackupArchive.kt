package com.zalom3ui.app.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** What a backup can hold. [CORE] and [SETTINGS] are always included; the rest are chosen by the user. */
enum class BackupCategory(val key: String, val label: String, val optional: Boolean) {
    CORE("core", "Login and messages", false),
    SETTINGS("settings", "App settings", false),
    CALLS("calls", "Call recordings", true),
    STICKERS("stickers", "My stickers", true),
    WALLPAPERS("wallpapers", "Wallpapers", true),
    ;

    companion object {
        fun fromKey(key: String): BackupCategory? = entries.firstOrNull { it.key == key }
    }
}

/** Paths inside a backup are relative to the app's data dir: `files/...` or `shared_prefs/...`. */
object BackupPaths {
    const val FILES = "files"
    const val PREFS = "shared_prefs"
    const val CORE_DIR = "files/zalo"

    private val roots = setOf(FILES, PREFS)

    /** Which category a path belongs to. */
    fun categoryOf(path: String): BackupCategory = when {
        path.startsWith("$CORE_DIR/") -> BackupCategory.CORE
        path.startsWith("files/call_recordings/") -> BackupCategory.CALLS
        path.startsWith("files/mystickers/") -> BackupCategory.STICKERS
        path.startsWith("files/wallpapers/") -> BackupCategory.WALLPAPERS
        else -> BackupCategory.SETTINGS
    }

    /** Rejects anything that could land outside the app's own files: absolute paths, `..`, odd separators. */
    fun isSafe(path: String): Boolean {
        if (path.isEmpty() || path.length > 1024) return false
        if (path.startsWith("/") || path.contains('\\') || path.contains('\u0000') || path.contains(':')) return false
        val parts = path.split('/')
        if (parts.size < 2 || parts[0] !in roots) return false
        return parts.none { it.isEmpty() || it == "." || it == ".." }
    }

    /** The file for [path] under [base], or an [BackupException.UnsafePath]. Also checks the real location. */
    fun resolve(base: File, path: String): File {
        if (!isSafe(path)) throw BackupException.UnsafePath(path)
        val f = File(base, path)
        val root = base.canonicalFile.path + File.separator
        if (!f.canonicalFile.path.startsWith(root)) throw BackupException.UnsafePath(path)
        return f
    }
}

@Serializable
data class BackupEntry(val path: String, val size: Long)

/** The first thing inside the encrypted data: what the backup holds. */
@Serializable
data class BackupManifest(
    val formatVersion: Int = BackupFormat.VERSION,
    val createdAtMs: Long,
    val appVersion: String = "",
    val accountId: String? = null,
    val accountName: String? = null,
    val chatCount: Int = 0,
    /** [BackupCategory.key]s that are in this backup. */
    val categories: List<String>,
    val entries: List<BackupEntry>,
) {
    val totalSize: Long get() = entries.sumOf { it.size }
    val includesCore: Boolean get() = BackupCategory.CORE.key in categories
}

object BackupArchive {
    private val json = Json { ignoreUnknownKeys = true }
    private const val MAX_MANIFEST = 32 * 1024 * 1024
    private const val COPY_BUF = 64 * 1024

    /**
     * Plain data layout (before encryption): manifest length (int), manifest JSON, then every entry's bytes in manifest
     * order, back to back. [open] gives the bytes of an entry; exactly `entry.size` bytes are written.
     */
    fun write(
        out: OutputStream,
        manifest: BackupManifest,
        open: (BackupEntry) -> InputStream,
        onBytes: (Long) -> Unit = {},
        checkCancelled: () -> Unit = {},
    ) {
        val data = DataOutputStream(out)
        val bytes = json.encodeToString(manifest).toByteArray(Charsets.UTF_8)
        data.writeInt(bytes.size)
        data.write(bytes)
        var done = 0L
        val buf = ByteArray(COPY_BUF)
        for (e in manifest.entries) {
            open(e).use { input ->
                var left = e.size
                while (left > 0) {
                    checkCancelled()
                    val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (r < 0) throw EOFException("${e.path} changed while it was being backed up")
                    data.write(buf, 0, r)
                    left -= r
                    done += r
                    onBytes(done)
                }
            }
        }
        data.flush()
    }

    fun readManifest(plain: InputStream): BackupManifest {
        val d = DataInputStream(plain)
        try {
            val len = d.readInt()
            if (len !in 2..MAX_MANIFEST) throw BackupException.CorruptHeader("bad contents list")
            val bytes = ByteArray(len).also { d.readFully(it) }
            val m = try {
                json.decodeFromString<BackupManifest>(bytes.toString(Charsets.UTF_8))
            } catch (e: Exception) {
                throw BackupException.CorruptHeader("bad contents list")
            }
            if (m.formatVersion > BackupFormat.VERSION) throw BackupException.UnsupportedVersion(m.formatVersion)
            // Check every path now, before a single byte is written anywhere.
            m.entries.forEach { if (!BackupPaths.isSafe(it.path) || it.size < 0) throw BackupException.UnsafePath(it.path) }
            return m
        } catch (e: EOFException) {
            throw BackupException.WrongPasswordOrDamaged()
        }
    }

    /**
     * Writes every entry of [manifest] from [plain] (positioned after the manifest) under [dest], then checks that the
     * data ends there. Truncation or tampering shows up as [BackupException.WrongPasswordOrDamaged] from the stream.
     */
    fun extract(
        plain: InputStream,
        manifest: BackupManifest,
        dest: File,
        onBytes: (Long) -> Unit = {},
        checkCancelled: () -> Unit = {},
    ) {
        var done = 0L
        val buf = ByteArray(COPY_BUF)
        for (e in manifest.entries) {
            val f = BackupPaths.resolve(dest, e.path)
            f.parentFile?.mkdirs()
            f.outputStream().use { out ->
                var left = e.size
                while (left > 0) {
                    checkCancelled()
                    val r = plain.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (r < 0) throw BackupException.WrongPasswordOrDamaged()
                    out.write(buf, 0, r)
                    left -= r
                    done += r
                    onBytes(done)
                }
            }
        }
        // Reading to the end makes the last chunk's check run even when it holds no file bytes.
        if (plain.read() >= 0) throw BackupException.CorruptHeader("unexpected extra data")
    }
}
