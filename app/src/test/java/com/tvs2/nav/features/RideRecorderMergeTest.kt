package com.tvs2.nav.features

import org.junit.Assert.assertEquals
import org.junit.Test

class RideRecorderMergeTest {

    @Test
    fun `merges consecutive rides when gap is under 1 hour and toggle is enabled`() {
        val baseEnd = 1_700_000_000_000L
        val first = RecordedRideEntry(
            id = baseEnd,
            startedAtLabel = "02 Dec, 05:00 PM",
            durationMinutes = 20,
            distanceKm = 8.0,
            topSpeedKmh = 64,
            avgSpeedKmh = 24,
            avgMileageKmpl = 50,
            endOdoKm = 1008.0,
            startedAtMs = baseEnd - 20 * 60_000L,
            endedAtMs = baseEnd,
            segmentCount = 1,
        )
        // Restarted 25 minutes later (< 1 hr)
        val secondStart = baseEnd + 25 * 60_000L
        val second = RecordedRideEntry(
            id = secondStart + 10 * 60_000L,
            startedAtLabel = "02 Dec, 05:25 PM",
            durationMinutes = 10,
            distanceKm = 5.0,
            topSpeedKmh = 72,
            avgSpeedKmh = 30,
            avgMileageKmpl = 56,
            endOdoKm = 1013.0,
            startedAtMs = secondStart,
            endedAtMs = secondStart + 10 * 60_000L,
            segmentCount = 1,
        )

        val result = RideRecorder.mergeOrPrependRide(listOf(first), second, mergeUnderOneHour = true)
        assertEquals(1, result.size)
        val merged = result.first()
        assertEquals("02 Dec, 05:00 PM", merged.startedAtLabel)
        assertEquals(30, merged.durationMinutes)
        assertEquals(13.0, merged.distanceKm, 0.01)
        assertEquals(72, merged.topSpeedKmh)
        assertEquals(26, merged.avgSpeedKmh)
        assertEquals(52, merged.avgMileageKmpl)
        assertEquals(1013.0, merged.endOdoKm, 0.01)
        assertEquals(2, merged.segmentCount)
    }

    @Test
    fun `keeps rides separate when gap is 1 hour or more or when merge is disabled`() {
        val baseEnd = 1_700_000_000_000L
        val first = RecordedRideEntry(
            id = baseEnd,
            startedAtLabel = "02 Dec, 04:00 PM",
            durationMinutes = 15,
            distanceKm = 6.0,
            topSpeedKmh = 58,
            avgSpeedKmh = 24,
            avgMileageKmpl = 48,
            endOdoKm = 1006.0,
            startedAtMs = baseEnd - 15 * 60_000L,
            endedAtMs = baseEnd,
        )
        val sixtyFiveMinLater = baseEnd + 65 * 60_000L
        val secondLongGap = RecordedRideEntry(
            id = sixtyFiveMinLater,
            startedAtLabel = "02 Dec, 05:05 PM",
            durationMinutes = 10,
            distanceKm = 4.0,
            topSpeedKmh = 60,
            avgSpeedKmh = 24,
            avgMileageKmpl = 50,
            endOdoKm = 1010.0,
            startedAtMs = sixtyFiveMinLater,
            endedAtMs = sixtyFiveMinLater + 10 * 60_000L,
        )

        val separateByGap = RideRecorder.mergeOrPrependRide(listOf(first), secondLongGap, mergeUnderOneHour = true)
        assertEquals(2, separateByGap.size)

        val tenMinLater = baseEnd + 10 * 60_000L
        val secondShortGap = secondLongGap.copy(startedAtMs = tenMinLater, endedAtMs = tenMinLater + 10 * 60_000L)
        val separateByToggle = RideRecorder.mergeOrPrependRide(listOf(first), secondShortGap, mergeUnderOneHour = false)
        assertEquals(2, separateByToggle.size)
    }
}
