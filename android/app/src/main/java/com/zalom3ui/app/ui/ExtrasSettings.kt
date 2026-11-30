package com.zalom3ui.app.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Settings → Extras: optional features that change how Zalỏ behaves compared with the official app. Every switch here
 * starts off (or empty), so nothing changes until the user turns it on. Each feature lives in its own file and adds
 * one section below.
 */
@Composable
fun ExtrasSettings(onOpenSavedMessages: () -> Unit = {}, onResumeCore: () -> Unit = {}) {
    val sections = buildList<Pair<String, List<@Composable () -> Unit>>> {
        // Each feature adds its section here: add("Title" to itsItems()). Most used first.
        add("Privacy" to privacyExtrasItems())
        add("Hide on screen" to screenPrivacyExtrasItems())
        add("Messages" to messageExtrasItems(onOpenSavedMessages))
        add("Labels" to labelExtrasItems())
        add("Quick replies" to quickReplyExtrasItems())
        add("Notes & reminders" to notesRemindersExtrasItems())
        add("Translation" to translationExtrasItems())
        add("Alerts" to alertExtrasItems())
        add("Notifications" to notificationExtrasItems())
        add("Stickers" to stickerExtrasItems())
        add("Scheduled messages" to scheduledExtrasItems())
        add("Call recording" to callRecordingExtrasItems())
        add("Export" to exportExtrasItems())
        add("Chat wallpaper" to wallpaperExtrasItems())
        add("Data" to dataSaverExtrasItems())
        add("Widget" to widgetExtrasItems())
        add("Backup" to backupExtrasItems(onResumeCore))
    }
    if (sections.isEmpty()) {
        Text(
            "Nothing here yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 16.dp),
        )
        return
    }
    sections.forEachIndexed { i, (title, items) ->
        if (i > 0) Spacer(Modifier.height(16.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 32.dp, end = 32.dp, bottom = 8.dp),
        )
        ExpressiveSettingsGroup(items = items)
    }
}
