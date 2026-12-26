package io.github.realtvop.pixelcardemulator

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.LayoutRes

private const val ActionPreviousCard = "io.github.realtvop.pixelcardemulator.action.PREVIOUS_CARD"
private const val ActionNextCard = "io.github.realtvop.pixelcardemulator.action.NEXT_CARD"
private const val ActionToggleSelected = "io.github.realtvop.pixelcardemulator.action.TOGGLE_SELECTED"
private val DotIds = intArrayOf(
    R.id.widget_dot_1,
    R.id.widget_dot_2,
    R.id.widget_dot_3,
    R.id.widget_dot_4,
    R.id.widget_dot_5,
    R.id.widget_dot_6,
    R.id.widget_dot_7,
)

/** One-row home screen widget. The arrows select a card and tapping the card turns emulation on or off. */
class CardRowWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        when (intent.action) {
            ActionPreviousCard -> selectCard(appContext, -1)
            ActionNextCard -> selectCard(appContext, 1)
            ActionToggleSelected -> toggleSelected(appContext)
            else -> super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetManager.updateAppWidget(appWidgetIds, buildViews(context, R.layout.widget_row))
    }

    private fun selectCard(context: Context, step: Int) {
        val cards = CardStore(context).loadCards()
        val selected = CardWidgets.loadSelectedCard(context, cards) ?: return
        val card = cards[(cards.indexOf(selected) + step).mod(cards.size)]
        CardWidgets.selectCard(context, card, activate = CardWidgets.isOn(context, cards))
    }

    private fun toggleSelected(context: Context) {
        val cards = CardStore(context).loadCards()
        val selected = CardWidgets.loadSelectedCard(context, cards) ?: return
        CardWidgets.switchCard(context, selected.takeIf { !CardWidgets.isOn(context, cards) })
    }

    companion object {
        internal fun buildViews(context: Context, @LayoutRes layout: Int): RemoteViews {
            val store = CardStore(context)
            val cards = store.loadCards()
            val active = cards.find { it.id == store.loadActiveCardId() }
            val selected = CardWidgets.loadSelectedCard(context, cards)
            val switching = CardWidgets.switching
            val highlighted = active != null && !switching
            val status = context.getString(
                when {
                    selected == null -> R.string.app_name
                    switching -> R.string.widget_switching
                    active != null -> R.string.active
                    else -> R.string.widget_tap_to_activate
                },
            )
            val arrowVisibility = if (cards.size > 1) View.VISIBLE else View.GONE

            return RemoteViews(context.packageName, layout).apply {
                setTextViewText(R.id.widget_title, selected?.name ?: context.getString(R.string.add_card))
                setTextViewText(R.id.widget_status, status)
                setDots(cards.size, cards.indexOf(selected))
                setCompoundButtonChecked(R.id.widget_icon, highlighted)
                // Also set in the layout, but the launcher would read that in the system language, not the app's.
                setContentDescription(R.id.widget_previous, context.getString(R.string.widget_previous_card))
                setContentDescription(R.id.widget_next, context.getString(R.string.widget_next_card))
                setViewVisibility(R.id.widget_previous, arrowVisibility)
                setViewVisibility(R.id.widget_next, arrowVisibility)
                setOnClickPendingIntent(R.id.widget_previous, broadcast(context, ActionPreviousCard))
                setOnClickPendingIntent(R.id.widget_next, broadcast(context, ActionNextCard))
                setOnClickPendingIntent(
                    R.id.widget_card,
                    if (selected != null) {
                        broadcast(context, ActionToggleSelected)
                    } else {
                        CardWidgets.openAppIntent(context)
                    },
                )
            }
        }

        /** Shows one dot per card. If they do not all fit, a smaller dot at an end means that more cards follow. */
        private fun RemoteViews.setDots(count: Int, selected: Int) {
            setViewVisibility(R.id.widget_dots, if (count > 1) View.VISIBLE else View.GONE)
            setContentDescription(R.id.widget_dots, "${selected + 1}/$count")
            val first = (selected - DotIds.size / 2).coerceIn(0, (count - DotIds.size).coerceAtLeast(0))
            DotIds.forEachIndexed { position, id ->
                val index = first + position
                val hidesMore = (position == 0 && first > 0) || (position == DotIds.lastIndex && index < count - 1)
                setViewVisibility(id, if (index < count) View.VISIBLE else View.GONE)
                setBoolean(id, "setEnabled", !hidesMore)
                setCompoundButtonChecked(id, index == selected)
            }
        }

        private fun broadcast(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, CardRowWidgetProvider::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
