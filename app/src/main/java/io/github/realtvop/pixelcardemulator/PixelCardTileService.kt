package io.github.realtvop.pixelcardemulator

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.util.concurrent.Executors

/** Quick Settings entry point for choosing or toggling a saved card. */
class PixelCardTileService : TileService() {
    private val store by lazy { CardStore(this) }
    private val emulator by lazy { NfcEmulationCoordinator(this) }
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        val cards = store.loadCards()
        if (cards.isEmpty()) {
            openActivity(MainActivity::class.java)
            return
        }

        val activeId = store.loadActiveCardId()?.takeIf { id -> cards.any { it.id == id } }

        if (activeId != null) {
            // A card is active: toggle off on the fly
            executor.execute {
                try {
                    emulator.deactivate()
                    store.saveActiveCardId(null)
                    mainHandler.post { updateTile() }
                } catch (_: Throwable) {
                    mainHandler.post { openActivity(CardPickerActivity::class.java) }
                }
            }
            return
        }

        // No card is active: activate the assigned / default card on the fly
        val defaultId = store.loadDefaultCardId()
        val targetCard = cards.find { it.id == defaultId }
            ?: if (cards.size == 1) cards.first() else null

        if (targetCard != null) {
            executor.execute {
                try {
                    emulator.activate(targetCard.uid.hexToBytes())
                    store.saveActiveCardId(targetCard.id)
                    mainHandler.post { updateTile() }
                } catch (_: Throwable) {
                    mainHandler.post { openActivity(CardPickerActivity::class.java) }
                }
            }
        } else {
            // Multiple cards and none set as default: open picker to choose
            openActivity(CardPickerActivity::class.java)
        }
    }

    private fun openActivity(cls: Class<*>) {
        val intent = Intent(this, cls).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        startActivityAndCollapse(pendingIntent)
    }

    private fun updateTile() {
        val cards = store.loadCards()
        val activeId = store.loadActiveCardId()
            ?.takeIf { id -> cards.any { it.id == id } }
        val activeCard = cards.find { it.id == activeId }
        val defaultId = store.loadDefaultCardId()
        val defaultCard = cards.find { it.id == defaultId }
            ?: if (cards.size == 1) cards.firstOrNull() else null

        qsTile?.apply {
            state = if (activeCard != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = getString(R.string.app_name)
            subtitle = activeCard?.name
                ?: defaultCard?.name
                ?: getString(R.string.no_active_card)
            icon = Icon.createWithResource(this@PixelCardTileService, R.drawable.ic_contactless)
            updateTile()
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        fun requestTileUpdate(context: Context) {
            requestListeningState(
                context,
                ComponentName(context, PixelCardTileService::class.java),
            )
        }
    }
}
