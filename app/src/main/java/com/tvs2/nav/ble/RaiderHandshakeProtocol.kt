package com.tvs2.nav.ble

import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * TVS Raider (`BikeType.RAIDER`) session handshake, telemetry keepalive, and wire encryption
 * module reverse-engineered from `com.tvsm.connect` (`NtorqBleHelper`, `NtorqMobileToCluster`,
 * `BlePacketsProvider.sendNtorqMobileData`, `BleEngine.writeCharacteristicToCentral`, and
 * `BluetoothUtil.isMusicData` / `BluetoothUtil.encryptDataRaider`).
 *
 * Without sending:
 * 1. Initial Rider Name frame (`0x5B 0x52 ...`), and
 * 2. Periodic 2-second mobile telemetry frames (`0x5B 0x4A ...`),
 * the Raider cluster stays in raw BLE link state and never displays "Connection Successful".
 *
 * Wire encryption rule in `BleEngine.writeCharacteristicToCentral` for `BikeType.RAIDER`:
 * ONLY `isMusicData` frames (`0x5B 0x60/61/62/65/68` and `0x5A 0x6B`) are XOR-`0xED`-encrypted
 * across payload bytes `2..18`. All other Raider frames (`0x5B 0x52`, `0x5B 0x4A`, `0x5B 0x4F`,
 * `0x5A 0x4E`, `0x5B 0x43`, `0x5B 0x9C`, `0x5B 0x4C`, `0x5B 0x63`, `0x5B 0x5D`) MUST be sent
 * unencrypted (plaintext).
 */
object RaiderHandshakeProtocol {

    const val KEEPALIVE_INTERVAL_MS = 2000L
    const val DEFAULT_RIDER_NAME = "TVS Rider"
    const val RAIDER_XOR_KEY: Byte = 0xED.toByte()

    private const val PACKET_SIZE = RaiderBleProtocol.PACKET_SIZE
    private const val HEADER_START: Byte = 0x5B
    private const val CMD_CALLER_INFO: Byte = 0x43
    private const val CMD_MOBILE_STATUS: Byte = 0x4A
    private const val CMD_CUSTOM_TEXT_1: Byte = 0x4C
    private const val CMD_RIDER_NAME: Byte = 0x52
    private const val CMD_SMS_INFO: Byte = 0x53
    private const val CMD_CLIMATE: Byte = 0x5D
    private const val CMD_MUSIC_STATE: Byte = 0x60
    private const val CMD_MUSIC_ALBUM: Byte = 0x62
    private const val CMD_CUSTOM_TEXT_2: Byte = 0x63
    private const val CMD_MUSIC_TRACK_OR_ARTIST: Byte = 0x65
    private const val CMD_SOCIAL_MEDIA: Byte = 0x9C.toByte()
    private const val POSTFIX: Byte = 0xFF.toByte()
    const val DEFAULT_OVERSPEED_KMH = 120

    /**
     * Exact equivalent of `BluetoothUtil.isMusicData([B)`: returns `true` only for
     * `5B 60`, `5B 61`, `5B 62`, `5B 65`, `5B 68`, and `5A 6B`.
     */
    fun isMusicData(bytes: ByteArray): Boolean {
        if (bytes.size < 2) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        return (b0 == 0x5B && (b1 == 0x60 || b1 == 0x61 || b1 == 0x62 || b1 == 0x65 || b1 == 0x68)) ||
            (b0 == 0x5A && b1 == 0x6B)
    }

    /**
     * Matches `BleEngine.writeCharacteristicToCentral` for `BikeType.RAIDER`:
     * XOR-`0xED`-encrypts only [isMusicData] frames and transmits all other Raider frames raw.
     */
    fun prepareWirePayload(plain: ByteArray): ByteArray =
        if (isMusicData(plain)) encryptDataRaider(plain) else plain.copyOf()

