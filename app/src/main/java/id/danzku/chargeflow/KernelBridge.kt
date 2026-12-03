package id.danzku.chargeflow

import java.util.concurrent.TimeUnit

/**
 * Shared root bridge for both the app dashboard and the Quick Settings Tile.
 *
 * IMPORTANT: Android's app UID cannot be assumed to read power-supply sysfs.
 * All telemetry reads therefore go through one explicit, read-only su command.
 * The only write is the allow-listed input_suspend node.
 */
data class BatterySnapshot(
    val inputSuspend: String?,
    val status: String?,
    val currentNow: String?,
    val voltageNow: String?,
    val capacity: String?,
    val temperature: String?,
    val health: String?,
    val rootAvailable: Boolean,
    val readError: String? = null
) {
    val bypassEnabled: Boolean?
        get() = when (inputSuspend?.trim()) {
            "1" -> true
            "0" -> false
            else -> null
        }

    companion object {
        fun unavailable(error: String) = BatterySnapshot(
            inputSuspend = null,
            status = null,
            currentNow = null,
            voltageNow = null,
            capacity = null,
            temperature = null,
            health = null,
            rootAvailable = false,
            readError = error
        )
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
    private const val ROOT_TIMEOUT_SECONDS = 20L

    /**
     * Read kernel telemetry as root in one su process. This avoids the
     * previous chicken-and-egg bug where the unprivileged UI read returned
     * null and disabled the switch before the app could request root.
     */
    @Synchronized
    fun readSnapshot(): BatterySnapshot {
        val script = """
            uid=${'$'}(id -u 2>/dev/null)
            if [ "${'$'}uid" != "0" ]; then
                echo "ERROR=ROOT_DENIED"
                exit 10
            fi

            base='$BATTERY_DIR'
            node="${'$'}base/input_suspend"
            if [ ! -e "${'$'}node" ]; then
                echo "ERROR=NODE_MISSING"
                exit 11
            fi

            read_one() {
                path="${'$'}1"
                if [ -r "${'$'}path" ]; then
                    cat "${'
                else
                    printf 'NA'
                fi
            }

            printf 'INPUT_SUSPEND=%s\n' "${'$'}(read_one "${'$'}base/input_suspend")"
            printf 'STATUS=%s\n' "${'$'}(read_one "${'$'}base/status")"
            printf 'CURRENT_NOW=%s\n' "${'$'}(read_one "${'$'}base/current_now")"
            printf 'VOLTAGE_NOW=%s\n' "${'$'}(read_one "${'$'}base/voltage_now")"
            printf 'CAPACITY=%s\n' "${'$'}(read_one "${'$'}base/capacity")"
            printf 'TEMP=%s\n' "${'$'}(read_one "${'$'}base/temp")"
            printf 'HEALTH=%s\n' "${'$'}(read_one "${'$'}base/health")"
            echo "ROOT=OK"
        """.trimIndent()

        return try {
            val process = ProcessBuilder("su", "-c", script)
                .redirectErrorStream(true)
                .start()

            val finished = process.waitFor(ROOT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return BatterySnapshot.unavailable(
                    "Permintaan root belum dijawab atau melewati batas waktu."
                )
            }

            val output = process.inputStream.bufferedReader().use { it.readText() }
            val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val error = lines.firstOrNull { it.startsWith("ERROR=") }
                ?.substringAfter("ERROR=")

            when (error) {
                "ROOT_DENIED" -> return BatterySnapshot.unavailable(
                    "Akses root ditolak. Izinkan ChargeFlow di SuperSU lalu refresh."
                )
                "NODE_MISSING" -> return BatterySnapshot.unavailable(
                    "Node $INPUT_SUSPEND_NODE tidak ditemukan pada kernel ini."
                )
            }

            if (process.exitValue() != 0 || lines.none { it == "ROOT=OK" }) {
                return BatterySnapshot.unavailable(
                    "Pembacaan kernel melalui su gagal. Periksa izin SuperUser ChargeFlow."
                )
            }

            fun value(key: String): String? {
                val raw = lines.firstOrNull { it.startsWith("$key=") }
                    ?.substringAfter("=")
                    ?.trim()
                return raw?.takeIf { it.isNotEmpty() && it != "NA" }
            }

            BatterySnapshot(
                inputSuspend = value("INPUT_SUSPEND"),
                status = value("STATUS"),
                currentNow = value("CURRENT_NOW"),
                voltageNow = value("VOLTAGE_NOW"),
                capacity = value("CAPACITY"),
                temperature = value("TEMP"),
                health = value("HEALTH"),
                rootAvailable = true,
                readError = null
            )
        } catch (_: java.io.IOException) {
            BatterySnapshot.unavailable(
                "Perintah su tidak ditemukan. Periksa instalasi root manager."
            )
        } catch (e: Exception) {
            BatterySnapshot.unavailable(
                "Gagal membaca kernel: ${e.message ?: "unknown error"}"
            )
        }
    }

    /**
     * Writes only the single, explicit input_suspend node. The requested
     * value is read back and must match before the action is reported as OK.
     */
    @Synchronized
    fun setBypass(enabled: Boolean): RootActionResult {
        val target = if (enabled) "1" else "0"
        val script = """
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

            actual=${'$'}(cat "${')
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
                    "ROOT_DENIED" -> "Akses root ditolak oleh root manager."
                    "NODE_MISSING" -> "Node input_suspend tidak ditemukan pada perangkat ini."
                    "WRITE_FAILED" -> "Kernel menolak penulisan ke input_suspend."
                    "READBACK_MISMATCH" -> "Nilai kernel tidak cocok setelah penulisan."
                    else -> "Perintah root gagal (exit ${process.exitValue()})."
                }
                RootActionResult(false, message)
            }
        } catch (_: java.io.IOException) {
            RootActionResult(false, "Perintah su tidak ditemukan. Periksa root manager.")
        } catch (e: Exception) {
            RootActionResult(false, "Operasi root gagal: ${e.message ?: "unknown error"}")
        }
    }
}
}path" 2>/dev/null
                else
                    printf 'NA'
                fi
            }

            printf 'INPUT_SUSPEND=%s\n' "${'$'}(read_one "${'$'}base/input_suspend")"
            printf 'STATUS=%s\n' "${'$'}(read_one "${'$'}base/status")"
            printf 'CURRENT_NOW=%s\n' "${'$'}(read_one "${'$'}base/current_now")"
            printf 'VOLTAGE_NOW=%s\n' "${'$'}(read_one "${'$'}base/voltage_now")"
            printf 'CAPACITY=%s\n' "${'$'}(read_one "${'$'}base/capacity")"
            printf 'TEMP=%s\n' "${'$'}(read_one "${'$'}base/temp")"
            printf 'HEALTH=%s\n' "${'$'}(read_one "${'$'}base/health")"
            echo "ROOT=OK"
        """.trimIndent()

        return try {
            val process = ProcessBuilder("su", "-c", script)
                .redirectErrorStream(true)
                .start()

            val finished = process.waitFor(ROOT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return BatterySnapshot.unavailable(
                    "Permintaan root belum dijawab atau melewati batas waktu."
                )
            }

            val output = process.inputStream.bufferedReader().use { it.readText() }
            val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val error = lines.firstOrNull { it.startsWith("ERROR=") }
                ?.substringAfter("ERROR=")

            when (error) {
                "ROOT_DENIED" -> return BatterySnapshot.unavailable(
                    "Akses root ditolak. Izinkan ChargeFlow di SuperSU lalu refresh."
                )
                "NODE_MISSING" -> return BatterySnapshot.unavailable(
                    "Node $INPUT_SUSPEND_NODE tidak ditemukan pada kernel ini."
                )
            }

            if (process.exitValue() != 0 || lines.none { it == "ROOT=OK" }) {
                return BatterySnapshot.unavailable(
                    "Pembacaan kernel melalui su gagal. Periksa izin SuperUser ChargeFlow."
                )
            }

            fun value(key: String): String? {
                val raw = lines.firstOrNull { it.startsWith("$key=") }
                    ?.substringAfter("=")
                    ?.trim()
                return raw?.takeIf { it.isNotEmpty() && it != "NA" }
            }

            BatterySnapshot(
                inputSuspend = value("INPUT_SUSPEND"),
                status = value("STATUS"),
                currentNow = value("CURRENT_NOW"),
                voltageNow = value("VOLTAGE_NOW"),
                capacity = value("CAPACITY"),
                temperature = value("TEMP"),
                health = value("HEALTH"),
                rootAvailable = true,
                readError = null
            )
        } catch (_: java.io.IOException) {
            BatterySnapshot.unavailable(
                "Perintah su tidak ditemukan. Periksa instalasi root manager."
            )
        } catch (e: Exception) {
            BatterySnapshot.unavailable(
                "Gagal membaca kernel: ${e.message ?: "unknown error"}"
            )
        }
    }

    /**
     * Writes only the single, explicit input_suspend node. The requested
     * value is read back and must match before the action is reported as OK.
     */
    @Synchronized
    fun setBypass(enabled: Boolean): RootActionResult {
        val target = if (enabled) "1" else "0"
        val script = """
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
                    "ROOT_DENIED" -> "Akses root ditolak oleh root manager."
                    "NODE_MISSING" -> "Node input_suspend tidak ditemukan pada perangkat ini."
                    "WRITE_FAILED" -> "Kernel menolak penulisan ke input_suspend."
                    "READBACK_MISMATCH" -> "Nilai kernel tidak cocok setelah penulisan."
                    else -> "Perintah root gagal (exit ${process.exitValue()})."
                }
                RootActionResult(false, message)
            }
        } catch (_: java.io.IOException) {
            RootActionResult(false, "Perintah su tidak ditemukan. Periksa root manager.")
        } catch (e: Exception) {
            RootActionResult(false, "Operasi root gagal: ${e.message ?: "unknown error"}")
        }
    }
}
}node" 2>/dev/null)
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
                    "ROOT_DENIED" -> "Akses root ditolak oleh root manager."
                    "NODE_MISSING" -> "Node input_suspend tidak ditemukan pada perangkat ini."
                    "WRITE_FAILED" -> "Kernel menolak penulisan ke input_suspend."
                    "READBACK_MISMATCH" -> "Nilai kernel tidak cocok setelah penulisan."
                    else -> "Perintah root gagal (exit ${process.exitValue()})."
                }
                RootActionResult(false, message)
            }
        } catch (_: java.io.IOException) {
            RootActionResult(false, "Perintah su tidak ditemukan. Periksa root manager.")
        } catch (e: Exception) {
            RootActionResult(false, "Operasi root gagal: ${e.message ?: "unknown error"}")
        }
    }
}
}path" 2>/dev/null
                else
                    printf 'NA'
                fi
            }

            printf 'INPUT_SUSPEND=%s\n' "${'$'}(read_one "${'$'}base/input_suspend")"
            printf 'STATUS=%s\n' "${'$'}(read_one "${'$'}base/status")"
            printf 'CURRENT_NOW=%s\n' "${'$'}(read_one "${'$'}base/current_now")"
            printf 'VOLTAGE_NOW=%s\n' "${'$'}(read_one "${'$'}base/voltage_now")"
            printf 'CAPACITY=%s\n' "${'$'}(read_one "${'$'}base/capacity")"
            printf 'TEMP=%s\n' "${'$'}(read_one "${'$'}base/temp")"
            printf 'HEALTH=%s\n' "${'$'}(read_one "${'$'}base/health")"
            echo "ROOT=OK"
        """.trimIndent()

        return try {
            val process = ProcessBuilder("su", "-c", script)
                .redirectErrorStream(true)
                .start()

            val finished = process.waitFor(ROOT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return BatterySnapshot.unavailable(
                    "Permintaan root belum dijawab atau melewati batas waktu."
                )
            }

            val output = process.inputStream.bufferedReader().use { it.readText() }
            val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val error = lines.firstOrNull { it.startsWith("ERROR=") }
                ?.substringAfter("ERROR=")

            when (error) {
                "ROOT_DENIED" -> return BatterySnapshot.unavailable(
                    "Akses root ditolak. Izinkan ChargeFlow di SuperSU lalu refresh."
                )
                "NODE_MISSING" -> return BatterySnapshot.unavailable(
                    "Node $INPUT_SUSPEND_NODE tidak ditemukan pada kernel ini."
                )
            }

            if (process.exitValue() != 0 || lines.none { it == "ROOT=OK" }) {
                return BatterySnapshot.unavailable(
                    "Pembacaan kernel melalui su gagal. Periksa izin SuperUser ChargeFlow."
                )
            }

            fun value(key: String): String? {
                val raw = lines.firstOrNull { it.startsWith("$key=") }
                    ?.substringAfter("=")
                    ?.trim()
                return raw?.takeIf { it.isNotEmpty() && it != "NA" }
            }

            BatterySnapshot(
                inputSuspend = value("INPUT_SUSPEND"),
                status = value("STATUS"),
                currentNow = value("CURRENT_NOW"),
                voltageNow = value("VOLTAGE_NOW"),
                capacity = value("CAPACITY"),
                temperature = value("TEMP"),
                health = value("HEALTH"),
                rootAvailable = true,
                readError = null
            )
        } catch (_: java.io.IOException) {
            BatterySnapshot.unavailable(
                "Perintah su tidak ditemukan. Periksa instalasi root manager."
            )
        } catch (e: Exception) {
            BatterySnapshot.unavailable(
                "Gagal membaca kernel: ${e.message ?: "unknown error"}"
            )
        }
    }

    /**
     * Writes only the single, explicit input_suspend node. The requested
     * value is read back and must match before the action is reported as OK.
     */
    @Synchronized
    fun setBypass(enabled: Boolean): RootActionResult {
        val target = if (enabled) "1" else "0"
        val script = """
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
                    "ROOT_DENIED" -> "Akses root ditolak oleh root manager."
                    "NODE_MISSING" -> "Node input_suspend tidak ditemukan pada perangkat ini."
                    "WRITE_FAILED" -> "Kernel menolak penulisan ke input_suspend."
                    "READBACK_MISMATCH" -> "Nilai kernel tidak cocok setelah penulisan."
                    else -> "Perintah root gagal (exit ${process.exitValue()})."
                }
                RootActionResult(false, message)
            }
        } catch (_: java.io.IOException) {
            RootActionResult(false, "Perintah su tidak ditemukan. Periksa root manager.")
        } catch (e: Exception) {
            RootActionResult(false, "Operasi root gagal: ${e.message ?: "unknown error"}")
        }
    }
}
