package com.zalom3ui.app.backup

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-based encryption of a stream: PBKDF2-HMAC-SHA256 -> AES-256-GCM.
 *
 * One GCM message cannot be used before its tag is checked, which would mean holding a whole backup in memory. So the
 * data is cut into chunks (header.chunkSize bytes), each sealed on its own with nonce = ivPrefix + counter. The
 * associated data is the header plus a "last chunk" flag, so reordering, dropping the tail, or editing the header all
 * fail the check. Plain `javax.crypto` only.
 */
object BackupCrypto {
    private const val TAG_BYTES = 16
    private val random = SecureRandom()

    fun newHeader(iterations: Int = BackupFormat.DEFAULT_ITERATIONS, chunkSize: Int = BackupFormat.DEFAULT_CHUNK): BackupHeader =
        BackupHeader(
            version = BackupFormat.VERSION,
            iterations = iterations,
            salt = ByteArray(BackupFormat.SALT_SIZE).also(random::nextBytes),
            ivPrefix = ByteArray(BackupFormat.IV_PREFIX_SIZE).also(random::nextBytes),
            chunkSize = chunkSize,
        )

    private fun deriveKey(password: CharArray, header: BackupHeader): SecretKeySpec {
        val spec = PBEKeySpec(password, header.salt, header.iterations, 256)
        try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(raw, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun cipher(mode: Int, key: SecretKeySpec, header: BackupHeader, counter: Int, aad: ByteArray): Cipher {
        val nonce = ByteBuffer.allocate(12).put(header.ivPrefix).putInt(counter).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG_BYTES * 8, nonce))
            updateAAD(aad)
        }
    }

    private fun aad(headerBytes: ByteArray, last: Boolean): ByteArray = headerBytes + byteArrayOf(if (last) 1 else 0)

    /** Writes the header to [out], then returns a stream that encrypts what is written to it. Close it to finish. */
    fun encrypt(out: OutputStream, password: CharArray, header: BackupHeader = newHeader()): OutputStream {
        val headerBytes = header.encode()
        out.write(headerBytes)
        val key = deriveKey(password, header)
        return object : OutputStream() {
            private val buf = ByteArray(header.chunkSize)
            private var n = 0
            private var counter = 0
            private var closed = false

            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                var o = off
                var left = len
                while (left > 0) {
                    // A full buffer is only sealed once more data arrives, so the final chunk is always the last one.
                    if (n == buf.size) seal(last = false)
                    val c = minOf(left, buf.size - n)
                    System.arraycopy(b, o, buf, n, c)
                    n += c
                    o += c
                    left -= c
                }
            }

            private fun seal(last: Boolean) {
                val c = cipher(Cipher.ENCRYPT_MODE, key, header, counter++, aad(headerBytes, last))
                out.write(c.doFinal(buf, 0, n))
                n = 0
            }

            override fun flush() = out.flush()

            override fun close() {
                if (closed) return
                closed = true
                seal(last = true)
                out.flush()
                out.close()
            }
        }
    }

    /**
     * Reads the header, derives the key and returns a stream of the plain data. A wrong password or any changed,
     * dropped or reordered byte throws [BackupException.WrongPasswordOrDamaged] from `read` once that chunk is reached
     * (the first chunk is checked before this returns, so a wrong password is caught up front).
     */
    fun decrypt(input: InputStream, password: CharArray): InputStream {
        val seen = ByteArrayOutputStream()
        // Keep the exact header bytes: they are the associated data of every chunk.
        val header = BackupHeader.decode(object : InputStream() {
            override fun read(): Int = input.read().also { if (it >= 0) seen.write(it) }
        })
        val headerBytes = seen.toByteArray()
        val key = deriveKey(password, header)
        val stream = object : InputStream() {
            private val sealed = ByteArray(header.chunkSize + TAG_BYTES)
            private var plain = ByteArray(0)
            private var pos = 0
            private var counter = 0
            private var done = false
            private var peeked = -1

            private fun fill(): Int {
                var got = 0
                if (peeked >= 0) {
                    sealed[0] = peeked.toByte()
                    got = 1
                    peeked = -1
                }
                while (got < sealed.size) {
                    val r = input.read(sealed, got, sealed.size - got)
                    if (r < 0) break
                    got += r
                }
                return got
            }

            fun nextChunk() {
                val got = fill()
                // A full block is the last one only if nothing follows it.
                val last = if (got < sealed.size) {
                    true
                } else {
                    peeked = input.read()
                    peeked < 0
                }
                if (got < TAG_BYTES) throw BackupException.WrongPasswordOrDamaged()
                try {
                    plain = cipher(Cipher.DECRYPT_MODE, key, header, counter++, aad(headerBytes, last)).doFinal(sealed, 0, got)
                } catch (e: GeneralSecurityException) {
                    throw BackupException.WrongPasswordOrDamaged()
                }
                pos = 0
                if (last) done = true
            }

            override fun read(): Int {
                val one = ByteArray(1)
                return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (pos >= plain.size) {
                    if (done) return -1
                    nextChunk()
                }
                val c = minOf(len, plain.size - pos)
                System.arraycopy(plain, pos, b, off, c)
                pos += c
                return c
            }

            override fun close() = input.close()
        }
        stream.nextChunk()
        return stream
    }
}
