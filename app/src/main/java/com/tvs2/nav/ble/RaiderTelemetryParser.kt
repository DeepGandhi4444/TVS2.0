package com.tvs2.nav.ble

import androidx.compose.runtime.Immutable

enum class ClusterSwitchAction {
    ACCEPT_CALL,
    REJECT_CALL,
    VOICE_ASSIST,
}

enum class ClusterMusicCommand {
    PLAY,
    PAUSE,
    TOGGLE,
    NEXT,
    PREVIOUS,
    VOLUME_UP,
    VOLUME_DOWN,
}

@Immutable
data class RaiderTelemetryState(
    val hasLiveTelemetry: Boolean = false,
    val speedKmh: Int = 0,
    val engineRpm: Int = 0,
    val odometerKm: Double = 0.0,
    val fuelBars: Int = 0,
    val averageSpeedKmh: Int = 0,
    val topSpeedKmh: Int = 0,
    val averageMileageKmpl: Int = 0,
    val tripFKm: Int = 0,
    val throttlePercent: Float = 0f,
    val zeroToSixtySec: Float = 0f,
    val gearPosition: Int = 0,
    val turnIndicatorStatus: Int = 0,
    val serviceReminderActive: Boolean = false,
    val milWarningActive: Boolean = false,
    val fuelSensorFailure: Boolean = false,
    val backlightPercent: Int = 0,
    val distanceToEmptyKm: Int = 0,
    val avgFuelEconomyKmpl: Double = 0.0,
    val instFuelEconomyKmpl: Double = 0.0,
    val batteryVoltage: Float = 0f,
    val engineTempC: Int = 0,
    val intakeTempC: Int = 0,
    val vehicleModelByte: Int = 0,
    val primarySoftwareVersion: Int = 0,
    val isIgnitionOff: Boolean = false,
    val lastUpdatedMs: Long = 0L,
)

data class TelemetryParseResult(
    val telemetry: RaiderTelemetryState,
    val switchAction: ClusterSwitchAction? = null,
    val musicCommand: ClusterMusicCommand? = null,
    val note: String? = null,
)

/**
 * Decodes TVS Raider RX frames (`5A 10`, `5A 11`, `5A 18`, `5A 19`, `5A 6B`, `5A 9D`) using exact
 * `@ParsingMeta(start, length)` 1-indexed big-endian offsets from `RaiderSpeedOMeter1..4` & `5A9D`.
 */
object RaiderTelemetryParser {

    fun parseFrame(
        bytes: ByteArray,
        current: RaiderTelemetryState,
        nowMs: Long = System.currentTimeMillis(),
    ): TelemetryParseResult {
        if (bytes.size < 3) {
            return TelemetryParseResult(current, note = "Short RX (${bytes.size}B)")
        }
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        if (b0 != 0x5A) {
            return TelemetryParseResult(current, note = "RX %02X %02X".format(b0, b1))
        }

        return when (b1) {
            0x10 -> parseSpeedo1(bytes, current, nowMs)
            0x11 -> parseSpeedo2(bytes, current, nowMs)
            0x18 -> parseSpeedo4(bytes, current, nowMs)
            0x19 -> parseSpeedo3(bytes, current, nowMs)
            0x6B -> parseMusicFrame(bytes, current)
            0x9D -> parseClusterVersion(bytes, current, nowMs)
            0x54 -> TelemetryParseResult(current, note = "Cluster ACK 5A 54")
            else -> TelemetryParseResult(current, note = "Cluster 5A %02X".format(b1))
        }
    }

    private fun parseSpeedo1(
        bytes: ByteArray,
        current: RaiderTelemetryState,
        nowMs: Long,
    ): TelemetryParseResult {
        if (bytes.size < 19) return TelemetryParseResult(current, note = "5A 10 short (${bytes.size}B)")
        val speed = uInt(bytes, start = 3, len = 1)
        val odo = uInt(bytes, start = 4, len = 3) / 10.0
        val fuelHexLast = "%02X".format(uInt(bytes, start = 7, len = 1)).lastOrNull()
        val fuelBars = if (fuelHexLast != null && fuelHexLast.isDigit()) fuelHexLast.digitToInt() else 0
        val avgSpeed = uInt(bytes, start = 8, len = 1)
        val topSpeed = uInt(bytes, start = 10, len = 1)
        val throttle = uInt(bytes, start = 11, len = 1) / 2.0f
        val locOrSwitch = uInt(bytes, start = 12, len = 1)
        val time60 = uInt(bytes, start = 13, len = 1) / 10.0f
        val avgMileage = uInt(bytes, start = 14, len = 1)
        val tripF = uInt(bytes, start = 15, len = 2) / 10
        val rpm = uInt(bytes, start = 17, len = 2)

        val switchAction = when (locOrSwitch and 0x0F) {
            1 -> ClusterSwitchAction.ACCEPT_CALL
            2 -> ClusterSwitchAction.REJECT_CALL
            4 -> ClusterSwitchAction.VOICE_ASSIST
            else -> null
        }

        val updated = current.copy(
            hasLiveTelemetry = true,
            speedKmh = speed,
            odometerKm = odo,
            fuelBars = fuelBars,
            averageSpeedKmh = avgSpeed,
            topSpeedKmh = topSpeed,
            throttlePercent = throttle,
            zeroToSixtySec = time60,
            averageMileageKmpl = avgMileage,
            tripFKm = tripF,
            engineRpm = rpm,
            isIgnitionOff = locOrSwitch == 0x80,
            lastUpdatedMs = nowMs,
        )
        return TelemetryParseResult(
            telemetry = updated,
            switchAction = switchAction,
            note = "5A 10 (${speed}km/h ${rpm}rpm fuel=$fuelBars)",
        )
    }

