package com.tvs2.nav.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RaiderFeaturesProtocolTest {

    @Test
    fun buildCallerNamePacket_stripsPlus91AndPads20Bytes() {
        val pkt = RaiderHandshakeProtocol.buildCallerNamePacket("+919876543210")
        assertEquals(20, pkt.size)
        assertEquals(0x5B.toByte(), pkt[0])
        assertEquals(0x43.toByte(), pkt[1])
        assertEquals(0xFF.toByte(), pkt[19])
        val text = pkt.sliceArray(2 until 12).toString(Charsets.UTF_8)
        assertEquals("9876543210", text)
    }

    @Test
    fun buildSocialMediaPacket_packsWhatsappFacebookInstagramCounts() {
        val pkt = RaiderHandshakeProtocol.buildSocialMediaPacket(
            whatsappMessageCount = 3,
            whatsappChatCount = 2,
            facebookCount = 4,
            instagramCount = 5,
        )
        assertEquals(20, pkt.size)
        assertEquals(0x5B.toByte(), pkt[0])
        assertEquals(0x9C.toByte(), pkt[1])
        assertEquals(((3 shl 5) or 2).toByte(), pkt[2])
        assertEquals(((4 shl 4) or 4).toByte(), pkt[3])
        assertEquals(5.toByte(), pkt[4])
        assertEquals(0xFF.toByte(), pkt[19])
    }

    @Test
    fun buildMusicPackets_useRaiderOpcodesAndXorRoundTrip() {
        val statePkt = RaiderHandshakeProtocol.buildMusicStatePacket(isPlaying = true, volumePercent = 72)
        assertEquals(0x5B.toByte(), statePkt[0])
        assertEquals(0x60.toByte(), statePkt[1])
        assertEquals(1.toByte(), statePkt[3])
        assertEquals(72.toByte(), statePkt[7])
        assertEquals(0xFF.toByte(), statePkt[19])

        val titlePkt = RaiderHandshakeProtocol.buildMusicTrackOrArtistPacket("Blinding Lights")
        assertEquals(0x5B.toByte(), titlePkt[0])
        assertEquals(0x65.toByte(), titlePkt[1])
        val encrypted = RaiderHandshakeProtocol.encryptDataRaider(titlePkt)
        assertEquals(0x5B.toByte(), encrypted[0])
        assertEquals(0x65.toByte(), encrypted[1])
        assertEquals(0xFF.toByte(), encrypted[19])
        assertTrue(titlePkt.contentEquals(RaiderHandshakeProtocol.decryptDataRaider(encrypted)))
    }

    @Test
    fun telemetryParser_decodesSpeedo1Speedo2Speedo3Speedo4AndMusicRx() {
        // 5A 10 frame (start=1 -> index 0): speed=54, odo=1234.5km (0x003039 = 12345), fuel=0x06, rpm=4200 (0x1068)
        val f10 = ByteArray(20).apply {
            this[0] = 0x5A
            this[1] = 0x10
            this[2] = 54.toByte()
            this[3] = 0x00
            this[4] = 0x30
            this[5] = 0x39
            this[6] = 0x06
            this[9] = 72.toByte() // topSpeed
            this[11] = 0x01 // switch accept call
            this[16] = 0x10
            this[17] = 0x68
            this[19] = 0xFF.toByte()
        }
        val r1 = RaiderTelemetryParser.parseFrame(f10, RaiderTelemetryState())
        assertTrue(r1.telemetry.hasLiveTelemetry)
        assertEquals(54, r1.telemetry.speedKmh)
        assertEquals(1234.5, r1.telemetry.odometerKm, 0.01)
        assertEquals(6, r1.telemetry.fuelBars)
        assertEquals(4200, r1.telemetry.engineRpm)
        assertEquals(ClusterSwitchAction.ACCEPT_CALL, r1.switchAction)
        assertFalse(r1.telemetry.isIgnitionOff)

        // 5A 11 gear=3, service=0
        val f11 = ByteArray(20).apply {
            this[0] = 0x5A
            this[1] = 0x11
            this[5] = 3.toByte()
            this[9] = 0xE3.toByte()
            this[19] = 0xFF.toByte()
        }
        val r2 = RaiderTelemetryParser.parseFrame(f11, r1.telemetry)
        assertEquals(3, r2.telemetry.gearPosition)
        assertEquals(0xE3, r2.telemetry.vehicleModelByte)

        // 5A 19 DTE=185km
        val f19 = ByteArray(20).apply {
            this[0] = 0x5A
            this[1] = 0x19
            this[11] = 0x00
            this[12] = 185.toByte()
            this[19] = 0xFF.toByte()
        }
        val r3 = RaiderTelemetryParser.parseFrame(f19, r2.telemetry)
        assertEquals(185, r3.telemetry.distanceToEmptyKm)

        // 5A 18 battery=12.6V (126 * 0.1)
        val f18 = ByteArray(20).apply {
            this[0] = 0x5A
            this[1] = 0x18
            this[8] = 82.toByte() // engineTempC
            this[11] = 126.toByte()
            this[19] = 0xFF.toByte()
        }
        val r4 = RaiderTelemetryParser.parseFrame(f18, r3.telemetry)
        assertEquals(12.6f, r4.telemetry.batteryVoltage, 0.05f)
        assertEquals(82, r4.telemetry.engineTempC)

        // 5A 6B music Next command (3)
        val f6b = ByteArray(20).apply {
            this[0] = 0x5A
            this[1] = 0x6B
            this[2] = 0x03
            this[19] = 0xFF.toByte()
        }
        val rMusic = RaiderTelemetryParser.parseFrame(f6b, r4.telemetry)
        assertEquals(ClusterMusicCommand.NEXT, rMusic.musicCommand)
    }
}
