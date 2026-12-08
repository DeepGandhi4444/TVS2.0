package com.tvs2.nav.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class RaiderHandshakeProtocolTest {

    @Test
    fun `isMusicData matches only 5B 60 61 62 65 68 and 5A 6B`() {
        val musicOpcodes = listOf(
            byteArrayOf(0x5B, 0x60),
            byteArrayOf(0x5B, 0x61),
            byteArrayOf(0x5B, 0x62),
            byteArrayOf(0x5B, 0x65),
            byteArrayOf(0x5B, 0x68),
            byteArrayOf(0x5A, 0x6B),
        )
        for (op in musicOpcodes) {
            assertTrue("Expected isMusicData true for ${op.map { "%02X".format(it) }}", RaiderHandshakeProtocol.isMusicData(op))
        }

        val plainOpcodes = listOf(
            byteArrayOf(0x5B, 0x52),
            byteArrayOf(0x5B, 0x4A),
            byteArrayOf(0x5B, 0x4F),
            byteArrayOf(0x5A, 0x4E),
            byteArrayOf(0x5B, 0x43),
            byteArrayOf(0x5B, 0x9C.toByte()),
            byteArrayOf(0x5B, 0x4C),
            byteArrayOf(0x5B, 0x63),
            byteArrayOf(0x5B, 0x5D),
        )
        for (op in plainOpcodes) {
            assertFalse("Expected isMusicData false for ${op.map { "%02X".format(it) }}", RaiderHandshakeProtocol.isMusicData(op))
        }
    }

    @Test
    fun `prepareWirePayload leaves non music Raider frames plaintext and XORs only music frames`() {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata")).apply {
            set(2026, Calendar.NOVEMBER, 26, 21, 15, 30)
        }
        val statusPkt = RaiderHandshakeProtocol.buildMobileDataPacket(85, 4, 4, calendar = cal)
        val riderPkt = RaiderHandshakeProtocol.buildRiderNamePacket("TVS Rider")
        val navTextPkt = RaiderBleProtocol.buildInstructionPacket("Right MG Rd")
        val navCtrlPkt = RaiderBleProtocol.buildControlPacket(250, 300, 1200, 0x0A, 11, true)
        val climatePkt = RaiderHandshakeProtocol.buildClimatePacket(29, "Clear sky", aqi = 42)

        assertArrayEquals(statusPkt, RaiderHandshakeProtocol.prepareWirePayload(statusPkt))
        assertArrayEquals(riderPkt, RaiderHandshakeProtocol.prepareWirePayload(riderPkt))
        assertArrayEquals(navTextPkt, RaiderHandshakeProtocol.prepareWirePayload(navTextPkt))
        assertArrayEquals(navCtrlPkt, RaiderHandshakeProtocol.prepareWirePayload(navCtrlPkt))
        assertArrayEquals(climatePkt, RaiderHandshakeProtocol.prepareWirePayload(climatePkt))

        val musicStatePkt = RaiderHandshakeProtocol.buildMusicStatePacket(isPlaying = true, volumePercent = 65)
        val wireMusic = RaiderHandshakeProtocol.prepareWirePayload(musicStatePkt)
        assertArrayEquals(RaiderHandshakeProtocol.encryptDataRaider(musicStatePkt), wireMusic)
        assertFalse(musicStatePkt.contentEquals(wireMusic))
    }

    @Test
    fun `buildClimatePacket encodes weather icon AQI temp and space padded condition`() {
        val pkt = RaiderHandshakeProtocol.buildClimatePacket(
            temperatureC = 28,
            conditionLabel = "Light Rain",
            aqi = 310, // 0x0136
        )
        assertEquals(20, pkt.size)
        assertEquals(0x5B.toByte(), pkt[0])
        assertEquals(0x5D.toByte(), pkt[1])
        assertEquals(5.toByte(), pkt[2]) // Rain -> icon 5
        assertEquals(0x01.toByte(), pkt[3])
        assertEquals(0x36.toByte(), pkt[4])
        assertEquals(28.toByte(), pkt[5])
        assertEquals("Light Rain   ", String(pkt, 6, 13, Charsets.UTF_8))
        assertEquals(0xFF.toByte(), pkt[19])
    }

    @Test
    fun `encryptDataRaider keeps first two and last bytes and XORs payload with 0xED`() {
        val plain = ByteArray(20) { 0x00 }.apply {
            this[0] = 0x5B
            this[1] = 0x4A
            this[2] = 0x45
            this[3] = 0x78
            this[19] = 0xFF.toByte()
        }

        val enc = RaiderHandshakeProtocol.encryptDataRaider(plain)

        assertEquals(20, enc.size)
        assertEquals(0x5B.toByte(), enc[0])
        assertEquals(0x4A.toByte(), enc[1])
        assertEquals((0x45 xor 0xED).toByte(), enc[2])
        assertEquals((0x78 xor 0xED).toByte(), enc[3])
        assertEquals(0xED.toByte(), enc[4])
        assertEquals(0xED.toByte(), enc[18])
        assertEquals(0xFF.toByte(), enc[19])
        assertEquals(plain.toList(), RaiderHandshakeProtocol.decryptDataRaider(enc).toList())
    }

    @Test
    fun `rider name packet uses 5B 52 header and pads with zeros to FF`() {
        val pkt = RaiderHandshakeProtocol.buildRiderNamePacket("TVS Rider!")
        assertEquals(20, pkt.size)
        assertEquals(0x5B.toByte(), pkt[0])
        assertEquals(0x52.toByte(), pkt[1])
        assertEquals("TVS RiderX", String(pkt, 2, 10, Charsets.UTF_8))
        for (i in 12..18) assertEquals(0x00.toByte(), pkt[i])
        assertEquals(0xFF.toByte(), pkt[19])
    }

    @Test
    fun `mobile data packet encodes signal battery overspeed and 12h clock for Raider`() {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata")).apply {
            set(2026, Calendar.NOVEMBER, 25, 15, 42, 9)
        }
        val pkt = RaiderHandshakeProtocol.buildMobileDataPacket(
            batteryPercent = 85, // level 5
            signalBars = 4,
            networkType = 4,
            calendar = cal,
        )

        assertEquals(20, pkt.size)
        assertEquals(0x5B.toByte(), pkt[0])
        assertEquals(0x4A.toByte(), pkt[1])
        assertEquals(0x45.toByte(), pkt[2]) // (4 << 4) | 5
        assertEquals(0x78.toByte(), pkt[3]) // 120 km/h default
        assertEquals(0x03.toByte(), pkt[6]) // 3 PM -> 03
        assertEquals(42.toByte(), pkt[7])
        assertEquals(9.toByte(), pkt[8])
        assertEquals(0x01.toByte(), pkt[9]) // PM = 1
        assertEquals(0x00.toByte(), pkt[10]) // missed calls
        assertEquals(0x04.toByte(), pkt[11]) // network type
        assertEquals(25.toByte(), pkt[12])
        assertEquals(11.toByte(), pkt[13]) // November = 11
        assertEquals(26.toByte(), pkt[14]) // 2026 % 100
        assertEquals(0x00.toByte(), pkt[18]) // caller state idle
        assertEquals(0xFF.toByte(), pkt[19])
    }
}
