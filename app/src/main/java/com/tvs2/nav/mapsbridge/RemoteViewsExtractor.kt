package com.tvs2.nav.mapsbridge

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import com.tvs2.nav.navigation.PictogramMapper

data class ExtractedMapsNotification(
    val distanceToTurnMeters: Int,
    val roadOrInstruction: String,
    val etaMinutes: Int,
    val totalDistanceLeftMeters: Int,
    val arrowBitmap: Bitmap?,
    val rawTitle: String,
    val rawText: String,
    val rawSubText: String,
)

/**
 * Extracts turn distance, road name, remaining ETA/distance, and maneuver arrow [Bitmap]
 * from live Google Maps (`com.google.android.apps.maps`) ongoing navigation notifications.
 *
 * Google Maps omits structured maneuver IDs from [Notification.extras], typically placing
 * `"350 m · Western Express Hwy"` or separate `TextView`s inside [Notification.contentView] /
 * [Notification.bigContentView] while rendering the turn/flyover arrow solely inside an
 * [ImageView] or large icon.
 */
object RemoteViewsExtractor {

    private val distanceRegex = Regex("""(\d+(?:[.,]\d+)?)\s*(km|m|mi|ft)\b""", RegexOption.IGNORE_CASE)
    private val etaRegex = Regex(
        """(?:(\d+)\s*(?:hrs?|h)\s*)?(\d+)\s*(?:mins?|minutes?)\b|(\d+)\s*(?:hrs?|h)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun extract(context: Context, notification: Notification): ExtractedMapsNotification? {
        val extras = notification.extras
        val extraTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val extraTitleBig = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim().orEmpty()
        val extraText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val extraBigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val extraSub = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()

        val collectedTexts = mutableListOf<String>()
        val collectedBitmaps = mutableListOf<Bitmap>()

        // Prefer expanded bigContentView first, then standard contentView
        @Suppress("DEPRECATION")
        val viewsToInspect = listOfNotNull(notification.bigContentView, notification.contentView)
        for (rv in viewsToInspect) {
            inspectRemoteViews(context, rv, collectedTexts, collectedBitmaps)
        }

        // Large icon is often the turn maneuver bitmap on modern Google Maps versions
        extractLargeIconBitmap(context, notification)?.let { collectedBitmaps.add(0, it) }

        val bestArrow = selectBestArrowBitmap(collectedBitmaps)
        val combinedTexts = (listOf(extraTitle, extraTitleBig, extraText, extraBigText, extraSub) + collectedTexts)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        if (combinedTexts.isEmpty() && bestArrow == null) return null

        val parsed = parseNotificationStrings(
            title = extraTitle.ifEmpty { extraTitleBig },
            text = extraText.ifEmpty { extraBigText },
            subText = extraSub,
            allTexts = combinedTexts,
        )

        return ExtractedMapsNotification(
            distanceToTurnMeters = parsed.distanceToTurnMeters,
            roadOrInstruction = parsed.roadOrInstruction,
            etaMinutes = parsed.etaMinutes,
            totalDistanceLeftMeters = parsed.totalDistanceLeftMeters,
            arrowBitmap = bestArrow,
            rawTitle = extraTitle.ifEmpty { extraTitleBig },
            rawText = extraText.ifEmpty { extraBigText },
            rawSubText = extraSub,
        )
    }

    internal data class ParsedTexts(
        val distanceToTurnMeters: Int,
        val roadOrInstruction: String,
        val etaMinutes: Int,
        val totalDistanceLeftMeters: Int,
    )

    /**
     * Pure-Kotlin string parser (directly unit-testable without `Notification` / `RemoteViews`).
     *
     * Handles real Google Maps formats such as:
     * - title `"350 m"`, text `"Western Express Hwy"`, subText `"18 min · 6.4 km"`
     * - title `"350 m · Western Express Hwy"`, text `"Exit toward BKC"`, subText `"18 min (6.4 km) · 11:25 pm"`
     * - title `"Western Express Hwy"`, text `"1.2 km"`, subText `"12 min · 4.8 km"`
     */
    internal fun parseNotificationStrings(
        title: String,
        text: String,
        subText: String,
        allTexts: List<String> = listOf(title, text, subText),
    ): ParsedTexts {
        var turnDistanceMeters = 0
        var roadText = ""

        val candidates = (listOf(title, text) + allTexts)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        for (candidate in candidates) {
            if (isTripSummaryLine(candidate)) continue

            // Split around bullet separators ("350 m · Western Express Hwy")
            val parts = candidate.split("·", "•", "|", "-")
                .map { it.trim() }
                .filter { it.isNotEmpty() }

            for (part in parts) {
                val dist = parseDistanceMeters(part)
                if (dist != null && turnDistanceMeters == 0 && part.length <= 16) {
                    turnDistanceMeters = dist
                } else if (roadText.isEmpty() && dist == null && !isTripSummaryLine(part)) {
                    roadText = part
                }
            }

            if (turnDistanceMeters == 0) {
                val m = distanceRegex.find(candidate)
                if (m != null) {
                    turnDistanceMeters = toMeters(m.groupValues[1], m.groupValues[2])
                    val remainder = candidate.replace(m.value, "").trim(' ', '·', '•', '-', ':')
                    if (roadText.isEmpty() && remainder.isNotEmpty() && !isTripSummaryLine(remainder)) {
                        roadText = remainder
                    }
                }
            }

            if (turnDistanceMeters > 0 && roadText.isNotEmpty()) break
        }

        if (roadText.isEmpty()) {
            roadText = candidates.firstOrNull { parseDistanceMeters(it) == null && !isTripSummaryLine(it) }
                ?: title.ifEmpty { text }.ifEmpty { "Navigate" }
        }

        // Parse remaining ETA & total distance from subText / summary line
        val summaryLine = (listOf(subText, text) + allTexts)
            .firstOrNull { isTripSummaryLine(it) }
            ?: subText

        val etaMinutes = parseEtaMinutes(summaryLine)
        val totalDistanceLeftMeters = parseDistanceMeters(summaryLine) ?: turnDistanceMeters

        return ParsedTexts(
            distanceToTurnMeters = turnDistanceMeters.coerceAtLeast(0),
            roadOrInstruction = PictogramMapper.optimiseInstruction(roadText),
            etaMinutes = etaMinutes.coerceAtLeast(0),
            totalDistanceLeftMeters = totalDistanceLeftMeters.coerceAtLeast(0),
        )
    }

    internal fun parseDistanceMeters(input: String): Int? {
        val m = distanceRegex.find(input) ?: return null
        return toMeters(m.groupValues[1], m.groupValues[2])
    }

    internal fun parseEtaMinutes(input: String): Int {
        val m = etaRegex.find(input) ?: return 0
        val standAloneHours = m.groupValues[3].toIntOrNull()
        if (standAloneHours != null) return standAloneHours * 60
        val hours = m.groupValues[1].toIntOrNull() ?: 0
        val mins = m.groupValues[2].toIntOrNull() ?: 0
        return hours * 60 + mins
    }

    private fun isTripSummaryLine(line: String): Boolean {
        val hasMin = etaRegex.containsMatchIn(line)
        val lower = line.lowercase()
        return hasMin || lower.contains("eta") || (line.contains("·") && distanceRegex.containsMatchIn(line) && hasMin)
    }

    private fun toMeters(numberStr: String, unitStr: String): Int {
        val value = numberStr.replace(',', '.').toDoubleOrNull() ?: return 0
        return when (unitStr.lowercase()) {
            "km" -> (value * 1000.0).toInt()
            "mi" -> (value * 1609.34).toInt()
            "ft" -> (value * 0.3048).toInt()
            else -> value.toInt()
        }
    }

    private fun inspectRemoteViews(
        context: Context,
        rv: RemoteViews,
        textsOut: MutableList<String>,
        bitmapsOut: MutableList<Bitmap>,
    ) {
        runCatching {
            val container = FrameLayout(context)
            val root = rv.apply(context, container)
            traverseViewHierarchy(root, textsOut, bitmapsOut)
        }
    }

    private fun traverseViewHierarchy(
        view: View,
        textsOut: MutableList<String>,
        bitmapsOut: MutableList<Bitmap>,
    ) {
        if (view.visibility == View.VISIBLE) {
            when (view) {
                is TextView -> {
                    val text = view.text?.toString()?.trim().orEmpty()
                    if (text.isNotEmpty()) textsOut.add(text)
                }
                is ImageView -> {
                    drawableToBitmap(view.drawable)?.let { bmp ->
                        if (bmp.width in 16..512 && bmp.height in 16..512) {
                            bitmapsOut.add(bmp)
                        }
                    }
                }
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                traverseViewHierarchy(view.getChildAt(i), textsOut, bitmapsOut)
            }
        }
    }

    private fun extractLargeIconBitmap(context: Context, notification: Notification): Bitmap? {
        val largeIcon: Icon? = notification.getLargeIcon()
        if (largeIcon != null) {
            val drawable = runCatching { largeIcon.loadDrawable(context) }.getOrNull()
            drawableToBitmap(drawable)?.let { return it }
        }
        @Suppress("DEPRECATION")
        val legacyLargeIcon = notification.largeIcon
        if (legacyLargeIcon != null) return legacyLargeIcon
        return null
    }

    private fun selectBestArrowBitmap(bitmaps: List<Bitmap>): Bitmap? {
        if (bitmaps.isEmpty()) return null
        // Maneuver icons are nearly square and non-trivial (not 1-color backgrounds)
        return bitmaps.firstOrNull { bmp ->
            val ratio = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
            ratio in 0.6f..1.6f && bmp.width >= 24 && bmp.height >= 24
        } ?: bitmaps.firstOrNull()
    }

    private fun drawableToBitmap(drawable: Drawable?): Bitmap? {
        if (drawable == null) return null
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: 96
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: 96
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }
}
