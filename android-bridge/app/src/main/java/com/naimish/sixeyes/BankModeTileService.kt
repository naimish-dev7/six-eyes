package com.naimish.sixeyes

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * 1-Tap Quick Settings Tile: "PAUSE FOR BANKING" / "RESUME 6-EYES"
 */
class BankModeTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        BankShield.load(this)
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        BankShield.toggle(this)
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val paused = BankShield.isPaused
        tile.state = if (paused) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (paused) "BANK SAFE (PAUSED)" else "PAUSE FOR BANKING"
        tile.subtitle = if (paused) "Tap to resume Six-Eyes" else "Stop overlay & cam"
        tile.updateTile()
    }
}
