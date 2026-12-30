package com.sirr.vault

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Transparent, resizable launcher widget used as the private entry point. */
class SecretWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { id ->
            val intent = Intent(context, TapGateActivity::class.java).apply {
                action = ACTION_OPEN_GATE
                putExtra(TapGateActivity.EXTRA_INITIAL_TAP, true)
            }
            val pending = PendingIntent.getActivity(
                context,
                id,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val views = RemoteViews(context.packageName, R.layout.widget_secret_touch).apply {
                setOnClickPendingIntent(R.id.secret_touch_area, pending)
            }
            manager.updateAppWidget(id, views)
        }
    }

    companion object {
        const val ACTION_OPEN_GATE = "com.sirr.vault.OPEN_SECRET_GATE"
        fun component(context: Context) =
            ComponentName(context, SecretWidgetProvider::class.java)
    }
}