    /**
     * Applies `BluetoothUtil.encryptDataRaider` (`key byte = 0xED`) in a non-mutating copy:
     * keeps `bytes[0]`, `bytes[1]`, and `bytes[lastIndex]` verbatim and XORs `[2 .. lastIndex - 1]`.
     */
    fun encryptDataRaider(plain: ByteArray): ByteArray {
        if (plain.size <= 3) return plain.copyOf()
        val out = plain.copyOf()
        for (i in 2 until out.lastIndex) {
            out[i] = (out[i].toInt() xor RAIDER_XOR_KEY.toInt()).toByte()
        }
        return out
    }

    /**
     * Exact inverse of [encryptDataRaider] (symmetric XOR `0xED` on bytes `2 .. lastIndex - 1`).
     */
    fun decryptDataRaider(encrypted: ByteArray): ByteArray = encryptDataRaider(encrypted)

    /**
     * `BluetoothUtil.getIceBatteryLevel(percent)` mapping battery percentage to `0..5`.
     */
    fun getIceBatteryLevel(batteryPercent: Int): Int = when {
        batteryPercent < 10 -> 0
        batteryPercent < 20 -> 1
        batteryPercent < 40 -> 2
        batteryPercent < 60 -> 3
        batteryPercent < 80 -> 4
        else -> 5
    }

    /**
     * `BluetoothUtil.createMobileToClusterArray(riderName, 0x52)`:
     * `[0x5B, 0x52, <up to 17 ASCII bytes padded with 0x00>, 0xFF]` (unencrypted 20-byte frame).
     */
    fun buildRiderNamePacket(riderName: String = DEFAULT_RIDER_NAME): ByteArray {
        val packet = ByteArray(PACKET_SIZE) { 0x00 }
        packet[0] = HEADER_START
        packet[1] = CMD_RIDER_NAME
        packet[PACKET_SIZE - 1] = POSTFIX

        val sanitized = riderName
            .map { ch ->
                when {
                    ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == ' ' -> ch
                    else -> 'X'
                }
            }
            .joinToString("")
            .trim()
            .ifEmpty { DEFAULT_RIDER_NAME }

        val utf8 = sanitized.toByteArray(StandardCharsets.UTF_8)
        val copyLen = minOf(utf8.size, 17)
        System.arraycopy(utf8, 0, packet, 2, copyLen)
        return packet
    }

    /**
     * `BlePacketsProvider.sendNtorqMobileData(..., BikeType.RAIDER)`:
     * 20-byte cyclic telemetry & clock sync frame (`0x5B 0x4A ... 0xFF`).
     */
    fun buildMobileDataPacket(
        batteryPercent: Int = 100,
        signalBars: Int = 4,
        networkType: Int = 4,
        temperatureC: Int = 0,
        overSpeedLimitKmh: Int = DEFAULT_OVERSPEED_KMH,
        missedCalls: Int = 0,
        callerState: Int = 0,
        calendar: Calendar = Calendar.getInstance(),
    ): ByteArray {
        val packet = ByteArray(PACKET_SIZE) { 0x00 }
        val sigNibble = signalBars.coerceIn(0, 5)
        val battNibble = getIceBatteryLevel(batteryPercent.coerceIn(0, 100)).coerceIn(0, 5)

        val hour12 = SimpleDateFormat("hh", Locale.US)
            .apply { timeZone = calendar.timeZone }
            .format(calendar.time)
            .toIntOrNull()
            ?: calendar.get(Calendar.HOUR).let { if (it == 0) 12 else it }

        packet[0] = HEADER_START
        packet[1] = CMD_MOBILE_STATUS
        packet[2] = ((sigNibble shl 4) or battNibble).toByte()
        packet[3] = overSpeedLimitKmh.toByte()
        packet[4] = temperatureC.toByte()
        packet[5] = 0x00
        packet[6] = hour12.toByte()
        packet[7] = calendar.get(Calendar.MINUTE).toByte()
        packet[8] = calendar.get(Calendar.SECOND).toByte()
        packet[9] = if (calendar.get(Calendar.AM_PM) == Calendar.PM) 0x01 else 0x00
        packet[10] = missedCalls.coerceIn(0, 255).toByte()
        packet[11] = networkType.coerceIn(0, 255).toByte()
        packet[12] = calendar.get(Calendar.DAY_OF_MONTH).toByte()
        packet[13] = (calendar.get(Calendar.MONTH) + 1).toByte()
        packet[14] = (calendar.get(Calendar.YEAR) % 100).toByte()
        packet[15] = 0x00
        packet[16] = 0x00
        packet[17] = 0x00
        packet[18] = callerState.toByte()
        packet[19] = POSTFIX
        return packet
    }

