package io.github.realtvop.pixelcardemulator

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

private const val ActionToggleCard = "io.github.realtvop.pixelcardemulator.action.TOGGLE_CARD"
private const val ExtraCardId = "card_id"

/** Home screen widget that lists the saved cards. Tapping one activates it, or deactivates it if it is active. */
class CardListWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ActionToggleCard) {
            toggleCard(context.applicationContext, intent.getStringExtra(ExtraCardId))
        } else {
            super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetManager.updateAppWidget(appWidgetIds, buildViews(context))
    }

    private fun toggleCard(context: Context, id: String?) {
        val store = CardStore(context)
        val card = store.loadCards().find { it.id == id } ?: return
        if (card.id == store.loadActiveCardId() && !CardWidgets.switching) {
            CardWidgets.switchCard(context, null)
        } else {
            CardWidgets.selectCard(context, card, activate = true)
        }
    }

    companion object {
        /** The card highlighted by the last [buildViews], to animate only the rows that change. */
        private var drawnCardId: String? = null

        /** False in a new process, which does not know what the widgets show. */
        private var drawn = false

        @Synchronized
        internal fun buildViews(context: Context): RemoteViews {
            val store = CardStore(context)
            val cards = store.loadCards()
            val switching = CardWidgets.switching
            val shownCard = if (switching) {
                CardWidgets.loadSelectedCard(context, cards)
            } else {
                cards.find { it.id == store.loadActiveCardId() }
            }
            val highlighted = shownCard != null && !switching
            val previousId = if (drawn) drawnCardId else store.loadActiveCardId()
            drawn = true
            drawnCardId = shownCard?.id

            val items = RemoteViews.RemoteCollectionItems.Builder()
                .setHasStableIds(true)
                .setViewTypeCount(3) // The three layouts of buildRow.
            cards.forEach { card ->
                val active = card == shownCard
                val changed = active != (card.id == previousId)
                items.addItem(card.id.hashCode().toLong(), buildRow(context, card, active, changed))
            }
            // Launchers repeat the animation whenever they recreate an animated row, so switch to plain rows after it.
            if (drawnCardId != previousId) CardWidgets.requestUpdateAfterAnimation(context)

            // Mutable so that each row can fill in its card id.
            val toggleCard = PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, CardListWidgetProvider::class.java).setAction(ActionToggleCard),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            val openApp = CardWidgets.openAppIntent(context)

            return RemoteViews(context.packageName, R.layout.widget_cards).apply {
                setTextViewText(R.id.widget_title, shownCard?.name ?: context.getString(R.string.no_active_card))
                setTextViewText(
                    R.id.widget_status,
                    context.getString(if (switching) R.string.widget_switching else R.string.app_name),
                )
                setCompoundButtonChecked(R.id.widget_icon, highlighted)
                setTextViewText(R.id.widget_empty, context.getString(R.string.add_card))
                setViewVisibility(R.id.widget_list, if (cards.isEmpty()) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.widget_empty, if (cards.isEmpty()) View.VISIBLE else View.GONE)
                setOnClickPendingIntent(R.id.widget_header, openApp)
                setOnClickPendingIntent(R.id.widget_empty, openApp)
                setRemoteAdapter(R.id.widget_list, items.build())
                setPendingIntentTemplate(R.id.widget_list, toggleCard)
            }
        }

        private fun buildRow(context: Context, card: SavedCard, active: Boolean, changed: Boolean): RemoteViews {
            val layout = when {
                !changed -> R.layout.widget_card_row
                active -> R.layout.widget_card_row_on
                else -> R.layout.widget_card_row_off
            }
            val name = if (changed) R.id.widget_card_name else R.id.widget_card
            return RemoteViews(context.packageName, layout).apply {
                setTextViewText(name, card.name)
                setTextViewCompoundDrawablesRelative(name, 0, 0, if (active) R.drawable.widget_card_waves else 0, 0)
                if (!changed) setCompoundButtonChecked(R.id.widget_card, active)
                setOnClickFillInIntent(R.id.widget_card, Intent().putExtra(ExtraCardId, card.id))
            }
        }
    }
}
