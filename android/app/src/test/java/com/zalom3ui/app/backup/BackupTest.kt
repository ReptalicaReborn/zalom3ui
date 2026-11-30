package com.zalom3ui.app.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random

class BackupTest {
    @get:Rule
    val tmp = TemporaryFolder()

    // Few iterations: the tests check the format, not the cost of guessing.
    private fun header(chunk: Int = 1024) = BackupCrypto.newHeader(iterations = 2000, chunkSize = chunk)
    private val pw = "correct horse".toCharArray()

    private fun encrypt(data: ByteArray, chunk: Int = 1024): ByteArray {
        val out = ByteArrayOutputStream()
        BackupCrypto.encrypt(out, pw, header(chunk)).use { it.write(data) }
        return out.toByteArray()
    }

    private fun decrypt(bytes: ByteArray, password: CharArray = pw): ByteArray =
        BackupCrypto.decrypt(ByteArrayInputStream(bytes), password).readBytes()

    @Test
    fun roundTripOfVariousSizes() {
        // Empty, shorter than a chunk, exactly one chunk, a multiple of the chunk, and a ragged tail.
        for (n in listOf(0, 1, 1023, 1024, 1025, 4096, 10_000)) {
            val data = Random(n).nextBytes(n)
            assertArrayEquals("size $n", data, decrypt(encrypt(data)))
        }
    }

    @Test
    fun wrongPasswordIsDetected() {
        val enc = encrypt(Random(1).nextBytes(3000))
        try {
            decrypt(enc, "wrong password".toCharArray())
            fail()
        } catch (e: BackupException.WrongPasswordOrDamaged) {
        }
    }

    @Test
    fun tamperedByteIsDetectedAnywhere() {
        val data = Random(2).nextBytes(5000)
        val enc = encrypt(data)
        // Header bytes (after magic and version), early and late ciphertext.
        for (i in listOf(12, 20, 40, enc.size / 2, enc.size - 1)) {
            val bad = enc.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            try {
                decrypt(bad)
                fail("byte $i")
            } catch (e: BackupException) {
            }
        }
    }

    @Test
    fun truncationAndReorderingAreDetected() {
        val enc = encrypt(Random(3).nextBytes(5000))
        val headerLen = header().encode().size
        val block = 1024 + 16
        // Cut at a chunk boundary: the new "last" chunk was not sealed as last.
        try {
            decrypt(enc.copyOf(headerLen + 2 * block))
            fail()
        } catch (e: BackupException) {
        }
        // Swap two chunks.
        val swapped = enc.copyOf()
        System.arraycopy(enc, headerLen + block, swapped, headerLen, block)
        System.arraycopy(enc, headerLen, swapped, headerLen + block, block)
        try {
            decrypt(swapped)
            fail()
        } catch (e: BackupException) {
        }
    }

    @Test
    fun encryptionIsRandomised() {
        val data = Random(4).nextBytes(100)
        assertFalse(encrypt(data).contentEquals(encrypt(data)))
    }

    @Test
    fun headerChecks() {
        val h = header()
        val back = BackupHeader.decode(ByteArrayInputStream(h.encode()))
        assertEquals(BackupFormat.VERSION, back.version)
        assertEquals(2000, back.iterations)
        assertArrayEquals(h.salt, back.salt)
        assertArrayEquals(h.ivPrefix, back.ivPrefix)

        try {
            BackupHeader.decode(ByteArrayInputStream("not a backup at all".toByteArray()))
            fail()
        } catch (e: BackupException.NotABackup) {
        }
        try {
            BackupHeader.decode(ByteArrayInputStream(h.encode().copyOf(5)))
            fail()
        } catch (e: BackupException.CorruptHeader) {
        }
    }

    @Test
    fun newerFormatVersionIsRefusedWithAMessage() {
        val enc = encrypt(ByteArray(10))
        // Version is the u16 right after the 8-byte magic.
        enc[9] = (BackupFormat.VERSION + 1).toByte()
        try {
            decrypt(enc)
            fail()
        } catch (e: BackupException.UnsupportedVersion) {
            assertEquals(BackupFormat.VERSION + 1, e.found)
            assertTrue(e.message!!.contains("newer version"))
        }
    }

    @Test
    fun absurdKeySettingsAreRefused() {
        val h = BackupHeader(BackupFormat.VERSION, 2_000_000_000, ByteArray(16), ByteArray(8), 1024)
        try {
            BackupHeader.decode(ByteArrayInputStream(h.encode()))
            fail()
        } catch (e: BackupException.CorruptHeader) {
        }
    }

    @Test
    fun pathSafety() {
        assertTrue(BackupPaths.isSafe("files/zalo/messages/threads/ab.json"))
        assertTrue(BackupPaths.isSafe("shared_prefs/settings.xml"))
        for (bad in listOf("", "/etc/passwd", "../x", "files/../../x", "files/zalo/../../x", "files//x", "files/./x", "C:/x", "files\\x", "other/x", "files", "shared_prefs/a\u0000b")) {
            assertFalse(bad, BackupPaths.isSafe(bad))
        }
        try {
            BackupPaths.resolve(tmp.root, "files/../evil")
            fail()
        } catch (e: BackupException.UnsafePath) {
        }
    }

