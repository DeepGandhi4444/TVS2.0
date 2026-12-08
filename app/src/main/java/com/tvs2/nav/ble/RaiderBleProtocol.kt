package com.tvs2.nav.ble

import com.tvs2.nav.navigation.ClusterProfile
import java.nio.charset.StandardCharsets
import java.util.UUID

data class ClusterDetectionState(
    val detectedLcd: Boolean = false,
    val detectedNewCluster: Boolean = false,
    val lastFrameType: String = "None",
    val firmwareHintByte: Int? = null,
) {
    fun shouldUseU725Mapping(override: ClusterProfile): Boolean = when (override) {
        ClusterProfile.NEW_TFT_OR_LCD -> true
        ClusterProfile.LEGACY_MMIV2 -> false
        // Most current Raider LCD/SmartXonnect clusters expect U725; detected flags also enforce it.
        ClusterProfile.AUTO -> detectedLcd || detectedNewCluster || firmwareHintByte == null
    }
}

data class ParsedClusterFrame(
    val state: ClusterDetectionState,
    val changed: Boolean,
    val note: String?,
)

/**
 * Wire protocol encoder & frame identifier for the TVS Raider BLE cluster
 * reverse-engineered from `com.tvsm.connect` v8.14.3 (`NtorqBLEConnectionConfig`,
 * `BleNavigationSendData`, `BleEngine.sendNavigationData`, `RaiderClusterDataReceiver`).
 *
 * All 20-byte outgoing frames (`0x5B 0x52`, `0x5B 0x4A`, `0x5B 0x4F`, `0x5A 0x4E`, etc.) are encoded
 * plaintext here; [RaiderHandshakeProtocol.prepareWirePayload] sends non-music Raider frames raw and
 * XOR-`0xED`-encrypts only `isMusicData` frames (`0x5B 0x60/61/62/65/68`, `0x5A 0x6B`) before transmission
 * in [RaiderBleManager]. Navigation frames keep a **400 ms** gap between `0x5B 0x4F` and `0x5A 0x4E`.
 */
object RaiderBleProtocol {

    val SERVICE_UUID: UUID = UUID.fromString("5456534D-5647-5341-5342-454E544F5251")
    val WRITE_CHAR_UUID: UUID = UUID.fromString("00005352-0000-1000-8000-00805f9b34fb")
    val READ_CHAR_UUID: UUID = UUID.fromString("00005354-0000-1000-8000-00805f9b34fb")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val PACKET_SIZE = 20
    const val PACKET_PAIR_DELAY_MS = 400L

    private const val HEADER_INSTRUCTION_0: Byte = 0x5B
    private const val HEADER_INSTRUCTION_1: Byte = 0x4F
    private const val HEADER_CONTROL_0: Byte = 0x5A
    private const val HEADER_CONTROL_1: Byte = 0x4E
    private const val POSTFIX_BYTE: Byte = 0xFF.toByte()

    private const val MAX_INSTRUCTION_PAYLOAD_BYTES = 17
    private const val MODEL_RAIDER_LCD: Byte = 0xE3.toByte()

    /**
     * Packet 2 (sent FIRST):
     * `[0x5B, 0x4F, <17 bytes UTF-8 instruction/road padded with 0x00>, 0xFF]`
     */
    fun buildInstructionPacket(rawText: String): ByteArray {
        val packet = ByteArray(PACKET_SIZE) { 0x00 }
        packet[0] = HEADER_INSTRUCTION_0
        packet[1] = HEADER_INSTRUCTION_1
        packet[PACKET_SIZE - 1] = POSTFIX_BYTE

        val sanitized = rawText
            .map { ch -> if (ch.code in 32..126) ch else ' ' }
            .joinToString("")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val utf8 = sanitized.toByteArray(StandardCharsets.UTF_8)
        val copyLen = minOf(utf8.size, MAX_INSTRUCTION_PAYLOAD_BYTES)
        System.arraycopy(utf8, 0, packet, 2, copyLen)
        return packet
    }

