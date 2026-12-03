package id.danzku.chargeflow

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The app and Quick Settings Tile use this single adapter so both read the
 * same kernel value. Passive telemetry reads do not invoke su or show a
 * superuser prompt. Root is requested only for an explicit user write.
 */
data class BatterySnapshot(
    val inputSuspend: String?,
    val status: String?,
    val currentNow: String?,
    val voltageNow: String?,
    val capacity: String?,
    val temperature: String?,
    val health: String?
) {
    val bypassEnabled: Boolean?
        get() = when (inputSuspend?.trim()) {
            "1" -> true
            "0" -> false
            else -> null
        }
}

data class RootActionResult(
    val success: Boolean,
    val message: String
)

object KernelBridge {
    const val INPUT_SUSPEND_NODE =
        "/sys/class/power_supply/battery/input_suspend"

    private const val BATTERY_DIR = "/sys/class/power_supply/battery"

    private fun readNode(name: String): String? {
        return try {
            val file = File("$BATTERY_DIR/$name")
            if (!file.exists() || !file.canRead()) null
            else file.readText().trim().takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    fun readSnapshot(): BatterySnapshot = BatterySnapshot(
        inputSuspend = readNode("input_suspend"),
        status = readNode("status"),
        currentNow = readNode("current_now"),
        voltageNow = readNode("voltage_now"),
        capacity = readNode("capacity"),
        temperature = readNode("temp"),
        health = readNode("health")
    )

    /**
     * Writes only the single, explicit input_suspend node. The requested
     * value is read back and must match before the action is reported as OK.
     */
    @Synchronized
    fun setBypass(enabled: Boolean): RootActionResult {
        val target = if (enabled) "1" else "0"
        val script = """
            set +e
            uid=${'$'}(id -u 2>/dev/null)
            if [ "${'$'}uid" != "0" ]; then
                echo "ERROR=ROOT_DENIED"
                exit 10
            fi

            node='$INPUT_SUSPEND_NODE'
            if [ ! -e "${'$'}node" ]; then
                echo "ERROR=NODE_MISSING"
                exit 11
            fi

            printf '%s\n' '$target' > "${'$'}node" 2>/dev/null
            write_rc=${'$'}?
            if [ "${'$'}write_rc" -ne 0 ]; then
                echo "ERROR=WRITE_FAILED"
                exit 12
            fi

            actual=${'$'}(cat "${'$'}node" 2>/dev/null | tr -d '\r\n')
            if [ "${'$'}actual" = '$target' ]; then
                echo "RESULT=OK"
                echo "VALUE=${'$'}actual"
                exit 0
            fi

            echo "ERROR=READBACK_MISMATCH"
            echo "VALUE=${'$'}actual"
            exit 13
        """.trimIndent()

        return try {
            val process = ProcessBuilder("su", "-c", script)
                .redirectErrorStream(true)
                .start()

            val finished = process.waitFor(25, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return RootActionResult(
                    success = false,
                    message = "Permintaan root melewati batas waktu. Periksa dialog root manager."
                )
            }

            val output = process.inputStream.bufferedReader().use { it.readText() }
            val lines = output.lineSequence().map { it.trim() }.toList()
            if (lines.any { it == "RESULT=OK" }) {
                RootActionResult(true, "Nilai kernel berhasil diubah dan diverifikasi.")
            } else {
                val error = lines.firstOrNull { it.startsWith("ERROR=") }
                    ?.substringAfter("ERROR=")
                val message = when (error) {
                    "ROOT_DENIED" -> "Akses root ditolak atau su tidak tersedia."
                    "NODE_MISSING" -> "Node input_suspend tidak ditemukan pada perangkat ini."
                    "WRITE_FAILED" -> "Kernel menolak penulisan ke input_suspend."
                    "READBACK_MISMATCH" -> "Nilai kernel tidak cocok setelah penulisan."
                    else -> "Perintah root gagal (exit ${process.exitValue()})."
                }
                RootActionResult(false, message)
            }
        } catch (_: java.io.IOException) {
            RootActionResult(false, "Perintah su tidak ditemukan. Pasang/aktifkan root manager.")
        } catch (e: Exception) {
            RootActionResult(false, "Operasi root gagal: ${e.message ?: "unknown error"}")
        }
    }
}
