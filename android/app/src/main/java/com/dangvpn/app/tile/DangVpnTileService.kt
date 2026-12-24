package com.dangvpn.app.tile

import android.net.VpnService
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.dangvpn.app.vpn.DangVpnService
import com.dangvpn.app.vpn.TunnelStatus
import com.dangvpn.app.vpn.VpnState

class DangVpnTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        if (VpnState.isRunning()) {
            DangVpnService.stop(this)
        } else {
            if (VpnService.prepare(this) == null) {
                DangVpnService.start(this)
            }
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val snap = VpnState.snapshot.value
        tile.state = when (snap.status) {
            TunnelStatus.CONNECTED -> Tile.STATE_ACTIVE
            TunnelStatus.CONNECTING -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.label = if (snap.status == TunnelStatus.CONNECTED && snap.activeProfileName.isNotBlank()) {
            snap.activeProfileName
        } else {
            "DangVPN"
        }
        tile.updateTile()
    }
}