    /**
     * Packet 1 (sent SECOND, 400 ms after Packet 2):
     * - `0..1`: `0x5A, 0x4E`
     * - `2..3`: distance to next maneuver in meters (2B big-endian)
     * - `4..5`: remaining time in minutes (`etaSeconds / 60`, 2B big-endian)
     * - `6..8`: total remaining distance in meters (3B big-endian)
     * - `9`: cluster pictogram ID byte
     * - `10`: `oneString` (`0x01` if instruction length <= 17 else `0x02`)
     * - `11`: `navOnOFF` (`0x01` active for Raider `"29"`, `0x00` when ending navigation)
     * - `12..18`: `0x00` x 7
     * - `19`: `0xFF`
     */
    fun buildControlPacket(
        distanceToNextMeters: Int,
        etaSeconds: Long,
        totalDistanceLeftMeters: Int,
        pictogramByte: Byte,
        rawInstructionLength: Int,
        navActive: Boolean = true,
    ): ByteArray {
        val packet = ByteArray(PACKET_SIZE) { 0x00 }
        packet[0] = HEADER_CONTROL_0
        packet[1] = HEADER_CONTROL_1

        val distNext = distanceToNextMeters.coerceIn(0, 0xFFFF)
        packet[2] = ((distNext ushr 8) and 0xFF).toByte()
        packet[3] = (distNext and 0xFF).toByte()

        val etaMinutes = (etaSeconds.coerceAtLeast(0L) / 60L).coerceIn(0L, 0xFFFFL).toInt()
        packet[4] = ((etaMinutes ushr 8) and 0xFF).toByte()
        packet[5] = (etaMinutes and 0xFF).toByte()

        val totalDist = totalDistanceLeftMeters.coerceIn(0, 0xFFFFFF)
        packet[6] = ((totalDist ushr 16) and 0xFF).toByte()
        packet[7] = ((totalDist ushr 8) and 0xFF).toByte()
        packet[8] = (totalDist and 0xFF).toByte()

        packet[9] = pictogramByte
        packet[10] = if (rawInstructionLength > MAX_INSTRUCTION_PAYLOAD_BYTES) 0x02 else 0x01
        packet[11] = if (navActive) 0x01 else 0x00
        packet[PACKET_SIZE - 1] = POSTFIX_BYTE
        return packet
    }

    fun buildNavigationPair(
        instructionText: String,
        distanceToNextMeters: Int,
        etaSeconds: Long,
        totalDistanceLeftMeters: Int,
        pictogramByte: Byte,
        navActive: Boolean = true,
    ): Pair<ByteArray, ByteArray> {
        val clean = instructionText.trim().ifEmpty { "Navigate" }
        val pkt2 = buildInstructionPacket(clean)
        val pkt1 = buildControlPacket(
            distanceToNextMeters = distanceToNextMeters,
            etaSeconds = etaSeconds,
            totalDistanceLeftMeters = totalDistanceLeftMeters,
            pictogramByte = pictogramByte,
            rawInstructionLength = clean.length,
            navActive = navActive,
        )
        return pkt2 to pkt1
    }

    fun buildStopPair(pictogramByte: Byte): Pair<ByteArray, ByteArray> =
        buildNavigationPair(
            instructionText = "Navigation Ended",
            distanceToNextMeters = 0,
            etaSeconds = 0L,
            totalDistanceLeftMeters = 0,
            pictogramByte = pictogramByte,
            navActive = false,
        )

    /**
     * Parses incoming notifications on `00005354-...` to identify `5A 11` / `5A 9D` cluster frames.
     */
    fun parseClusterFrame(
        bytes: ByteArray,
        current: ClusterDetectionState = ClusterDetectionState(),
    ): ParsedClusterFrame {
        if (bytes.size < 2) {
            return ParsedClusterFrame(current, changed = false, note = "Short frame (${bytes.size}B)")
        }
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        if (b0 != 0x5A) {
            return ParsedClusterFrame(current, changed = false, note = "Frame ${"%02X %02X".format(b0, b1)}")
        }

        return when (b1) {
            0x10 -> ParsedClusterFrame(
                current.copy(lastFrameType = "5A 10 Speedo1"),
                changed = current.lastFrameType != "5A 10 Speedo1",
                note = "5A 10 Speedo1",
            )
            0x11 -> {
                val hasLcdModelByte = bytes.drop(2).dropLast(1).any { it == MODEL_RAIDER_LCD }
                val next = current.copy(
                    detectedLcd = current.detectedLcd || hasLcdModelByte,
                    lastFrameType = "5A 11 Speedo2",
                )
                ParsedClusterFrame(
                    next,
                    changed = next != current,
                    note = if (hasLcdModelByte) "5A 11 Speedo2 (0xE3 LCD hint)" else "5A 11 Speedo2",
                )
            }
            0x18 -> ParsedClusterFrame(
                current.copy(lastFrameType = "5A 18 Speedo4"),
                changed = current.lastFrameType != "5A 18 Speedo4",
                note = "5A 18 Speedo4",
            )
            0x19 -> ParsedClusterFrame(
                current.copy(lastFrameType = "5A 19 Speedo3"),
                changed = current.lastFrameType != "5A 19 Speedo3",
                note = "5A 19 Speedo3",
            )
            0x9D -> {
                // @ParsingMeta primarySoftwareVersion start=4 -> 0-indexed byte[3]
                val primaryVer = bytes.getOrNull(3)?.let { it.toInt() and 0xFF }
                    ?: bytes.getOrNull(2)?.let { it.toInt() and 0xFF }
                val next = current.copy(
                    detectedNewCluster = current.detectedNewCluster || ((primaryVer ?: 0) > 3),
                    lastFrameType = "5A 9D Version",
                    firmwareHintByte = primaryVer,
                )
                ParsedClusterFrame(
                    next,
                    changed = next != current,
                    note = "5A 9D ClusterVer(primary=$primaryVer)",
                )
            }
            else -> ParsedClusterFrame(
                current.copy(lastFrameType = "5A ${"%02X".format(b1)}"),
                changed = false,
                note = "5A ${"%02X".format(b1)}",
            )
        }
    }
}
