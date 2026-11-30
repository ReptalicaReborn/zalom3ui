package com.zalom3ui.app.backup

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.provider.DocumentsContract
import com.zalom3ui.app.data.ApiClient
import com.zalom3ui.app.data.SettingsStore
import com.zalom3ui.app.server.LocalServer
import com.zalom3ui.app.server.ZaloCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File

/**
 * Backup and restore on this phone. Never logs the password or any content, only plain progress words.
 * See [BackupArchive] for the file layout and [BackupCrypto] for the encryption.
 */
object BackupJobs {
    private const val PREFS = "extras_backup"
    private const val KEY_LAST = "last_backup_ms"

    private fun dataDir(context: Context): File = context.applicationContext.filesDir.parentFile!!

    fun sizes(context: Context): Map<BackupCategory, Long> = BackupSource(dataDir(context)).sizes()

    /** True when the on-phone core holds the messages; with a remote server they live there and are not backed up. */
    fun coreIsOnPhone(context: Context): Boolean = SettingsStore(context).load().onDevice

    fun lastBackupMs(context: Context): Long =
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST, 0L) }.getOrDefault(0L)

    private fun rememberBackup(context: Context) {
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_LAST, System.currentTimeMillis()).apply()
        }
    }

    /**
     * Writes an encrypted backup to [uri]. For the on-phone core, the core is stopped (which flushes its store) just
     * long enough to copy its files aside, then resumes; encrypting happens from the copy.
     */
    suspend fun backup(
        context: Context,
        uri: Uri,
        password: CharArray,
        optional: Set<BackupCategory>,
        onProgress: (done: Long, total: Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val data = dataDir(app)
        val onPhone = coreIsOnPhone(app)
        val cats = buildSet {
            add(BackupCategory.SETTINGS)
            if (onPhone) add(BackupCategory.CORE)
            addAll(optional.filter { it.optional })
        }
        val account = if (onPhone) withTimeoutOrNull(3000) { runCatching { ApiClient.onDevice(app).status() }.getOrNull() } else null
        val snapshot = File(app.cacheDir, "backup-snapshot")
        snapshot.deleteRecursively()
        var created = false
        try {
            val live = BackupSource(data)
            if (onPhone) snapshotCore(data, snapshot)
            val snap = BackupSource(snapshot)
            val entries = (live.list(cats - BackupCategory.CORE) + if (onPhone) snap.list(setOf(BackupCategory.CORE)) else emptyList())
            val manifest = BackupManifest(
                createdAtMs = System.currentTimeMillis(),
                appVersion = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty(),
                accountId = account?.ownId,
                accountName = account?.ownName,
                chatCount = if (onPhone) snap.chatCount() else 0,
                categories = cats.map { it.key },
                entries = entries,
            )
            val total = manifest.totalSize
            val raw = app.contentResolver.openOutputStream(uri, "w") ?: throw java.io.IOException("Could not open the file")
            created = true
            val ctx = currentCoroutineContext()
            BackupCrypto.encrypt(BufferedOutputStream(raw), password).use { out ->
                BackupArchive.write(
                    out,
                    manifest,
                    open = { e -> BufferedInputStream((if (BackupPaths.categoryOf(e.path) == BackupCategory.CORE) snap else live).open(e)) },
                    onBytes = { onProgress(it, total) },
                    checkCancelled = { ctx.ensureActive() },
                )
            }
            rememberBackup(app)
        } catch (e: Throwable) {
            // A half-written file would look like a backup; remove it.
            if (created) runCatching { DocumentsContract.deleteDocument(app.contentResolver, uri) }
            throw e
        } finally {
            snapshot.deleteRecursively()
        }
    }

    /** Stops the core (flushing its store), copies its files to [snapshot], and lets the core run again. */
    private fun snapshotCore(data: File, snapshot: File) {
        ZaloCore.hold()
        try {
            File(snapshot, BackupPaths.CORE_DIR).mkdirs()
            BackupSource(data).list(setOf(BackupCategory.CORE)).forEach { e ->
                val to = File(snapshot, e.path).also { it.parentFile?.mkdirs() }
                File(data, e.path).copyTo(to, overwrite = true)
            }
        } finally {
            // Let the core start again, even when cancelled. The caller restarts it so the app goes live again.
            ZaloCore.release()
        }
    }

    /** Checks the password and reads what the backup holds, without changing anything. */
    suspend fun inspect(context: Context, uri: Uri, password: CharArray): BackupManifest = withContext(Dispatchers.IO) {
        val raw = context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Could not open the file")
        BufferedInputStream(raw).use { BackupArchive.readManifest(BackupCrypto.decrypt(it, password)) }
    }

    /**
     * Unpacks the backup next to the live data, then stops the core, swaps and relaunches the app. Nothing live is
     * touched until the whole backup has been decrypted and checked. Returns normally only if the swap failed
     * (it throws); on success the process ends.
     */
    suspend fun restore(
        context: Context,
        uri: Uri,
        password: CharArray,
        onProgress: (done: Long, total: Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val data = dataDir(app)
        val staging = BackupRestore.stagingDir(data)
        staging.deleteRecursively()
        val manifest = try {
            val raw = app.contentResolver.openInputStream(uri) ?: throw java.io.IOException("Could not open the file")
            val ctx = currentCoroutineContext()
            BufferedInputStream(raw).use { input ->
                val plain = BackupCrypto.decrypt(input, password)
                val m = BackupArchive.readManifest(plain)
                BackupArchive.extract(plain, m, staging, { onProgress(it, m.totalSize) }, { ctx.ensureActive() })
                m
            }
        } catch (e: Throwable) {
            staging.deleteRecursively()
            throw e
        }
        // From here on the live data is replaced; do not stop halfway because the screen went away.
        withContext(NonCancellable) {
            LocalServer.stop(app)
            ZaloCore.hold()
            try {
                BackupRestore.apply(data, staging, manifest)
            } catch (e: Throwable) {
                ZaloCore.release()
                throw e
            }
            relaunch(app)
        }
    }

    /** Starts the app again in a moment and ends this process, so settings and the core load from the restored files. */
    private fun relaunch(app: Context) {
        val intent = app.packageManager.getLaunchIntentForPackage(app.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        if (intent != null) {
            val pending = PendingIntent.getActivity(app, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
            val alarms = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarms.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 400, pending)
        }
        Process.killProcess(Process.myPid())
    }
}
