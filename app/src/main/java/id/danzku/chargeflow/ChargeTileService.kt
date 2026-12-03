package id.danzku.chargeflow

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import java.util.concurrent.Executors

/**
 * Reads the same input_suspend node as MainActivity. No separate preference
 * is used for the enabled state, preventing the app and tile from drifting.
 */
class ChargeTileService : TileService() {

    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var listening = false

    // Poll only while the Quick Settings panel is showing this tile. This
    // also detects changes made by other root tools while the shade is open.
    private val refreshLoop = object : Runnable {
        override fun run() {
            if (!listening) return
            worker.execute {
                val snapshot = KernelBridge.readSnapshot()
                mainHandler.post {
                    renderTile(snapshot)
                    if (listening) mainHandler.postDelayed(this, 1500L)
                }
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        listening = true
        mainHandler.removeCallbacks(refreshLoop)
        mainHandler.post(refreshLoop)
    }

    override fun onStopListening() {
        listening = false
        mainHandler.removeCallbacks(refreshLoop)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val tile = qsTile ?: return
        tile.state = Tile.STATE_UNAVAILABLE
        tile.updateTile()

        worker.execute {
            val before = KernelBridge.readSnapshot()
            val current = before.bypassEnabled
            val result = if (current == null) {
                RootActionResult(
                    false,
                    "Node input_suspend tidak tersedia atau tidak dapat dibaca."
                )
            } else {
                KernelBridge.setBypass(enabled = !current)
            }
            val after = KernelBridge.readSnapshot()

            mainHandler.post {
                renderTile(after)
                if (!result.success) {
                    Toast.makeText(applicationContext, result.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onDestroy() {
        listening = false
        mainHandler.removeCallbacks(refreshLoop)
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun renderTile(snapshot: BatterySnapshot) {
        val tile = qsTile ?: return
        when (snapshot.inputSuspend?.trim()) {
            "1" -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = "Bypass ON"
                tile.contentDescription = "Bypass charging aktif"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Kernel flag aktif"
                    tile.stateDescription = "Aktif"
                }
            }
            "0" -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "Bypass OFF"
                tile.contentDescription = "Bypass charging nonaktif"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Pengisian normal"
                    tile.stateDescription = "Nonaktif"
                }
            }
            else -> {
                tile.state = Tile.STATE_UNAVAILABLE
                tile.label = "ChargeFlow"
                tile.contentDescription = "Node input_suspend tidak tersedia"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Tidak tersedia"
                    tile.stateDescription = "Tidak tersedia"
                }
            }
        }
        tile.updateTile()
    }
}
