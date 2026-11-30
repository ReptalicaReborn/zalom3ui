package com.zalom3ui.app.backup

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream

/** Why a backup could not be read. The messages are shown to the user as they are. */
sealed class BackupException(message: String) : Exception(message) {
    class NotABackup : BackupException("This file is not a Zalỏ backup.")

    class UnsupportedVersion(val found: Int) :
        BackupException("This backup was made by a newer version of Zalỏ (format $found). Update the app and try again.")

    class CorruptHeader(why: String) : BackupException("This backup file is damaged ($why).")

    class WrongPasswordOrDamaged :
        BackupException("Wrong password, or the backup file is damaged.")

    class UnsafePath(val path: String) : BackupException("The backup contains an unsafe file path and was not restored.")
}

/**
 * The plain (unencrypted) start of a backup file: just what is needed to derive the key and check the format. It is
 * also fed to the cipher as associated data, so changing any byte of it makes decryption fail.
 *
 * Layout: magic(8) version(u16) kdf(u8) iterations(u32) saltLen(u8) salt ivLen(u8) ivPrefix chunkSize(u32).
 */
class BackupHeader(
    val version: Int,
    val iterations: Int,
    val salt: ByteArray,
    /** Random start of every chunk's 12-byte GCM nonce; the last 4 bytes are the chunk counter. */
    val ivPrefix: ByteArray,
    val chunkSize: Int,
) {
    fun encode(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            write(BackupFormat.MAGIC)
            writeShort(version)
            writeByte(BackupFormat.KDF_PBKDF2_SHA256)
            writeInt(iterations)
            writeByte(salt.size)
            write(salt)
            writeByte(ivPrefix.size)
            write(ivPrefix)
            writeInt(chunkSize)
        }
        return bytes.toByteArray()
    }

    companion object {
        /** Reads and checks a header. Throws a [BackupException] for anything that is not a usable backup. */
        fun decode(input: InputStream): BackupHeader {
            val d = DataInputStream(input)
            try {
                val magic = ByteArray(BackupFormat.MAGIC.size)
                d.readFully(magic)
                if (!magic.contentEquals(BackupFormat.MAGIC)) throw BackupException.NotABackup()
                val version = d.readUnsignedShort()
                // A newer format may change anything after the version, so stop before reading further.
                if (version > BackupFormat.VERSION) throw BackupException.UnsupportedVersion(version)
                if (version < 1) throw BackupException.CorruptHeader("format version 0")
                if (d.readUnsignedByte() != BackupFormat.KDF_PBKDF2_SHA256) throw BackupException.CorruptHeader("unknown key method")
                val iterations = d.readInt()
                if (iterations !in BackupFormat.MIN_ITERATIONS..BackupFormat.MAX_ITERATIONS) {
                    throw BackupException.CorruptHeader("bad key settings")
                }
                val salt = ByteArray(d.readUnsignedByte()).also { d.readFully(it) }
                val iv = ByteArray(d.readUnsignedByte()).also { d.readFully(it) }
                val chunk = d.readInt()
                if (salt.size < 16 || iv.size != BackupFormat.IV_PREFIX_SIZE) throw BackupException.CorruptHeader("bad key settings")
                if (chunk !in 1024..BackupFormat.MAX_CHUNK) throw BackupException.CorruptHeader("bad block size")
                return BackupHeader(version, iterations, salt, iv, chunk)
            } catch (e: EOFException) {
                throw BackupException.CorruptHeader("too short")
            }
        }
    }
}

object BackupFormat {
    /** "ZALOOBAK": first bytes of every backup file, so other files are refused early. */
    val MAGIC = byteArrayOf(0x5A, 0x41, 0x4C, 0x4F, 0x4F, 0x42, 0x41, 0x4B)

    /** Bump when the layout changes; older apps then refuse the file with a clear message. */
    const val VERSION = 1
    const val KDF_PBKDF2_SHA256 = 1

    /** High on purpose: a stolen file should be slow to guess against. About half a second on a phone. */
    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_ITERATIONS = 1_000
    const val MAX_ITERATIONS = 20_000_000

    const val SALT_SIZE = 16
    const val IV_PREFIX_SIZE = 8
    const val DEFAULT_CHUNK = 64 * 1024
    const val MAX_CHUNK = 4 * 1024 * 1024
    const val MIN_PASSWORD_LENGTH = 8
    const val EXTENSION = "zaloo-backup"

    fun passwordProblem(password: String, confirm: String): String? = when {
        password.length < MIN_PASSWORD_LENGTH -> "Use at least $MIN_PASSWORD_LENGTH characters."
        password != confirm -> "The two passwords are different."
        else -> null
    }
}
