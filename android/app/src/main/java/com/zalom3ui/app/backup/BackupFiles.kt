package com.zalom3ui.app.backup

import java.io.File

/**
 * Which files of the app's data dir ([dataDir], the parent of `files/`) go into a backup, and how a restore puts them
 * back. Plain `java.io`, so it can be tested with temp dirs.
 */
class BackupSource(private val dataDir: File) {
    private val filesDir get() = File(dataDir, BackupPaths.FILES)
    private val prefsDir get() = File(dataDir, BackupPaths.PREFS)

    /** The files of the chosen [categories], sorted so the layout is the same every time. */
    fun list(categories: Set<BackupCategory>): List<BackupEntry> {
        val out = ArrayList<BackupEntry>()
        fun add(f: File) {
            val rel = f.relativeTo(dataDir).invariantSeparatorsPath
            if (BackupPaths.categoryOf(rel) in categories) out += BackupEntry(rel, f.length())
        }
        if (filesDir.isDirectory) {
            for (top in filesDir.listFiles().orEmpty().sortedBy { it.name }) {
                if (top.name in SKIP_FILES_TOP) continue
                if (top.isDirectory) {
                    top.walkTopDown().filter { it.isFile && !isLog(it) }.sortedBy { it.path }.forEach(::add)
                } else if (top.isFile) {
                    add(top)
                }
            }
        }
        // Every plain-named prefs file, so features added later are covered without touching this list.
        prefsDir.listFiles().orEmpty().filter { it.isFile && PREFS_NAME.matches(it.name) && !it.name.startsWith("WebView") }
            .sortedBy { it.name }.forEach(::add)
        return out
    }

    /** Bytes per category, for the "what to include" screen. */
    fun sizes(): Map<BackupCategory, Long> {
        val all = list(BackupCategory.entries.toSet())
        return BackupCategory.entries.associateWith { c -> all.filter { BackupPaths.categoryOf(it.path) == c }.sumOf { it.size } }
    }

    /** Chats with saved messages: one file per thread in the core's store. */
    fun chatCount(): Int = File(dataDir, "${BackupPaths.CORE_DIR}/messages/threads").listFiles().orEmpty().count { it.name.endsWith(".json") }

    fun open(e: BackupEntry) = BackupPaths.resolve(dataDir, e.path).inputStream()

    private fun isLog(f: File) = f.parentFile?.name == "zalo" && f.name.contains(".log")

    companion object {
        private val SKIP_FILES_TOP = setOf("local-server.properties", "local-server.lock", "profileInstalled")
        private val PREFS_NAME = Regex("[A-Za-z0-9_]+\\.xml")
    }
}

object BackupRestore {
    /** Where a restore unpacks first. In the app's data dir so the final swap is a rename on the same disk. */
    fun stagingDir(dataDir: File) = File(dataDir, "restore-staging")

    private fun oldDir(dataDir: File) = File(dataDir, "restore-old")

    /**
     * Swaps the unpacked backup in [staging] into [dataDir]. Whole folders (core data, stickers, ...) are replaced as a
     * unit and settings files are replaced one by one (a settings file the backup does not have is removed), so old and
     * new never mix. Everything replaced is kept aside until the end; if anything fails it is put back and the error is
     * thrown. Categories the backup does not include are left alone. The core must be stopped before this.
     */
    fun apply(dataDir: File, staging: File, manifest: BackupManifest) {
        val old = oldDir(dataDir).also { it.deleteRecursively(); it.mkdirs() }
        val touched = ArrayList<String>()

        fun moveAside(rel: String) {
            touched += rel
            val cur = File(dataDir, rel)
            if (!cur.exists()) return
            val dest = File(old, rel).also { it.parentFile?.mkdirs() }
            if (!cur.renameTo(dest)) throw java.io.IOException("Could not move $rel aside")
        }

        fun install(rel: String) {
            val src = File(staging, rel)
            val dest = File(dataDir, rel)
            dest.parentFile?.mkdirs()
            if (src.exists() && !src.renameTo(dest)) throw java.io.IOException("Could not put $rel in place")
        }

        try {
            val cats = manifest.categories.mapNotNull(BackupCategory::fromKey).toSet()
            val dirs = mapOf(
                BackupCategory.CORE to BackupPaths.CORE_DIR,
                BackupCategory.CALLS to "files/call_recordings",
                BackupCategory.STICKERS to "files/mystickers",
                BackupCategory.WALLPAPERS to "files/wallpapers",
            )
            for ((cat, rel) in dirs) {
                if (cat !in cats) continue
                moveAside(rel)
                install(rel)
                // A backup of an empty folder still leaves the folder empty, not missing.
                File(dataDir, rel).mkdirs()
            }
            if (BackupCategory.SETTINGS in cats) {
                val incoming = manifest.entries.map { it.path }.filter { BackupPaths.categoryOf(it) == BackupCategory.SETTINGS }.toSet()
                val current = BackupSource(dataDir).list(setOf(BackupCategory.SETTINGS)).map { it.path }
                (current.toSet() - incoming).forEach(::moveAside)
                for (rel in incoming) {
                    moveAside(rel)
                    install(rel)
                }
            }
        } catch (e: Throwable) {
            for (rel in touched.asReversed()) {
                File(dataDir, rel).deleteRecursively()
                val kept = File(old, rel)
                if (kept.exists()) kept.renameTo(File(dataDir, rel))
            }
            staging.deleteRecursively()
            old.deleteRecursively()
            throw e
        }
        staging.deleteRecursively()
        old.deleteRecursively()
    }
}
