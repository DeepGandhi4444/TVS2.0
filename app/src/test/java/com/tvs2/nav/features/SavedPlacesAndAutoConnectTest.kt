package com.tvs2.nav.features

import com.tvs2.nav.ble.RaiderHandshakeProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedPlacesAndAutoConnectTest {

    @Test
    fun `saved place json round-trip preserves reminders, done toggles, and favorites`() {
        val remPending = SavedPlace(
            id = "r1",
            type = SavedPlaceType.REMINDER,
            title = "Medical Store",
            note = "Buy vitamins",
            latitude = 19.0760,
            longitude = 72.8777,
            radiusMeters = 500,
            isDone = false,
            createdAtMs = 1000L,
        )
        val remDone = SavedPlace(
            id = "r2",
            type = SavedPlaceType.REMINDER,
            title = "ATM",
            note = "Withdraw cash",
            latitude = 19.0800,
            longitude = 72.8800,
            radiusMeters = 500,
            isDone = true,
            createdAtMs = 900L,
            doneAtMs = 1500L,
        )
        val favHome = SavedPlace(
            id = "f1",
            type = SavedPlaceType.FAVORITE,
            title = "Home",
            latitude = 19.1000,
            longitude = 72.9000,
            favoriteTag = SavedPlace.TAG_HOME,
            createdAtMs = 800L,
        )

        val encoded = SavedPlacesRepository.encodeJson(listOf(remPending, remDone, favHome))
        val decoded = SavedPlacesRepository.parseJson(encoded)

        assertEquals(3, decoded.size)
        assertEquals(remPending, decoded[0])
        assertEquals(remDone, decoded[1])
        assertEquals(favHome, decoded[2])
        assertTrue(decoded[1].isDone)
        assertEquals(1500L, decoded[1].doneAtMs)
    }

    @Test
    fun `distanceMeters accurately distinguishes inside vs outside 500m radius`() {
        // ~333 meters north
        val inside = SavedPlacesRepository.distanceMeters(19.0760, 72.8777, 19.0790, 72.8777)
        assertTrue("Expected <= 500m, got $inside", inside <= 500.0)

        // ~1.11 km north
        val outside = SavedPlacesRepository.distanceMeters(19.0760, 72.8777, 19.0860, 72.8777)
        assertTrue("Expected > 500m, got $outside", outside > 500.0)
    }

    @Test
    fun `reminder bike banners build valid 5B 4C and 5B 63 unencrypted frames`() {
        val line1 = RaiderHandshakeProtocol.buildCustomTextBannerPacket("REM:Medical", lineTwo = false)
        val line2 = RaiderHandshakeProtocol.buildCustomTextBannerPacket("Buy vitamins", lineTwo = true)

        assertEquals(0x5B.toByte(), line1[0])
        assertEquals(0x4C.toByte(), line1[1])
        assertEquals("REM:Medical", String(line1, 4, 11, Charsets.UTF_8))
        assertEquals(0xFF.toByte(), line1[19])
        assertEquals(line1.toList(), RaiderHandshakeProtocol.prepareWirePayload(line1).toList())

        assertEquals(0x5B.toByte(), line2[0])
        assertEquals(0x63.toByte(), line2[1])
        assertEquals("Buy vitamins", String(line2, 4, 12, Charsets.UTF_8))
        assertEquals(0xFF.toByte(), line2[19])
        assertEquals(line2.toList(), RaiderHandshakeProtocol.prepareWirePayload(line2).toList())
    }

    @Test
    fun `default bike settings defaults are unset and toggleable`() {
        val defaults = TvsFeatureSettings()
        assertFalse(defaults.hasDefaultBike)
        assertNull(defaults.defaultBikeMac)
        assertNull(defaults.defaultBikeName)
        assertTrue(defaults.autoConnectDefaultBike)

        val marked = defaults.copy(
            defaultBikeMac = "AA:BB:CC:DD:EE:FF",
            defaultBikeName = "TVS2032415",
            autoConnectDefaultBike = false,
        )
        assertTrue(marked.hasDefaultBike)
        assertEquals("AA:BB:CC:DD:EE:FF", marked.defaultBikeMac)
        assertFalse(marked.autoConnectDefaultBike)
        assertEquals(15, defaults.reminderAlertIntervalSeconds)
        assertEquals(500, defaults.defaultReminderDistanceMeters)
        assertEquals(3, defaults.reminderVibrationDurationSeconds)
        assertTrue(defaults.remindersOnlyWhenConnected)
        assertTrue(defaults.backgroundServicesEnabled)
        assertTrue(defaults.mergeTripsUnderOneHour)
        assertEquals(3_000L, LocationReminderEngine.VIBRATION_DURATION_MS)
        assertEquals(15, LocationReminderEngine.DEFAULT_ALERT_INTERVAL_SECONDS)
    }

    @Test
    fun `reminder monitoring gates accurately on bike connection and battery controls`() {
        // Default: requires bike connected + background enabled + pending reminders
        assertFalse(
            LocationReminderEngine.shouldMonitor(
                isBikeConnected = false,
                remindersOnlyWhenConnected = true,
                backgroundServicesEnabled = true,
                pendingReminderCount = 2,
            ),
        )
        assertTrue(
            LocationReminderEngine.shouldMonitor(
                isBikeConnected = true,
                remindersOnlyWhenConnected = true,
                backgroundServicesEnabled = true,
                pendingReminderCount = 2,
            ),
        )
        // Developer override disabled -> allows offline monitoring when background is ON
        assertTrue(
            LocationReminderEngine.shouldMonitor(
                isBikeConnected = false,
                remindersOnlyWhenConnected = false,
                backgroundServicesEnabled = true,
                pendingReminderCount = 1,
            ),
        )
        // Master background switch OFF -> always false
        assertFalse(
            LocationReminderEngine.shouldMonitor(
                isBikeConnected = true,
                remindersOnlyWhenConnected = false,
                backgroundServicesEnabled = false,
                pendingReminderCount = 3,
            ),
        )
        // Zero pending reminders -> false
        assertFalse(
            LocationReminderEngine.shouldMonitor(
                isBikeConnected = true,
                remindersOnlyWhenConnected = false,
                backgroundServicesEnabled = true,
                pendingReminderCount = 0,
            ),
        )
    }
}
