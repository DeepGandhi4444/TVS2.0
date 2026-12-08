package com.tvs2.nav.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinuousNavHeartbeatTest {

    @Test
    fun `cluster 5A 9D version frame reads byte index 3 and sets newCluster when gt 3`() {
        val frame = ByteArray(20).apply {
            this[0] = 0x5A
            this[1] = 0x9D.toByte()
            this[2] = 0x01
            this[3] = 0x05 // primarySoftwareVersion start=4 -> index 3
            this[19] = 0xFF.toByte()
        }
        val res = RaiderBleProtocol.parseClusterFrame(frame)
        assertTrue(res.state.detectedNewCluster)
        assertEquals(5, res.state.firmwareHintByte)

        val parsed = RaiderTelemetryParser.parseFrame(frame, RaiderTelemetryState())
        assertEquals(5, parsed.telemetry.primarySoftwareVersion)
    }

    @Test
    fun `sms, banner, and climate builders produce valid 20-byte frames with FF postfix`() {
        val sms = RaiderHandshakeProtocol.buildSmsPacket("+919988776655")
        assertEquals(20, sms.size)
        assertEquals(0x5B.toByte(), sms[0])
        assertEquals(0x53.toByte(), sms[1])
        assertEquals(0xFF.toByte(), sms[19])

        val banner = RaiderHandshakeProtocol.buildCustomTextBannerPacket("WhatsApp: Alex Hey")
        assertEquals(20, banner.size)
        assertEquals(0x5B.toByte(), banner[0])
        assertEquals(0x4C.toByte(), banner[1])
        assertEquals(0x00.toByte(), banner[2])
        assertEquals(0x00.toByte(), banner[3])
        assertEquals(0xFF.toByte(), banner[19])

        val weather = RaiderHandshakeProtocol.buildClimatePacket(31, "Sunny")
        assertEquals(20, weather.size)
        assertEquals(0x5B.toByte(), weather[0])
        assertEquals(0x5D.toByte(), weather[1])
        assertEquals(2.toByte(), weather[2]) // Sunny -> clear sky icon 2
        assertEquals(31.toByte(), weather[5])
        assertEquals(0xFF.toByte(), weather[19])
    }

    @Test
    fun `telemetry parser flags ignition off 0x80 and call reject 0x02 switch`() {
        val igOff = ByteArray(20).apply {
            this[0] = 0x5A
            this[1] = 0x10
            this[11] = 0x80.toByte()
            this[19] = 0xFF.toByte()
        }
        val rOff = RaiderTelemetryParser.parseFrame(igOff, RaiderTelemetryState())
        assertTrue(rOff.telemetry.isIgnitionOff)

        val rej = ByteArray(20).apply {
            this[0] = 0x5A
            this[1] = 0x10
            this[11] = 0x02
            this[19] = 0xFF.toByte()
        }
        val rRej = RaiderTelemetryParser.parseFrame(rej, RaiderTelemetryState())
        assertEquals(ClusterSwitchAction.REJECT_CALL, rRej.switchAction)
    }
}
