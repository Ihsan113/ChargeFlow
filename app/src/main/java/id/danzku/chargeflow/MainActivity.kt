package id.danzku.chargeflow

import android.app.Activity
import android.content.ComponentName
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var modeTitle: TextView
    private lateinit var modeDetail: TextView
    private lateinit var rootInfo: TextView
    private lateinit var modeSwitch: Switch
    private lateinit var currentValue: TextView
    private lateinit var voltageValue: TextView
    private lateinit var capacityValue: TextView
    private lateinit var temperatureValue: TextView
    private lateinit var batteryStatus: TextView

    private var rendering = false
    private var busy = false
    private var rootMessage = "Memeriksa akses SuperUser…"

    private val refreshLoop = object : Runnable {
        override fun run() {
            refreshSnapshot()
            handler.postDelayed(this, 3000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(244, 247, 250)
        window.navigationBarColor = Color.rgb(244, 247, 250)
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        setContentView(buildDashboard())
        refreshSnapshot()
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(refreshLoop)
        handler.post(refreshLoop)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshLoop)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refreshLoop)
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun buildDashboard(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(244, 247, 250))
            isFillViewport = true
            clipToPadding = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(28))
        }
        scroll.addView(
            content,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_chargeflow)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        header.addView(logo, LinearLayout.LayoutParams(dp(54), dp(54)))
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        heading.addView(text("ChargeFlow", 23f, DARK, true))
        heading.addView(text("CHARGING CONTROL", 10f, MUTED, true))
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(header, marginBottom(22))

        val controlCard = card()
        controlCard.addView(text("CONTROL CENTER", 11f, MUTED, true))
        val controlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(16), 0, dp(8))
        }
        val modeLabels = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        modeTitle = text("Memuat status…", 25f, DARK, true)
        modeDetail = text("Membaca status kernel", 13f, MUTED, false).apply {
            setPadding(0, dp(5), 0, 0)
        }
        modeLabels.addView(modeTitle)
        modeLabels.addView(modeDetail)
        controlRow.addView(modeLabels, LinearLayout.LayoutParams(0, -2, 1f))

        modeSwitch = Switch(this).apply {
            contentDescription = "Aktifkan atau nonaktifkan bypass charging"
            isEnabled = false
        }
        controlRow.addView(modeSwitch, LinearLayout.LayoutParams(-2, -2))
        controlCard.addView(controlRow)
        rootInfo = text(rootMessage, 12f, MUTED, false).apply {
            setPadding(0, dp(8), 0, 0)
        }
        controlCard.addView(rootInfo)
        content.addView(controlCard, marginBottom(14))

        val batteryCard = card()
        batteryCard.addView(text("BATTERY STATUS", 11f, MUTED, true))
        val rowOne = metricRow()
        val rowTwo = metricRow()
        currentValue = addMetric(rowOne, "ARUS BATERAI", "—")
        voltageValue = addMetric(rowOne, "TEGANGAN", "—")
        capacityValue = addMetric(rowTwo, "KAPASITAS", "—")
        temperatureValue = addMetric(rowTwo, "SUHU", "—")
        batteryCard.addView(rowOne, marginTop(14))
        batteryCard.addView(rowTwo, marginTop(9))
        batteryStatus = text("Status: —", 12f, MUTED, false).apply {
            setPadding(0, dp(13), 0, 0)
        }
        batteryCard.addView(batteryStatus)
        content.addView(batteryCard, marginBottom(14))

        val tileCard = card()
        tileCard.addView(text("QUICK SETTINGS TILE", 11f, MUTED, true))
        tileCard.addView(
            text(
                "Tambahkan tile ChargeFlow dari tombol edit/pensil pada panel Quick Settings Android. Tile dan aplikasi membaca nilai input_suspend yang sama, jadi statusnya mengikuti kondisi kernel.",
                13f,
                DARK,
                false
            ).apply { setPadding(0, dp(10), 0, 0) }
        )
        content.addView(tileCard, marginBottom(14))

        val noteCard = card()
        noteCard.addView(text("CATATAN KERNEL", 11f, MUTED, true))
        noteCard.addView(
            text(
                "ChargeFlow mengubah node input_suspend perangkat. Efek sebenarnya bergantung pada implementasi kernel dan tidak otomatis membuktikan jalur daya adapter langsung memasok sistem. Pantau suhu dan arus pada perangkat Anda.",
                12f,
                MUTED,
                false
            ).apply { setPadding(0, dp(9), 0, 0) }
        )
        content.addView(noteCard, marginBottom(14))

        val refresh = text("Refresh status", 14f, TEAL_DARK, true).apply {
            gravity = Gravity.CENTER
            background = rounded(Color.WHITE, dp(18).toFloat())
            setPadding(dp(18), dp(13), dp(18), dp(13))
            setOnClickListener { refreshSnapshot() }
        }
        content.addView(refresh, LinearLayout.LayoutParams(-1, -2))

        modeSwitch.setOnCheckedChangeListener { _, checked ->
            if (!rendering && !busy) changeMode(checked)
        }

        return scroll
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = rounded(Color.WHITE, dp(22).toFloat())
        elevation = dp(1).toFloat()
    }

    private fun metricRow(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun addMetric(row: LinearLayout, title: String, initial: String): TextView {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(10), dp(12))
            background = rounded(Color.rgb(246, 248, 250), dp(16).toFloat())
        }
        box.addView(text(title, 9f, MUTED, true))
        val value = text(initial, 19f, DARK, true).apply {
            setPadding(0, dp(7), 0, 0)
            maxLines = 1
        }
        box.addView(value)
        val params = LinearLayout.LayoutParams(0, -2, 1f)
        params.marginEnd = dp(8)
        row.addView(box, params)
        return value
    }

    private fun text(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean
    ): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        includeFontPadding = false
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun rounded(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }

    private fun marginBottom(value: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(value) }

    private fun marginTop(value: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(value) }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private fun refreshSnapshot() {
        if (busy) return
        worker.execute {
            val snapshot = KernelBridge.readSnapshot()
            runOnUiThread { render(snapshot) }
        }
    }

    private fun render(snapshot: BatterySnapshot) {
        rendering = true
        if (snapshot.rootAvailable && rootMessage == "Memeriksa akses SuperUser…") {
            rootMessage = "SuperUser aktif · status dibaca langsung dari kernel."
        }
        val nodeValue = snapshot.inputSuspend?.trim()
        val enabled = nodeValue == "1"

        when {
            !snapshot.rootAvailable &&
                snapshot.readError?.contains("tidak ditemukan") == true -> {
                modeTitle.text = "Node tidak ditemukan"
                modeTitle.setTextColor(DARK)
                modeDetail.text = "Kernel tidak menyediakan input_suspend"
            }
            !snapshot.rootAvailable -> {
                modeTitle.text = "Akses root diperlukan"
                modeTitle.setTextColor(DARK)
                modeDetail.text = "Izinkan ChargeFlow di SuperSU, lalu refresh"
            }
            nodeValue == "1" -> {
                modeTitle.text = "Bypass aktif"
                modeTitle.setTextColor(TEAL_DARK)
                modeDetail.text = "input_suspend = 1"
            }
            nodeValue == "0" -> {
                modeTitle.text = "Pengisian normal"
                modeTitle.setTextColor(DARK)
                modeDetail.text = "input_suspend = 0"
            }
            else -> {
                modeTitle.text = "Nilai kernel tidak valid"
                modeTitle.setTextColor(DARK)
                modeDetail.text = "Nilai input_suspend bukan 0 atau 1"
            }
        }

        modeSwitch.isChecked = enabled
        modeSwitch.isEnabled =
            !busy && snapshot.rootAvailable && (nodeValue == "0" || nodeValue == "1")
        rootInfo.text = when {
            !snapshot.rootAvailable -> snapshot.readError ?: "Akses root belum tersedia."
            snapshot.readError != null -> snapshot.readError
            else -> rootMessage
        }

        currentValue.text = formatCurrent(snapshot.currentNow)
        voltageValue.text = formatVoltage(snapshot.voltageNow)
        capacityValue.text = snapshot.capacity?.toIntOrNull()
            ?.let { "$it%" } ?: "—"
        temperatureValue.text = formatTemperature(snapshot.temperature)
        val status = snapshot.status?.replaceFirstChar { it.uppercase() } ?: "—"
        val health = snapshot.health?.replaceFirstChar { it.uppercase() } ?: "—"
        batteryStatus.text = "Status: $status   •   Health: $health"

        rendering = false
    }

    private fun formatCurrent(raw: String?): String {
        val value = raw?.toDoubleOrNull() ?: return "—"
        return String.format(Locale.US, "%.0f mA", value / 1000.0)
    }

    private fun formatVoltage(raw: String?): String {
        val value = raw?.toDoubleOrNull() ?: return "—"
        return String.format(Locale.US, "%.0f mV", value / 1000.0)
    }

    private fun formatTemperature(raw: String?): String {
        val value = raw?.toDoubleOrNull() ?: return "—"
        return String.format(Locale.US, "%.1f °C", value / 10.0)
    }

    private fun changeMode(enabled: Boolean) {
        busy = true
        modeSwitch.isEnabled = false
        modeDetail.text = "Meminta izin root dan memverifikasi node…"
        rootInfo.text = "Periksa dialog dari SuperSU/Magisk/KernelSU."
        worker.execute {
            val result = KernelBridge.setBypass(enabled)
            val snapshot = KernelBridge.readSnapshot()
            runOnUiThread {
                busy = false
                rootMessage = if (result.success) {
                    "Root: perintah berhasil dan nilai kernel sudah diverifikasi."
                } else {
                    result.message
                }
                render(snapshot)
                if (!result.success) {
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                }
                requestTileRefresh()
            }
        }
    }

    private fun requestTileRefresh() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                TileService.requestListeningState(
                    this,
                    ComponentName(this, ChargeTileService::class.java)
                )
            } catch (_: Exception) {
                // The tile refreshes again when the Quick Settings panel opens.
            }
        }
    }

    companion object {
        private val DARK = Color.rgb(24, 35, 52)
        private val MUTED = Color.rgb(112, 124, 139)
        private val TEAL_DARK = Color.rgb(0, 137, 116)
    }
}