    /**
     * `TelephonyUtils.writeNtorqCallerInformationToCluster` (`0x5B 0x43 ... 0xFF`):
     * strips `+91` prefix and copies up to 17 ASCII bytes padded with `0x00`.
     */
    fun buildCallerNamePacket(callerNameOrNumber: String): ByteArray {
        val cleaned = callerNameOrNumber.removePrefix("+91").trim().ifEmpty { "Incoming Call" }
        return buildTextFrame(CMD_CALLER_INFO, cleaned, maxBytes = 17, startOffset = 2)
    }

    /**
     * `BlePacketsProvider.returnContactInfoPacket(info, 0x53, 0)` for SMS sender preview (`0x5B 0x53`).
     */
    fun buildSmsPacket(senderOrSummary: String): ByteArray {
        val cleaned = senderOrSummary.removePrefix("+91").trim().ifEmpty { "SMS" }
        return buildTextFrame(CMD_SMS_INFO, cleaned, maxBytes = 17, startOffset = 2)
    }

    /**
     * `BluetoothUtil.createMobileToClusterArrayWithEmojiData(text, 0x4C/0x63)`:
     * `[0x5B, opcode, 0x00, 0x00, <up to 15 ASCII bytes padded with 0x00>, 0xFF]`.
     */
    fun buildCustomTextBannerPacket(text: String, lineTwo: Boolean = false): ByteArray {
        val cmd = if (lineTwo) CMD_CUSTOM_TEXT_2 else CMD_CUSTOM_TEXT_1
        return buildTextFrame(cmd, text, maxBytes = 15, startOffset = 4)
    }

    /**
     * `BluetoothUtil.getSocialMediaDataToWriteToCluster` (`0x5B 0x9C`):
     * packs WhatsApp messages (3 bits) + chats (5 bits), Facebook alerts (4+4 bits), and Instagram count.
     */
    fun buildSocialMediaPacket(
        whatsappMessageCount: Int,
        whatsappChatCount: Int,
        facebookCount: Int = 0,
        instagramCount: Int = 0,
    ): ByteArray {
        val packet = ByteArray(PACKET_SIZE) { 0x00 }
        packet[0] = HEADER_START
        packet[1] = CMD_SOCIAL_MEDIA
        val waMsgs = whatsappMessageCount.coerceIn(0, 7)
        val waChats = whatsappChatCount.coerceIn(0, 31)
        packet[2] = ((waMsgs shl 5) or waChats).toByte()
        val fbNibble = facebookCount.coerceIn(0, 15)
        packet[3] = ((fbNibble shl 4) or fbNibble).toByte()
        packet[4] = instagramCount.coerceIn(0, 255).toByte()
        packet[PACKET_SIZE - 1] = POSTFIX
        return packet
    }

    /**
     * `BlePacketsProvider.returnPlayPauseState(..., BikeType.RAIDER)` (`0x5B 0x60`) + `addMusicVolume`.
     * `state`: `1` = Play, `4` = Next, `5` = Previous, `0` = Pause/Stopped.
     */
    fun buildMusicStatePacket(isPlaying: Boolean, volumePercent: Int, actionHint: Int? = null): ByteArray {
        val packet = ByteArray(PACKET_SIZE) { 0x00 }
        packet[0] = HEADER_START
        packet[1] = CMD_MUSIC_STATE
        packet[2] = 0x00
        packet[3] = (actionHint ?: if (isPlaying) 1 else 0).toByte()
        packet[7] = volumePercent.coerceIn(0, 100).toByte()
        packet[PACKET_SIZE - 1] = POSTFIX
        return packet
    }

