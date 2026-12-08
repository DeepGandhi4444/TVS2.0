package com.tvs2.nav.mapsbridge

import android.content.Context
import android.graphics.Bitmap
import com.tvs2.nav.navigation.NavManeuver
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class ArrowClassificationResult(
    val maneuver: NavManeuver,
    val confidence: Float,
    val matchedByCalibration: Boolean,
    val fingerprintHex: String,
    val grid16x16: FloatArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ArrowClassificationResult) return false
        return maneuver == other.maneuver &&
            confidence == other.confidence &&
            matchedByCalibration == other.matchedByCalibration &&
            fingerprintHex == other.fingerprintHex &&
            grid16x16.contentEquals(other.grid16x16)
    }

    override fun hashCode(): Int {
        var result = maneuver.hashCode()
        result = 31 * result + confidence.hashCode()
        result = 31 * result + matchedByCalibration.hashCode()
        result = 31 * result + fingerprintHex.hashCode()
        result = 31 * result + grid16x16.contentHashCode()
        return result
    }
}

/**
 * Classifies Google Maps notification arrow bitmaps into canonical [NavManeuver]s
 * (including Indian flyover splits: [NavManeuver.KEEP_RIGHT], [NavManeuver.KEEP_LEFT],
 * [NavManeuver.RAMP_LEFT], [NavManeuver.RAMP_RIGHT]).
 *
 * Uses a fast 16x16 alpha/luminance bounding-box normalization + cosine similarity against
 * canonical arrow templates, backed by a persistent user-calibration table keyed by
 * 256-bit spatial fingerprint so any future Google Maps icon update can be learned in 1 tap.
 */
