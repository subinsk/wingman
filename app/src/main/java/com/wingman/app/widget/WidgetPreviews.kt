package com.wingman.app.widget

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.collection.intSetOf
import androidx.core.content.edit
import androidx.glance.appwidget.GlanceAppWidgetManager

/**
 * Publishes the widget picker's generated preview ([WingmanWidget.providePreview]) on Android 15+. Older
 * versions use the static `previewImage`. The system rate-limits this (about twice an hour), so it's sent
 * once per installed build: the key is the package's last update time.
 */
object WidgetPreviews {
    private const val PREFS = "widget"
    private const val KEY_PUBLISHED_FOR = "previewPublishedFor"

    suspend fun publishIfNeeded(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val build = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_PUBLISHED_FOR, 0L) == build) return
        val homeScreen = intSetOf(AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
        val result = GlanceAppWidgetManager(context).setWidgetPreviews(WingmanWidgetReceiver::class, homeScreen)
        if (result == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS) {
            prefs.edit { putLong(KEY_PUBLISHED_FOR, build) }
            Log.i(TAG, "Published the widget preview")
        } else {
            Log.i(TAG, "Widget preview rate-limited; trying again on a later start")
        }
    }
}
