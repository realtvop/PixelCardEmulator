package io.github.realtvop.pixelcardemulator

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context

/** 2×2 version of [CardRowWidgetProvider]. Its taps are sent to that provider too, so it only has to draw. */
class CardSquareWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetManager.updateAppWidget(
            appWidgetIds,
            CardRowWidgetProvider.buildViews(context, R.layout.widget_square),
        )
    }
}