    private fun appDir(): File {
        val d = tmp.newFolder("app")
        File(d, "files/zalo/messages/threads").mkdirs()
        File(d, "files/zalo/messages/threads/6162.json").writeText("[1]")
        File(d, "files/zalo/messages/threads/6364.json").writeText("[2]")
        File(d, "files/zalo/credentials.json").writeText("secret")
        File(d, "files/zalo/server.log").writeText("log")
        File(d, "files/call_recordings").mkdirs()
        File(d, "files/call_recordings/a.m4a").writeText("audio")
        File(d, "files/wallpapers").mkdirs()
        File(d, "files/wallpapers/w.jpg").writeText("img")
        File(d, "files/translations.json").writeText("{}")
        File(d, "shared_prefs").mkdirs()
        File(d, "shared_prefs/settings.xml").writeText("<map/>")
        File(d, "shared_prefs/com.google.x.xml").writeText("lib")
        return d
    }

    @Test
    fun listingRespectsCategoriesAndSkipsLogs() {
        val src = BackupSource(appDir())
        val required = setOf(BackupCategory.CORE, BackupCategory.SETTINGS)
        val paths = src.list(required).map { it.path }
        assertTrue("files/zalo/credentials.json" in paths)
        assertTrue("files/translations.json" in paths)
        assertTrue("shared_prefs/settings.xml" in paths)
        assertFalse("files/zalo/server.log" in paths)
        assertFalse("shared_prefs/com.google.x.xml" in paths)
        assertFalse(paths.any { it.contains("call_recordings") || it.contains("wallpapers") })
        assertEquals(2, src.chatCount())
        assertTrue(src.list(required + BackupCategory.CALLS).any { it.path == "files/call_recordings/a.m4a" })
        assertEquals(5L, src.sizes().getValue(BackupCategory.CALLS))
    }

    private fun makeBackup(app: File, cats: Set<BackupCategory>): ByteArray {
        val src = BackupSource(app)
        val manifest = BackupManifest(
            createdAtMs = 1L,
            accountName = "An",
            chatCount = src.chatCount(),
            categories = cats.map { it.key },
            entries = src.list(cats),
        )
        val out = ByteArrayOutputStream()
        BackupCrypto.encrypt(out, pw, header()).use { BackupArchive.write(it, manifest, src::open) }
        return out.toByteArray()
    }

    @Test
    fun fullBackupAndRestoreReplacesData() {
        val app = appDir()
        val bytes = makeBackup(app, setOf(BackupCategory.CORE, BackupCategory.SETTINGS, BackupCategory.WALLPAPERS))

        // Change the app, then restore: old state returns, new leftovers inside restored areas go away.
        File(app, "files/zalo/credentials.json").writeText("new login")
        File(app, "files/zalo/messages/threads/extra.json").writeText("x")
        File(app, "shared_prefs/extras_new.xml").writeText("<map/>")
        File(app, "files/call_recordings/a.m4a").writeText("kept")

        val plain = BackupCrypto.decrypt(ByteArrayInputStream(bytes), pw)
        val manifest = BackupArchive.readManifest(plain)
        assertEquals("An", manifest.accountName)
        assertEquals(2, manifest.chatCount)
        assertFalse(BackupCategory.CALLS.key in manifest.categories)
        val staging = BackupRestore.stagingDir(app)
        BackupArchive.extract(plain, manifest, staging)
        BackupRestore.apply(app, staging, manifest)

        assertEquals("secret", File(app, "files/zalo/credentials.json").readText())
        assertFalse(File(app, "files/zalo/messages/threads/extra.json").exists())
        assertFalse(File(app, "shared_prefs/extras_new.xml").exists())
        assertEquals("img", File(app, "files/wallpapers/w.jpg").readText())
        // Not in the backup, so left alone.
        assertEquals("kept", File(app, "files/call_recordings/a.m4a").readText())
        assertFalse(staging.exists())
        assertFalse(File(app, "restore-old").exists())
    }

    @Test
    fun unsafeEntryInManifestIsRejectedBeforeWriting() {
        val manifest = BackupManifest(
            createdAtMs = 1L,
            categories = listOf("settings"),
            entries = listOf(BackupEntry("files/../../evil", 3)),
        )
        val out = ByteArrayOutputStream()
        BackupCrypto.encrypt(out, pw, header()).use { BackupArchive.write(it, manifest, { ByteArrayInputStream("abc".toByteArray()) }) }
        val plain = BackupCrypto.decrypt(ByteArrayInputStream(out.toByteArray()), pw)
        try {
            BackupArchive.readManifest(plain)
            fail()
        } catch (e: BackupException.UnsafePath) {
        }
    }

    @Test
    fun failedRestoreLeavesCurrentDataAndNoStaging() {
        val app = appDir()
        val bytes = makeBackup(app, setOf(BackupCategory.CORE, BackupCategory.SETTINGS))
        File(app, "files/zalo/credentials.json").writeText("current")
        // Damage the tail: extract fails, so nothing may be swapped.
        val bad = bytes.copyOf().also { it[it.size - 3] = (it[it.size - 3].toInt() xor 1).toByte() }
        val staging = BackupRestore.stagingDir(app)
        try {
            val plain = BackupCrypto.decrypt(ByteArrayInputStream(bad), pw)
            val manifest = BackupArchive.readManifest(plain)
            BackupArchive.extract(plain, manifest, staging)
            fail()
        } catch (e: BackupException) {
            staging.deleteRecursively()
        }
        assertEquals("current", File(app, "files/zalo/credentials.json").readText())
        assertTrue(File(app, "shared_prefs/settings.xml").exists())
        assertFalse(staging.exists())
    }

    @Test
    fun passwordRules() {
        assertNotNull(BackupFormat.passwordProblem("short", "short"))
        assertNotNull(BackupFormat.passwordProblem("longenough", "different1"))
        assertNull(BackupFormat.passwordProblem("longenough", "longenough"))
    }
}