class ArrowBitmapClassifier(
    context: Context? = null,
) {
    private val prefs = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val calibratedTemplates = mutableMapOf<String, Pair<NavManeuver, FloatArray>>()

    init {
        loadCalibratedTemplates()
    }

    fun classify(bitmap: Bitmap): ArrowClassificationResult {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return classifyArgb(pixels, bitmap.width, bitmap.height)
    }

    /**
     * Pure-Kotlin ARGB classifier usable directly from Android and JVM unit tests.
     */
    fun classifyArgb(argb: IntArray, width: Int, height: Int): ArrowClassificationResult {
        val grid = normalizeTo16x16(argb, width, height)
        val fingerprint = toFingerprintHex(grid)

        // 1. Check user-calibrated templates first (handles Play Store icon updates deterministically).
        calibratedTemplates[fingerprint]?.let { (calibratedManeuver, _) ->
            return ArrowClassificationResult(
                maneuver = calibratedManeuver,
                confidence = 1.0f,
                matchedByCalibration = true,
                fingerprintHex = fingerprint,
                grid16x16 = grid,
            )
        }

        var bestCalibrated: Pair<NavManeuver, Float>? = null
        for ((_, entry) in calibratedTemplates) {
            val sim = cosineSimilarity(grid, entry.second)
            if (sim > (bestCalibrated?.second ?: 0f)) {
                bestCalibrated = entry.first to sim
            }
        }
        if (bestCalibrated != null && bestCalibrated.second >= CALIBRATION_THRESHOLD) {
            return ArrowClassificationResult(
                maneuver = bestCalibrated.first,
                confidence = bestCalibrated.second,
                matchedByCalibration = true,
                fingerprintHex = fingerprint,
                grid16x16 = grid,
            )
        }

        // 2. Match against canonical vector-rasterized maneuver templates.
        var bestManeuver = NavManeuver.STRAIGHT
        var bestScore = -1f
        for ((maneuver, template) in BUILTIN_TEMPLATES) {
            val score = cosineSimilarity(grid, template)
            if (score > bestScore) {
                bestScore = score
                bestManeuver = maneuver
            }
        }

        return ArrowClassificationResult(
            maneuver = bestManeuver,
            confidence = bestScore.coerceIn(0f, 1f),
            matchedByCalibration = false,
            fingerprintHex = fingerprint,
            grid16x16 = grid,
        )
    }

    /**
     * Persists a 1-tap calibration mapping from an extracted arrow thumbnail's fingerprint/grid
     * to the chosen [NavManeuver].
     */
    fun saveCalibration(fingerprintHex: String, grid16x16: FloatArray, maneuver: NavManeuver) {
        calibratedTemplates[fingerprintHex] = maneuver to grid16x16.copyOf()
        val encodedGrid = grid16x16.joinToString(",") { "%.2f".format(it) }
        prefs?.edit()?.putString(fingerprintHex, "${maneuver.name}|$encodedGrid")?.apply()
    }

    fun clearCalibrations() {
        calibratedTemplates.clear()
        prefs?.edit()?.clear()?.apply()
    }

    private fun loadCalibratedTemplates() {
        val all = prefs?.all ?: return
        for ((fp, raw) in all) {
            val text = raw as? String ?: continue
            val parts = text.split("|", limit = 2)
            if (parts.size != 2) continue
            val maneuver = runCatching { NavManeuver.valueOf(parts[0]) }.getOrNull() ?: continue
            val floats = parts[1].split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()
            if (floats.size == GRID_LEN) {
                calibratedTemplates[fp] = maneuver to floats
            }
        }
    }

    companion object {
        const val GRID_SIZE = 16
        const val GRID_LEN = GRID_SIZE * GRID_SIZE
        const val LOW_CONFIDENCE_THRESHOLD = 0.68f
        private const val CALIBRATION_THRESHOLD = 0.88f
        private const val PREFS_NAME = "tvs2_arrow_calibration"

        /**
         * Extracts normalized foreground mask `[0f..1f]` on a `16x16` grid.
         * Supports both transparent-alpha white/colored icons and solid-background icons.
         */
        fun normalizeTo16x16(argb: IntArray, width: Int, height: Int): FloatArray {
            if (width <= 0 || height <= 0 || argb.size < width * height) {
                return FloatArray(GRID_LEN)
            }

            // Detect whether icon uses transparency or solid background luminance contrast.
            var hasTransparentBorder = false
            var bgLumaSum = 0f
            var borderCount = 0
            for (x in 0 until width) {
                for (y in listOf(0, height - 1)) {
                    val c = argb[y * width + x]
                    val a = (c ushr 24) and 0xFF
                    if (a < 200) hasTransparentBorder = true
                    bgLumaSum += luminance(c)
                    borderCount++
                }
            }
            val avgBgLuma = bgLumaSum / max(1, borderCount)

            val rawStrength = FloatArray(width * height)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val c = argb[y * width + x]
                    val a = ((c ushr 24) and 0xFF) / 255f
                    rawStrength[y * width + x] = if (hasTransparentBorder) {
                        a
                    } else {
                        abs(luminance(c) - avgBgLuma)
                    }
                }
            }

            return normalizeStrengthGrid(rawStrength, width, height)
        }

        fun toFingerprintHex(grid: FloatArray): String {
            val bytes = ByteArray(GRID_LEN / 8)
            for (i in grid.indices) {
                if (grid[i] >= 0.35f) {
                    val byteIdx = i ushr 3
                    val bitIdx = i and 7
                    bytes[byteIdx] = (bytes[byteIdx].toInt() or (1 shl bitIdx)).toByte()
                }
            }
            return bytes.joinToString("") { "%02X".format(it) }
        }

        fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
            if (a.isEmpty() || a.size != b.size) return 0f
            var sumA = 0f
            var sumB = 0f
            for (i in a.indices) {
                sumA += a[i]
                sumB += b[i]
            }
            val meanA = sumA / a.size
            val meanB = sumB / b.size

            var dot = 0f
            var normA = 0f
            var normB = 0f
            for (i in a.indices) {
                val da = a[i] - meanA
                val db = b[i] - meanB
                dot += da * db
                normA += da * da
                normB += db * db
            }
            val denom = sqrt(normA) * sqrt(normB)
            return if (denom <= 1e-6f) 0f else dot / denom
        }

        private fun luminance(argb: Int): Float {
            val r = ((argb ushr 16) and 0xFF) / 255f
            val g = ((argb ushr 8) and 0xFF) / 255f
            val b = (argb and 0xFF) / 255f
            return 0.299f * r + 0.587f * g + 0.114f * b
        }

        /**
         * Canonical 16x16 arrow templates capturing stems, turn elbows, flyover Y-forks
         * (KEEP_LEFT vs KEEP_RIGHT), sharp chevrons, U-turns, roundabouts, and destination pin.
         */
        internal val BUILTIN_TEMPLATES: Map<NavManeuver, FloatArray> by lazy {
            mapOf(
                NavManeuver.STRAIGHT to drawTemplate { g ->
                    line(g, 8, 15, 8, 1, 2)
                    line(g, 8, 1, 4, 5, 1)
                    line(g, 8, 1, 12, 5, 1)
                },
                NavManeuver.TURN_LEFT to drawTemplate { g ->
                    line(g, 11, 15, 11, 6, 2)
                    line(g, 11, 6, 2, 6, 2)
                    line(g, 2, 6, 6, 2, 1)
                    line(g, 2, 6, 6, 10, 1)
                },
                NavManeuver.TURN_RIGHT to drawTemplate { g ->
                    line(g, 5, 15, 5, 6, 2)
                    line(g, 5, 6, 14, 6, 2)
                    line(g, 14, 6, 10, 2, 1)
                    line(g, 14, 6, 10, 10, 1)
                },
                NavManeuver.SLIGHT_LEFT to drawTemplate { g ->
                    line(g, 10, 15, 10, 9, 2)
                    line(g, 10, 9, 4, 2, 2)
                    line(g, 4, 2, 9, 2, 1)
                    line(g, 4, 2, 4, 7, 1)
                },
                NavManeuver.SLIGHT_RIGHT to drawTemplate { g ->
                    line(g, 6, 15, 6, 9, 2)
                    line(g, 6, 9, 12, 2, 2)
                    line(g, 12, 2, 7, 2, 1)
                    line(g, 12, 2, 12, 7, 1)
                },
                NavManeuver.SHARP_LEFT to drawTemplate { g ->
                    line(g, 12, 15, 12, 4, 2)
                    line(g, 12, 4, 3, 12, 2)
                    line(g, 3, 12, 3, 7, 1)
                    line(g, 3, 12, 8, 12, 1)
                },
                NavManeuver.SHARP_RIGHT to drawTemplate { g ->
                    line(g, 4, 15, 4, 4, 2)
                    line(g, 4, 4, 13, 12, 2)
                    line(g, 13, 12, 13, 7, 1)
                    line(g, 13, 12, 8, 12, 1)
                },
                NavManeuver.KEEP_LEFT to drawTemplate { g ->
                    // Solid main stem branching left + faint/secondary right fork
                    line(g, 8, 15, 8, 9, 2)
                    line(g, 8, 9, 3, 2, 2)
                    line(g, 3, 2, 7, 2, 1)
                    line(g, 3, 2, 3, 6, 1)
                    line(g, 8, 9, 12, 3, 1, intensity = 0.4f)
                },
                NavManeuver.KEEP_RIGHT to drawTemplate { g ->
                    // Solid main stem branching right onto flyover + faint left service road
                    line(g, 8, 15, 8, 9, 2)
                    line(g, 8, 9, 13, 2, 2)
                    line(g, 13, 2, 9, 2, 1)
                    line(g, 13, 2, 13, 6, 1)
                    line(g, 8, 9, 4, 3, 1, intensity = 0.4f)
                },
                NavManeuver.RAMP_LEFT to drawTemplate { g ->
                    line(g, 10, 15, 10, 8, 2)
                    line(g, 10, 8, 4, 2, 2)
                    line(g, 4, 2, 8, 2, 1)
                    line(g, 4, 2, 4, 6, 1)
                    line(g, 10, 8, 10, 1, 1, intensity = 0.4f)
                },
                NavManeuver.RAMP_RIGHT to drawTemplate { g ->
                    line(g, 6, 15, 6, 8, 2)
                    line(g, 6, 8, 12, 2, 2)
                    line(g, 12, 2, 8, 2, 1)
                    line(g, 12, 2, 12, 6, 1)
                    line(g, 6, 8, 6, 1, 1, intensity = 0.4f)
                },
                NavManeuver.U_TURN_LEFT to drawTemplate { g ->
                    line(g, 12, 15, 12, 4, 2)
                    line(g, 12, 4, 5, 4, 2)
                    line(g, 5, 4, 5, 13, 2)
                    line(g, 5, 13, 2, 10, 1)
                    line(g, 5, 13, 8, 10, 1)
                },
                NavManeuver.U_TURN_RIGHT to drawTemplate { g ->
                    line(g, 4, 15, 4, 4, 2)
                    line(g, 4, 4, 11, 4, 2)
                    line(g, 11, 4, 11, 13, 2)
                    line(g, 11, 13, 8, 10, 1)
                    line(g, 11, 13, 14, 10, 1)
                },
                NavManeuver.ROUNDABOUT_ENTER to drawTemplate { g ->
                    line(g, 8, 15, 8, 11, 2)
                    circle(g, 8, 7, 4)
                    line(g, 8, 3, 12, 1, 1)
                },
                NavManeuver.ARRIVE to drawTemplate { g ->
                    circle(g, 8, 5, 3)
                    line(g, 6, 8, 8, 14, 2)
                    line(g, 10, 8, 8, 14, 2)
                },
            )
        }

        private inline fun drawTemplate(block: TemplateCanvas.(FloatArray) -> Unit): FloatArray {
            val raw = FloatArray(GRID_LEN)
            TemplateCanvas.block(raw)
            return normalizeStrengthGrid(raw, GRID_SIZE, GRID_SIZE)
        }

        private fun normalizeStrengthGrid(strength: FloatArray, width: Int, height: Int): FloatArray {
            var minX = width
            var minY = height
            var maxX = -1
            var maxY = -1
            for (y in 0 until height) {
                for (x in 0 until width) {
                    if (strength[y * width + x] > 0.25f) {
                        if (x < minX) minX = x
                        if (y < minY) minY = y
                        if (x > maxX) maxX = x
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (maxX < minX || maxY < minY) return FloatArray(GRID_LEN)
            val boxW = (maxX - minX + 1).toFloat()
            val boxH = (maxY - minY + 1).toFloat()
            val out = FloatArray(GRID_LEN)
            for (gy in 0 until GRID_SIZE) {
                val srcY0 = minY + (gy / GRID_SIZE.toFloat()) * boxH
                val srcY1 = minY + ((gy + 1) / GRID_SIZE.toFloat()) * boxH
                for (gx in 0 until GRID_SIZE) {
                    val srcX0 = minX + (gx / GRID_SIZE.toFloat()) * boxW
                    val srcX1 = minX + ((gx + 1) / GRID_SIZE.toFloat()) * boxW
                    val ix0 = srcX0.toInt().coerceIn(0, width - 1)
                    val ix1 = srcX1.roundToInt().coerceIn(ix0 + 1, width)
                    val iy0 = srcY0.toInt().coerceIn(0, height - 1)
                    val iy1 = srcY1.roundToInt().coerceIn(iy0 + 1, height)
                    var sum = 0f
                    var cnt = 0
                    for (sy in iy0 until iy1) {
                        for (sx in ix0 until ix1) {
                            sum += strength[sy * width + sx]
                            cnt++
                        }
                    }
                    out[gy * GRID_SIZE + gx] = if (cnt > 0) (sum / cnt) else 0f
                }
            }
            return out
        }

        private object TemplateCanvas {
            fun line(
                grid: FloatArray,
                x0: Int,
                y0: Int,
                x1: Int,
                y1: Int,
                thickness: Int,
                intensity: Float = 1f,
            ) {
                val steps = max(abs(x1 - x0), abs(y1 - y0)).coerceAtLeast(1) * 2
                for (i in 0..steps) {
                    val t = i / steps.toFloat()
                    val cx = (x0 + (x1 - x0) * t).roundToInt()
                    val cy = (y0 + (y1 - y0) * t).roundToInt()
                    val rad = (thickness - 1).coerceAtLeast(0)
                    for (dy in -rad..rad) {
                        for (dx in -rad..rad) {
                            val px = cx + dx
                            val py = cy + dy
                            if (px in 0 until GRID_SIZE && py in 0 until GRID_SIZE) {
                                val idx = py * GRID_SIZE + px
                                grid[idx] = max(grid[idx], intensity)
                            }
                        }
                    }
                }
            }

            fun circle(grid: FloatArray, cx: Int, cy: Int, r: Int, intensity: Float = 1f) {
                for (y in 0 until GRID_SIZE) {
                    for (x in 0 until GRID_SIZE) {
                        val d = sqrt(((x - cx) * (x - cx) + (y - cy) * (y - cy)).toFloat())
                        if (abs(d - r) <= 1.1f) {
                            grid[y * GRID_SIZE + x] = max(grid[y * GRID_SIZE + x], intensity)
                        }
                    }
                }
            }
        }
    }
}
