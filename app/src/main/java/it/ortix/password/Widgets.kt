// SPDX-License-Identifier: GPL-3.0-or-later
package it.ortix.password

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.kunzisoft.keepass.R
import com.kunzisoft.keepass.activities.FileDatabaseSelectActivity

open class OpenArchiveWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val label = if (this is ConflictWidget) {
            when (val n = context.ortixPrefs().getInt("lastCount", -1)) {
                -1 -> "Conflitti\nDa controllare"
                else -> "Ultimo controllo\n$n conflitti"
            }
        } else "Ortix Password\nApri archivio"
        val launch = Intent(context, FileDatabaseSelectActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        }
        val views = RemoteViews(context.packageName, R.layout.ortix_widget)
        views.setTextViewText(R.id.widget_text, label)
        views.setOnClickPendingIntent(R.id.widget_text,
            PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE))
        manager.updateAppWidget(ids, views)
    }
}

class ConflictWidget : OpenArchiveWidget()

internal fun updateConflictWidget(context: Context, count: Int) {
    context.ortixPrefs().edit().putInt("lastCount", count).apply()
    val manager = AppWidgetManager.getInstance(context)
    val ids = manager.getAppWidgetIds(ComponentName(context, ConflictWidget::class.java))
    if (ids.isNotEmpty()) ConflictWidget().onUpdate(context, manager, ids)
}