    private fun parseSpeedo2(
        bytes: ByteArray,
        current: RaiderTelemetryState,
        nowMs: Long,
    ): TelemetryParseResult {
        if (bytes.size < 19) return TelemetryParseResult(current, note = "5A 11 short (${bytes.size}B)")
        val fuelFail = uInt(bytes, start = 3, len = 1) > 0
        val service = uInt(bytes, start = 5, len = 1) > 0
        val gear = uInt(bytes, start = 6, len = 1)
        val mil = uInt(bytes, start = 9, len = 1) > 0
        val model = uInt(bytes, start = 10, len = 1)
        val turnInd = uInt(bytes, start = 13, len = 1)
        val backlightRaw = uInt(bytes, start = 18, len = 1)
        val backlightPct = (backlightRaw and 0xF0) / 2

        val updated = current.copy(
            hasLiveTelemetry = true,
            fuelSensorFailure = fuelFail,
            serviceReminderActive = service,
            gearPosition = gear,
            milWarningActive = mil,
            vehicleModelByte = model,
            turnIndicatorStatus = turnInd,
            backlightPercent = backlightPct,
            lastUpdatedMs = nowMs,
        )
        return TelemetryParseResult(
            telemetry = updated,
            note = "5A 11 (gear=$gear model=0x%02X)".format(model),
        )
    }

    private fun parseSpeedo3(
        bytes: ByteArray,
        current: RaiderTelemetryState,
        nowMs: Long,
    ): TelemetryParseResult {
        if (bytes.size < 14) return TelemetryParseResult(current, note = "5A 19 short (${bytes.size}B)")
        val avgFe = uInt(bytes, start = 9, len = 1).toDouble()
        val instFe = uInt(bytes, start = 10, len = 1).toDouble()
        val dte = uInt(bytes, start = 12, len = 2)

        val updated = current.copy(
            hasLiveTelemetry = true,
            avgFuelEconomyKmpl = avgFe,
            instFuelEconomyKmpl = instFe,
            distanceToEmptyKm = dte,
            lastUpdatedMs = nowMs,
        )
        return TelemetryParseResult(
            telemetry = updated,
            note = "5A 19 (DTE=${dte}km FE=${avgFe})",
        )
    }

    private fun parseSpeedo4(
        bytes: ByteArray,
        current: RaiderTelemetryState,
        nowMs: Long,
    ): TelemetryParseResult {
        if (bytes.size < 13) return TelemetryParseResult(current, note = "5A 18 short (${bytes.size}B)")
        val intakeTemp = uInt(bytes, start = 8, len = 1)
        val engineTemp = uInt(bytes, start = 9, len = 1)
        val voltage = (uInt(bytes, start = 12, len = 1) * 0.1f)

        val updated = current.copy(
            hasLiveTelemetry = true,
            intakeTempC = intakeTemp,
            engineTempC = engineTemp,
            batteryVoltage = voltage,
            lastUpdatedMs = nowMs,
        )
        return TelemetryParseResult(
            telemetry = updated,
            note = "5A 18 (batt=%.1fV eng=%dC)".format(voltage, engineTemp),
        )
    }

    private fun parseMusicFrame(
        bytes: ByteArray,
        current: RaiderTelemetryState,
    ): TelemetryParseResult {
        val cmdByte = bytes[2].toInt() and 0xFF
        val cmd = when (cmdByte) {
            0 -> ClusterMusicCommand.PLAY
            1 -> ClusterMusicCommand.PAUSE
            2 -> ClusterMusicCommand.TOGGLE
            3 -> ClusterMusicCommand.NEXT
            4 -> ClusterMusicCommand.PREVIOUS
            5 -> ClusterMusicCommand.VOLUME_UP
            6 -> ClusterMusicCommand.VOLUME_DOWN
            else -> null
        }
        return TelemetryParseResult(
            telemetry = current,
            musicCommand = cmd,
            note = "5A 6B MusicCmd=${cmd?.name ?: cmdByte}",
        )
    }

    private fun parseClusterVersion(
        bytes: ByteArray,
        current: RaiderTelemetryState,
        nowMs: Long,
    ): TelemetryParseResult {
        val primaryVer = if (bytes.size >= 4) uInt(bytes, start = 4, len = 1) else 0
        val updated = current.copy(
            primarySoftwareVersion = primaryVer,
            lastUpdatedMs = nowMs,
        )
        return TelemetryParseResult(
            telemetry = updated,
            note = "5A 9D ClusterVer(primary=$primaryVer)",
        )
    }

    /**
     * Exact equivalent of `com.tvs.bike.core.protocol.DataParser.extractValue`:
     * 1-indexed `[start]` with byte count `[len]` concatenated as unsigned big-endian integer.
     */
    private fun uInt(bytes: ByteArray, start: Int, len: Int): Int {
        val idx0 = (start - 1).coerceAtLeast(0)
        val end = minOf(idx0 + len, bytes.size)
        var acc = 0
        for (i in idx0 until end) {
            acc = (acc shl 8) or (bytes[i].toInt() and 0xFF)
        }
        return acc
    }
}
