package io.github.realtvop.pixelcardemulator

import android.Manifest
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import java.util.concurrent.Executors

private const val WidgetPreferences = "card_widget"
private const val SelectedCardKey = "selected_card"

private const val ActivationDelayMillis = 500L

/** Slightly longer than the row animations in res/drawable/widget_card_*_on.xml and widget_card_*_off.xml. */
private const val RowAnimationMillis = 500L

/** State and card switching shared by the home screen widgets. */
internal object CardWidgets {
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    /** True while a switch is waiting or running. */
    @Volatile
    var switching = false
        private set

    private var turningOn = false

    /** Goes up with every switch, so that an earlier one can tell it has been replaced. */
    @Volatile
    private var latestChoice = 0

    @Synchronized
    fun requestUpdate(context: Context) {
        val activeId = CardStore(context).loadActiveCardId()
        if (activeId != null && !switching) saveSelectedCardId(context, activeId)
        update(context, CardListWidgetProvider::class.java, CardListWidgetProvider::buildViews)
        update(context, CardRowWidgetProvider::class.java) {
            CardRowWidgetProvider.buildViews(it, R.layout.widget_row)
        }
        update(context, CardSquareWidgetProvider::class.java) {
            CardRowWidgetProvider.buildViews(it, R.layout.widget_square)
        }
    }

    fun requestUpdateAfterAnimation(context: Context) {
        mainHandler.postDelayed({ requestUpdate(context) }, RowAnimationMillis)
    }

    /**
     * The active card unless a switch is under way, else the card last selected in a widget or activated anywhere, else
     * the default card, else the first one.
     */
    fun loadSelectedCard(context: Context, cards: List<SavedCard>): SavedCard? {
        val store = CardStore(context)
        // The saved selection can be missing or stale, such as when the card was activated before an app update.
        val activeId = if (switching) null else store.loadActiveCardId()
        val preferences = context.getSharedPreferences(WidgetPreferences, Context.MODE_PRIVATE)
        val selectedId = preferences.getString(SelectedCardKey, null)
        val defaultId = store.loadDefaultCardId()
        return cards.find { it.id == activeId }
            ?: cards.find { it.id == selectedId }
            ?: cards.find { it.id == defaultId }
            ?: cards.firstOrNull()
    }

    private fun saveSelectedCardId(context: Context, id: String) {
        context.getSharedPreferences(WidgetPreferences, Context.MODE_PRIVATE)
            .edit()
            .putString(SelectedCardKey, id)
            .apply()
    }

    /** Whether emulation is on, or about to be once the current switch is done. */
    fun isOn(context: Context, cards: List<SavedCard>): Boolean {
        if (switching) return turningOn
        val activeId = CardStore(context).loadActiveCardId()
        return cards.any { it.id == activeId }
    }

    /**
     * Shows [card] as selected right away. If [activate] is set, it is activated after a short delay that restarts with
     * every call, so that stepping through several cards only activates the last one.
     */
    fun selectCard(context: Context, card: SavedCard, activate: Boolean) {
        saveSelectedCardId(context, card.id)
        if (activate) {
            startChoice(turnOn = true)
            mainHandler.postDelayed({ switchCard(context, card) }, ActivationDelayMillis)
        }
        requestUpdate(context)
    }

    /** Activates [target], or deactivates the active card if it is null. Waits for a switch that is already running. */
    fun switchCard(context: Context, target: SavedCard?) {
        val choice = startChoice(turnOn = target != null)
        requestUpdate(context)
        executor.execute {
            if (choice != latestChoice) return@execute
            val failure = runCatching {
                if (target?.id != CardStore(context).loadActiveCardId()) applyCard(context, target)
            }.exceptionOrNull()
            context.mainExecutor.execute { finishSwitch(context, choice, failure) }
        }
    }

    private fun startChoice(turnOn: Boolean): Int {
        mainHandler.removeCallbacksAndMessages(null)
        switching = true
        turningOn = turnOn
        return ++latestChoice
    }

    private fun finishSwitch(context: Context, choice: Int, failure: Throwable?) {
        if (failure == null) {
            NfcFieldReceiver.markSelectionCompleted(context)
            PixelCardTileService.requestTileUpdate(context)
        }
        // If a later switch has replaced this one, that one updates the widgets.
        if (choice == latestChoice) {
            switching = false
            requestUpdate(context)
            failure?.let { openApp(context, it) }
        }
    }

    fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun update(
        context: Context,
        provider: Class<out AppWidgetProvider>,
        buildViews: (Context) -> RemoteViews,
    ) {
        // Null on devices without widget support.
        val manager = context.getSystemService(AppWidgetManager::class.java) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(context, provider))
        if (ids.isNotEmpty()) manager.updateAppWidget(ids, buildViews(context))
    }

    private fun applyCard(context: Context, target: SavedCard?) {
        val store = CardStore(context)
        val emulator = NfcEmulationCoordinator(context)
        // Checked first, so that these failures do not trigger the rollback below.
        if (!hasSecureSettingsPermission(context)) {
            throw NfcEmulationException(context.getString(R.string.permission_required))
        }
        if (!emulator.isSupported) {
            throw NfcEmulationException(context.getString(R.string.uid_emulation_unsupported))
        }

        fun switchTo(card: SavedCard?) {
            if (card != null) emulator.activate(card.uid.hexToBytes()) else emulator.deactivate()
            store.saveActiveCardId(card?.id)
        }

        val previousId = store.loadActiveCardId()
        val previous = store.loadCards().find { it.id == previousId }
        try {
            switchTo(target)
        } catch (error: Throwable) {
            if (target != null) runCatching { switchTo(previous) }
            throw error
        }
    }

    /**
     * A widget cannot show dialogs, and some raw NCI devices need a foreground activity. The main screen asks for
     * permission and consent; anything else can be retried in the picker.
     */
    private fun openApp(context: Context, failure: Throwable) {
        val needsSetup = failure is ExperimentalRawConsentRequiredException || !hasSecureSettingsPermission(context)
        val target = if (needsSetup) MainActivity::class.java else CardPickerActivity::class.java
        runCatching { context.startActivity(Intent(context, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun hasSecureSettingsPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
}
