package com.zalom3ui.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import com.zalom3ui.app.MainActivity
import com.zalom3ui.app.R
import com.zalom3ui.app.data.ThreadRef

/** The "Zalỏ chats" home-screen widget: a header and a scrolling list of recent chats read from the snapshot file. */
class ChatsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        update(context, appWidgetManager, appWidgetIds)
        // A newly placed widget: if the app is running, write its current chat list now instead of waiting.
        WidgetSync.onWidgetsAdded(context)
    }

    companion object {
        fun update(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val options = WidgetSync.loadOptions(context)
            val snapshot = WidgetSync.readSnapshot(context)
            for (id in ids) {
                val views = RemoteViews(context.packageName, R.layout.widget_chats)
                val adapter = Intent(context, ChatsWidgetService::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    // Each widget gets its own adapter; the data URI is what tells the system they differ.
                    .setData(Uri.parse("zalo-widget://chats/$id"))
                views.setRemoteAdapter(R.id.widget_list, adapter)
                views.setEmptyView(R.id.widget_list, R.id.widget_empty)
                views.setTextViewText(R.id.widget_empty, WidgetLogic.emptyText(snapshot, options))

                val openApp = PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                views.setOnClickPendingIntent(R.id.widget_header, openApp)
                views.setOnClickPendingIntent(R.id.widget_empty, openApp)

                // One template for every row; each row fills in which chat it is. The template has to be mutable for that.
                val template = PendingIntent.getActivity(
                    context,
                    1,
                    MainActivity.openChatIntent(context, ThreadRef("", "")),
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                views.setPendingIntentTemplate(R.id.widget_list, template)
                manager.updateAppWidget(id, views)
            }
        }
    }
}
