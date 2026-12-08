package com.tvs2.nav.mapsbridge

import com.tvs2.nav.navigation.NavManeuver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class MapsNotificationParserTest {

    @Test
    fun `parses typical google maps turn and summary strings`() {
        val parsed = RemoteViewsExtractor.parseNotificationStrings(
            title = "350 m · Western Express Hwy",
            text = "Keep right to take the flyover",
            subText = "18 min · 6.4 km · 11:25 pm",
        )
        assertEquals(350, parsed.distanceToTurnMeters)
        assertEquals("Western Express Hwy", parsed.roadOrInstruction)
        assertEquals(18, parsed.etaMinutes)
        assertEquals(6400, parsed.totalDistanceLeftMeters)
    }

    @Test
    fun `parses kilometer distance and hour plus minute ETA`() {
        val parsed = RemoteViewsExtractor.parseNotificationStrings(
            title = "1.4 km",
            text = "Sion Panvel Expy",
            subText = "1 hr 12 min (42.5 km)",
        )
        assertEquals(1400, parsed.distanceToTurnMeters)
        assertEquals("Sion Panvel Expy", parsed.roadOrInstruction)
        assertEquals(72, parsed.etaMinutes)
        assertEquals(42_500, parsed.totalDistanceLeftMeters)
    }

    @Test
    fun `arrow bitmap classifier distinguishes keep right flyover from keep left service road and turns`() {
        val classifier = ArrowBitmapClassifier(context = null)

        val rightTurnImg = renderSyntheticArgb(32, 32) { setPx ->
            drawLine(setPx, 10, 30, 10, 12, 3)
            drawLine(setPx, 10, 12, 28, 12, 3)
            drawLine(setPx, 28, 12, 20, 4, 2)
            drawLine(setPx, 28, 12, 20, 20, 2)
        }
        assertEquals(NavManeuver.TURN_RIGHT, classifier.classifyArgb(rightTurnImg, 32, 32).maneuver)

        val leftTurnImg = renderSyntheticArgb(32, 32) { setPx ->
            drawLine(setPx, 22, 30, 22, 12, 3)
            drawLine(setPx, 22, 12, 4, 12, 3)
            drawLine(setPx, 4, 12, 12, 4, 2)
            drawLine(setPx, 4, 12, 12, 20, 2)
        }
        assertEquals(NavManeuver.TURN_LEFT, classifier.classifyArgb(leftTurnImg, 32, 32).maneuver)

        val keepRightFlyover = renderTemplateAtSize(NavManeuver.KEEP_RIGHT, 32)
        assertEquals(NavManeuver.KEEP_RIGHT, classifier.classifyArgb(keepRightFlyover, 32, 32).maneuver)

        val keepLeftService = renderTemplateAtSize(NavManeuver.KEEP_LEFT, 32)
        assertEquals(NavManeuver.KEEP_LEFT, classifier.classifyArgb(keepLeftService, 32, 32).maneuver)
    }

    @Test
    fun `calibration overrides builtin classification deterministically`() {
        val classifier = ArrowBitmapClassifier(context = null)
        val sample = renderTemplateAtSize(NavManeuver.STRAIGHT, 24)
        val initial = classifier.classifyArgb(sample, 24, 24)
        classifier.saveCalibration(initial.fingerprintHex, initial.grid16x16, NavManeuver.KEEP_RIGHT)

        val after = classifier.classifyArgb(sample, 24, 24)
        assertEquals(NavManeuver.KEEP_RIGHT, after.maneuver)
        assertTrue(after.matchedByCalibration)
        assertEquals(1.0f, after.confidence, 0.001f)
    }

    private fun renderTemplateAtSize(maneuver: NavManeuver, size: Int): IntArray {
        val grid = ArrowBitmapClassifier.BUILTIN_TEMPLATES.getValue(maneuver)
        val out = IntArray(size * size)
        for (y in 0 until size) {
            val gy = (y * 16) / size
            for (x in 0 until size) {
                val gx = (x * 16) / size
                val alpha = (grid[gy * 16 + gx] * 255f).roundToInt().coerceIn(0, 255)
                out[y * size + x] = (alpha shl 24) or 0x00FFFFFF
            }
        }
        return out
    }

    private inline fun renderSyntheticArgb(
        width: Int,
        height: Int,
        draw: (setPx: (Int, Int) -> Unit) -> Unit,
    ): IntArray {
        val buf = IntArray(width * height) // transparent background
        draw { x, y ->
            if (x in 0 until width && y in 0 until height) {
                buf[y * width + x] = 0xFFFFFFFF.toInt()
            }
        }
        return buf
    }

    private fun drawLine(setPx: (Int, Int) -> Unit, x0: Int, y0: Int, x1: Int, y1: Int, thickness: Int) {
        val steps = max(abs(x1 - x0), abs(y1 - y0)).coerceAtLeast(1) * 2
        val rad = (thickness - 1).coerceAtLeast(0)
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val cx = (x0 + (x1 - x0) * t).roundToInt()
            val cy = (y0 + (y1 - y0) * t).roundToInt()
            for (dy in -rad..rad) {
                for (dx in -rad..rad) {
                    setPx(cx + dx, cy + dy)
                }
            }
        }
    }
}
