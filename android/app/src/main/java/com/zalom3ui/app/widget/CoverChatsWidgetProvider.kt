package com.zalom3ui.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context

/**
 * Cover-screen variant of [ChatsWidgetProvider] for flippable displays (e.g. Galaxy Z Flip Flex Window).
 * Delegates snapshot rendering and click handling behavior to [ChatsWidgetProvider].
 */
class CoverChatsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        ChatsWidgetProvider.update(context, appWidgetManager, appWidgetIds)
        WidgetSync.onWidgetsAdded(context)
    }
}