    /**
     * `BleMusicDataSourceImpl`: for `BikeType.RAIDER`, track title & artist use opcode `0x65`
     * while album name uses opcode `0x62`.
     */
    fun buildMusicTrackOrArtistPacket(text: String): ByteArray =
        buildTextFrame(CMD_MUSIC_TRACK_OR_ARTIST, text, maxBytes = 15, startOffset = 2)

    fun buildMusicAlbumPacket(album: String): ByteArray =
        buildTextFrame(CMD_MUSIC_ALBUM, album, maxBytes = 15, startOffset = 2)

    /**
     * `BluetoothUtil.createClimateData` (`0x5B 0x5D`):
     * `[0]=0x5B, [1]=0x5D, [2]=weatherIcon, [3..4]=AQI, [5]=tempC, [6..18]=condition (space-padded), [19]=0xFF`.
     */
    fun buildClimatePacket(
        temperatureC: Int,
        conditionLabel: String = "Clear",
        aqi: Int = 0,
    ): ByteArray {
        val packet = ByteArray(PACKET_SIZE) { 0x20 }
        packet[0] = HEADER_START
        packet[1] = CMD_CLIMATE
        packet[2] = mapWeatherIconCode(conditionLabel).toByte()
        val safeAqi = aqi.coerceIn(0, 999)
        packet[3] = ((safeAqi shr 8) and 0xFF).toByte()
        packet[4] = (safeAqi and 0xFF).toByte()
        packet[5] = temperatureC.coerceIn(0, 255).toByte()
        val clean = sanitizeAscii(conditionLabel.ifEmpty { "Clear" })
        val utf8 = clean.toByteArray(StandardCharsets.UTF_8)
        val copyLen = minOf(utf8.size, PACKET_SIZE - 7)
        if (copyLen > 0) {
            System.arraycopy(utf8, 0, packet, 6, copyLen)
        }
        packet[PACKET_SIZE - 1] = POSTFIX
        return packet
    }

    /**
     * Matches `BluetoothUtil.getWeatherIconForPremium` icon codes:
     * `1=clouds`, `2=clear sky`, `3=thunderstorm`, `4=snow`, `5=rain/drizzle`, `9=fog/mist/haze`, `0=default`.
     */
    fun mapWeatherIconCode(conditionLabel: String): Int {
        val lower = conditionLabel.lowercase(Locale.ROOT)
        return when {
            lower.contains("thunder") || lower.contains("storm") -> 3
            lower.contains("rain") || lower.contains("drizzle") || lower.contains("shower") -> 5
            lower.contains("snow") || lower.contains("sleet") || lower.contains("ice") -> 4
            lower.contains("fog") || lower.contains("mist") || lower.contains("haze") || lower.contains("smoke") -> 9
            lower.contains("cloud") || lower.contains("overcast") -> 1
            lower.contains("clear") || lower.contains("sun") || lower.contains("fair") -> 2
            else -> 0
        }
    }

    private fun buildTextFrame(
        cmd: Byte,
        rawText: String,
        maxBytes: Int,
        startOffset: Int,
    ): ByteArray {
        val packet = ByteArray(PACKET_SIZE) { 0x00 }
        packet[0] = HEADER_START
        packet[1] = cmd
        packet[PACKET_SIZE - 1] = POSTFIX
        val clean = sanitizeAscii(rawText)
        val utf8 = clean.toByteArray(StandardCharsets.UTF_8)
        val copyLen = minOf(utf8.size, minOf(maxBytes, PACKET_SIZE - 1 - startOffset))
        if (copyLen > 0) {
            System.arraycopy(utf8, 0, packet, startOffset, copyLen)
        }
        return packet
    }

    private fun sanitizeAscii(input: String): String = input
        .map { ch -> if (ch.code in 32..126) ch else ' ' }
        .joinToString("")
        .replace(Regex("""\s+"""), " ")
        .trim()
}
