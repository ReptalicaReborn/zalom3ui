package com.zalom3ui.app.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.zalom3ui.app.MainActivity
import com.zalom3ui.app.R
import com.zalom3ui.app.data.ThreadRef
import com.zalom3ui.app.server.ConversationShortcuts
import com.zalom3ui.app.ui.formatListTime
import com.zalom3ui.app.data.SettingsStore
import com.zalom3ui.app.ui.loadScreenPrivacy
import kotlinx.coroutines.runBlocking

class ChatsWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = ChatsWidgetFactory(applicationContext)
}

/** Builds the list rows. It runs on a binder thread, so blocking on the avatar loads here is fine. */
private class ChatsWidgetFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    private var rows: List<WidgetRow> = emptyList()
    private var avatars: Map<String, Bitmap> = emptyMap()

    override fun onCreate() = Unit

    override fun onDataSetChanged() {
        val snapshot = WidgetSync.readSnapshot(context)
        rows = if (snapshot == null) {
            emptyList()
        } else {
            // The home screen is outside the app lock: while the lock is on, previews stay hidden as with "Hide latest".
            val privacy = loadScreenPrivacy(context).let { if (SettingsStore(context).appLockEnabled) it.copy(hideLatest = true) else it }
            WidgetLogic.rows(snapshot, WidgetSync.loadOptions(context), privacy)
        }
        // Small circles keep each row's share of the binder transaction low.
        avatars = rows.filter { !it.hideAvatar }.mapNotNull { r -> loadAvatar(r)?.let { r.key to it } }.toMap()
    }

    private fun loadAvatar(row: WidgetRow): Bitmap? {
        val loaded = if (row.avatar.isBlank()) null else {
            runCatching { runBlocking { ConversationShortcuts.loadCircularAvatarBitmap(context, row.avatar) } }.getOrNull()
        }
        val bitmap = loaded ?: ConversationShortcuts.createInitialsBitmap(row.name, row.key, row.isGroup)
        return bitmap?.let { Bitmap.createScaledBitmap(it, AVATAR_PX, AVATAR_PX, true) }
    }

    override fun getViewAt(position: Int): RemoteViews? {
        val row = rows.getOrNull(position) ?: return null
        val views = RemoteViews(context.packageName, R.layout.widget_item)
        views.setTextViewText(R.id.item_name, row.name)
        views.setTextViewText(R.id.item_time, if (row.time > 0) formatListTime(row.time) else "")
        views.setTextViewText(R.id.item_preview, row.preview)
        views.setViewVisibility(R.id.item_preview, if (row.preview.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE)
        if (row.unread > 0) {
            views.setTextViewText(R.id.item_badge, if (row.unread > 99) "99+" else row.unread.toString())
            views.setViewVisibility(R.id.item_badge, android.view.View.VISIBLE)
        } else {
            views.setViewVisibility(R.id.item_badge, android.view.View.GONE)
        }
        val avatar = avatars[row.key]
        if (avatar != null) views.setImageViewBitmap(R.id.item_avatar, avatar) else views.setImageViewResource(R.id.item_avatar, R.drawable.widget_avatar_blank)
        // Merged into the pending-intent template: the same path a tapped notification takes.
        views.setOnClickFillInIntent(R.id.item_root, MainActivity.openChatFillIn(ThreadRef(row.kind, row.id)))
        return views
    }

    override fun getCount(): Int = rows.size
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = rows.getOrNull(position)?.key?.hashCode()?.toLong() ?: position.toLong()
    override fun hasStableIds(): Boolean = true
    override fun onDestroy() {
        rows = emptyList()
        avatars = emptyMap()
    }

    private companion object {
        const val AVATAR_PX = 96
    }
}
