package com.tvs2.nav.ble

import com.tvs2.nav.navigation.ClusterProfile
import com.tvs2.nav.navigation.NavManeuver
import com.tvs2.nav.navigation.PictogramMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RaiderBleProtocolTest {

    @Test
    fun `instruction packet is 20 bytes starting with 5B 4F and ending with FF`() {
        val pkt = RaiderBleProtocol.buildInstructionPacket("Right: MG Road")
        assertEquals(20, pkt.size)
        assertEquals(0x5B.toByte(), pkt[0])
        assertEquals(0x4F.toByte(), pkt[1])
        assertEquals(0xFF.toByte(), pkt[19])
        assertEquals("Right: MG Road", String(pkt, 2, 14, Charsets.UTF_8))
        assertEquals(0x00.toByte(), pkt[16])
        assertEquals(0x00.toByte(), pkt[18])
    }

    @Test
    fun `instruction packet truncates strings longer than 17 chars`() {
        val pkt = RaiderBleProtocol.buildInstructionPacket("Western Express Highway Flyover")
        assertEquals(20, pkt.size)
        assertEquals("Western Express H", String(pkt, 2, 17, Charsets.UTF_8))
        assertEquals(0xFF.toByte(), pkt[19])
    }

    @Test
    fun `control packet encodes big endian distance eta totalDistance pictogram oneString and navActive`() {
        val pkt = RaiderBleProtocol.buildControlPacket(
            distanceToNextMeters = 350, // 0x015E
            etaSeconds = 1110L, // 18 mins = 0x0012
            totalDistanceLeftMeters = 70_000, // 0x011170
            pictogramByte = 0x11.toByte(), // KEEP_RIGHT U725
            rawInstructionLength = 24, // > 17 => oneString = 0x02
            navActive = true,
        )
        assertEquals(20, pkt.size)
        assertEquals(0x5A.toByte(), pkt[0])
        assertEquals(0x4E.toByte(), pkt[1])
        assertEquals(0x01.toByte(), pkt[2])
        assertEquals(0x5E.toByte(), pkt[3])
        assertEquals(0x00.toByte(), pkt[4])
        assertEquals(0x12.toByte(), pkt[5])
        assertEquals(0x01.toByte(), pkt[6])
        assertEquals(0x11.toByte(), pkt[7])
        assertEquals(0x70.toByte(), pkt[8])
        assertEquals(0x11.toByte(), pkt[9])
        assertEquals(0x02.toByte(), pkt[10])
        assertEquals(0x01.toByte(), pkt[11])
        for (i in 12..18) assertEquals(0x00.toByte(), pkt[i])
        assertEquals(0xFF.toByte(), pkt[19])
    }

    @Test
    fun `cluster frame parser detects 5A 11 LCD hint and 5A 9D firmware version`() {
        val lcdFrame = ByteArray(20) { 0x00 }.apply {
            this[0] = 0x5A.toByte()
            this[1] = 0x11.toByte()
            this[10] = 0xE3.toByte()
            this[19] = 0xFF.toByte()
        }
        val res1 = RaiderBleProtocol.parseClusterFrame(lcdFrame)
        assertTrue(res1.changed)
        assertTrue(res1.state.detectedLcd)

        val verFrame = ByteArray(20) { 0x00 }.apply {
            this[0] = 0x5A.toByte()
            this[1] = 0x9D.toByte()
            this[2] = 0x01.toByte()
            this[3] = 0x05.toByte() // primarySoftwareVersion (start=4 -> index 3)
            this[19] = 0xFF.toByte()
        }
        val res2 = RaiderBleProtocol.parseClusterFrame(verFrame, res1.state)
        assertTrue(res2.state.detectedNewCluster)
        assertTrue(res2.state.shouldUseU725Mapping(ClusterProfile.AUTO))
        assertFalse(res2.state.shouldUseU725Mapping(ClusterProfile.LEGACY_MMIV2))
    }

    @Test
    fun `pictogram mapper distinguishes flyover keep right vs service left`() {
        val keepRight = PictogramMapper.toClusterByte(NavManeuver.KEEP_RIGHT, useNewOrLcdMapping = true)
        val keepLeft = PictogramMapper.toClusterByte(NavManeuver.KEEP_LEFT, useNewOrLcdMapping = true)
        assertEquals(0x11.toByte(), keepRight)
        assertEquals(0x07.toByte(), keepLeft)
        assertEquals(0x0A.toByte(), PictogramMapper.toClusterByte(NavManeuver.TURN_RIGHT, true))
        assertEquals(0x49.toByte(), PictogramMapper.toClusterByte(NavManeuver.TURN_RIGHT, false))
    }
}
