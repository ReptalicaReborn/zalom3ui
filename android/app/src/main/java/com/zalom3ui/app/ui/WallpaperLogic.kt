package com.zalom3ui.app.ui

/**
 * Pure rules for the chat wallpaper (Settings → Extras → Chat wallpaper), kept free of Android so they can be
 * unit-tested. A wallpaper is just a file name inside `filesDir/wallpapers/`.
 */

/** What one chat chose for itself. No entry at all means "use the global wallpaper". */
sealed interface ChatWallpaperChoice {
    /** This chat shows no wallpaper, even when a global one is set. */
    data object None : ChatWallpaperChoice

    /** This chat has its own picture. */
    data class File(val name: String) : ChatWallpaperChoice
}

/** The file to draw behind a chat: the chat's own choice wins over the global one. Null means no wallpaper. */
fun effectiveWallpaper(globalFile: String?, choice: ChatWallpaperChoice?): String? = when (choice) {
    ChatWallpaperChoice.None -> null
    is ChatWallpaperChoice.File -> choice.name
    null -> globalFile
}

/** Stored form of "no wallpaper for this chat" in SharedPreferences. */
const val CHAT_WALLPAPER_NONE = "none"

fun encodeChoice(choice: ChatWallpaperChoice): String = when (choice) {
    ChatWallpaperChoice.None -> CHAT_WALLPAPER_NONE
    is ChatWallpaperChoice.File -> choice.name
}

fun decodeChoice(stored: String?): ChatWallpaperChoice? = when {
    stored.isNullOrBlank() -> null
    stored == CHAT_WALLPAPER_NONE -> ChatWallpaperChoice.None
    else -> ChatWallpaperChoice.File(stored)
}

/** Every new picture gets a fresh name, so Coil's memory cache never serves a replaced image under the old key. */
fun wallpaperFileName(stamp: Long, nonce: Int): String = "wp_${stamp}_$nonce.jpg"

/** Files on disk that no setting points at any more. Only our own `wp_*.jpg` names are ever offered for deletion. */
fun unusedWallpaperFiles(onDisk: Collection<String>, inUse: Collection<String?>): List<String> {
    val keep = inUse.filterNotNull().toSet()
    return onDisk.filter { it.startsWith("wp_") && it.endsWith(".jpg") && it !in keep }
}

const val MAX_WALLPAPER_DIM = 70

/** Dim is stored as a whole percent; keep it in the 0..70 range the slider allows. */
fun clampDimPercent(percent: Int): Int = percent.coerceIn(0, MAX_WALLPAPER_DIM)

/**
 * Largest power-of-two sample size that still leaves the decoded image at least [targetW] x [targetH], so the
 * result stays sharp when cropped to the screen but never costs a full-resolution bitmap.
 */
fun wallpaperSampleSize(srcW: Int, srcH: Int, targetW: Int, targetH: Int): Int {
    if (srcW <= 0 || srcH <= 0 || targetW <= 0 || targetH <= 0) return 1
    var sample = 1
    while (srcW / (sample * 2) >= targetW && srcH / (sample * 2) >= targetH) sample *= 2
    return sample
}
