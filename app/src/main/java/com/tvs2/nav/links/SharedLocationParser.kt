package com.tvs2.nav.links

import android.content.Intent
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Pure parsed representation of a location share coming from WhatsApp, Google Maps,
 * a browser link, `geo:` URI, or pasted user input.
 */
sealed interface ParsedShareInput {
    val label: String?
    val rawInput: String

    data class Coordinates(
        val latitude: Double,
        val longitude: Double,
        override val label: String?,
        override val rawInput: String,
    ) : ParsedShareInput

    data class NeedsResolution(
        val url: String,
        override val label: String?,
        override val rawInput: String,
    ) : ParsedShareInput

    data class Query(
        val query: String,
        override val label: String?,
        override val rawInput: String,
    ) : ParsedShareInput
}

data class LatLngPoint(
    val latitude: Double,
    val longitude: Double,
) {
    fun isValid(): Boolean =
        latitude in -90.0..90.0 &&
            longitude in -180.0..180.0 &&
            !(latitude == 0.0 && longitude == 0.0)
}

/**
 * Extracts coordinates, short links, and place labels from Android intents and raw share text.
 */
object SharedLocationParser {

    private val urlRegex = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    // Common Google Maps & WhatsApp coordinate patterns in URLs
    private val atCoordsRegex = Regex("""@(-?\d{1,3}\.\d+),(-?\d{1,3}\.\d+)""")
    private val embedded3d4dRegex = Regex("""!3d(-?\d{1,3}\.\d+)!4d(-?\d{1,3}\.\d+)""")
    private val queryParamCoordsRegex = Regex(
        """[?&](?:q|ll|sll|center|destination|query|daddr)=([^&#]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val pathPairCoordsRegex = Regex("""/(?:dir//|place/|search/)(-?\d{1,3}\.\d+),(-?\d{1,3}\.\d+)""")
    private val plainLatLngRegex = Regex("""(-?\d{1,3}\.\d{3,})\s*,\s*(-?\d{1,3}\.\d{3,})""")
    private val geoParenLabelRegex = Regex("""^\((-?\d{1,3}\.\d+),(-?\d{1,3}\.\d+)\)$""")
    private val trailingParenLabelRegex = Regex("""^(-?\d{1,3}\.\d+),(-?\d{1,3}\.\d+)\s*\((.+)\)$""")

    fun parseIntent(intent: Intent?): ParsedShareInput? {
        if (intent == null) return null
        val action = intent.action
        val dataUri = intent.data

        if (action == Intent.ACTION_VIEW && dataUri != null) {
            if (dataUri.scheme.equals("geo", ignoreCase = true)) {
                return parseGeoSchemeSpecificPart(dataUri.schemeSpecificPart.orEmpty(), dataUri.toString())
            }
            return parseRawInput(
                text = dataUri.toString(),
                title = intent.getStringExtra(Intent.EXTRA_TITLE),
                subject = intent.getStringExtra(Intent.EXTRA_SUBJECT),
            )
        }

        if (action == Intent.ACTION_SEND || action == Intent.ACTION_SENDTO) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                ?: dataUri?.toString()
                ?: return null
            return parseRawInput(
                text = sharedText,
                title = intent.getStringExtra(Intent.EXTRA_TITLE),
                subject = intent.getStringExtra(Intent.EXTRA_SUBJECT),
            )
        }

        if (dataUri != null) {
            return parseRawInput(dataUri.toString())
        }
        return null
    }

    /**
     * Parses a `geo:` URI's scheme-specific part, e.g.:
     * - `19.0760,72.8777`
     * - `19.0760,72.8777?q=Gateway+of+India`
     * - `0,0?q=19.0760,72.8777(Pin+Label)`
     */
    fun parseGeoSchemeSpecificPart(ssp: String, rawUri: String = "geo:$ssp"): ParsedShareInput? {
        val trimmed = ssp.trim()
        if (trimmed.isEmpty()) return null

        val parts = trimmed.split("?", limit = 2)
        val baseCoords = parseLatLngPair(parts[0])
        val queryPart = parts.getOrNull(1).orEmpty()
        val qValue = extractQueryParam(queryPart, "q")

        if (qValue != null) {
            val decodedQ = urlDecode(qValue).trim()
            trailingParenLabelRegex.matchEntire(decodedQ)?.let { match ->
                val lat = match.groupValues[1].toDoubleOrNull()
                val lng = match.groupValues[2].toDoubleOrNull()
                val label = match.groupValues[3].trim().ifEmpty { null }
                if (lat != null && lng != null && LatLngPoint(lat, lng).isValid()) {
                    return ParsedShareInput.Coordinates(lat, lng, label, rawUri)
                }
            }
            parseLatLngPair(decodedQ)?.let { qCoords ->
                return ParsedShareInput.Coordinates(qCoords.latitude, qCoords.longitude, null, rawUri)
            }
            if (baseCoords != null && baseCoords.isValid()) {
                return ParsedShareInput.Coordinates(
                    baseCoords.latitude,
                    baseCoords.longitude,
                    decodedQ.ifEmpty { null },
                    rawUri,
                )
            }
            return ParsedShareInput.Query(decodedQ, decodedQ, rawUri)
        }

        if (baseCoords != null && baseCoords.isValid()) {
            return ParsedShareInput.Coordinates(baseCoords.latitude, baseCoords.longitude, null, rawUri)
        }
        return null
    }

    /**
     * Parses free-form shared text (WhatsApp / Google Maps Share / pasted text) and optional extras.
     */
    fun parseRawInput(
        text: String,
        title: String? = null,
        subject: String? = null,
    ): ParsedShareInput? {
        val raw = text.trim()
        if (raw.isEmpty()) return null

        if (raw.startsWith("geo:", ignoreCase = true)) {
            return parseGeoSchemeSpecificPart(raw.substring(4), raw)
        }

        val firstUrl = urlRegex.find(raw)?.value?.trimEnd('.', ',', ';', ')')
        val strippedLabel = buildCleanLabel(raw, firstUrl, title, subject)

        if (firstUrl != null) {
            extractCoordinatesFromUrl(firstUrl)?.let { point ->
                val urlLabel = extractLabelFromUrl(firstUrl) ?: strippedLabel
                return ParsedShareInput.Coordinates(point.latitude, point.longitude, urlLabel, raw)
            }
            return ParsedShareInput.NeedsResolution(firstUrl, strippedLabel, raw)
        }

        parseLatLngPair(raw)?.let { point ->
            return ParsedShareInput.Coordinates(point.latitude, point.longitude, strippedLabel, raw)
        }

        return ParsedShareInput.Query(
            query = raw,
            label = strippedLabel ?: raw.take(40),
            rawInput = raw,
        )
    }

    fun extractCoordinatesFromUrl(url: String): LatLngPoint? {
        // Prioritize exact place marker (!3d/!4d) over viewport center (@lat,lng) when available.
        embedded3d4dRegex.find(url)?.let { match ->
            val point = LatLngPoint(match.groupValues[1].toDouble(), match.groupValues[2].toDouble())
            if (point.isValid()) return point
        }

        for (match in queryParamCoordsRegex.findAll(url)) {
            val decoded = urlDecode(match.groupValues[1]).trim()
            trailingParenLabelRegex.matchEntire(decoded)?.let { p ->
                val point = LatLngPoint(p.groupValues[1].toDouble(), p.groupValues[2].toDouble())
                if (point.isValid()) return point
            }
            geoParenLabelRegex.matchEntire(decoded)?.let { p ->
                val point = LatLngPoint(p.groupValues[1].toDouble(), p.groupValues[2].toDouble())
                if (point.isValid()) return point
            }
            parseLatLngPair(decoded)?.let { point ->
                if (point.isValid()) return point
            }
        }

        atCoordsRegex.find(url)?.let { match ->
            val point = LatLngPoint(match.groupValues[1].toDouble(), match.groupValues[2].toDouble())
            if (point.isValid()) return point
        }

        pathPairCoordsRegex.find(url)?.let { match ->
            val point = LatLngPoint(match.groupValues[1].toDouble(), match.groupValues[2].toDouble())
            if (point.isValid()) return point
        }

        return null
    }

    fun extractLabelFromUrl(url: String): String? {
        val placeMatch = Regex("""/maps/place/([^/@?#]+)""").find(url)
        if (placeMatch != null) {
            val candidate = urlDecode(placeMatch.groupValues[1]).replace('+', ' ').trim()
            if (candidate.isNotEmpty() && parseLatLngPair(candidate) == null) {
                return candidate
            }
        }
        val qMatch = queryParamCoordsRegex.find(url)
        if (qMatch != null) {
            val decoded = urlDecode(qMatch.groupValues[1]).replace('+', ' ').trim()
            trailingParenLabelRegex.matchEntire(decoded)?.let { return it.groupValues[3].trim() }
            if (parseLatLngPair(decoded) == null && decoded.isNotEmpty()) {
                return decoded
            }
        }
        return null
    }

    fun parseLatLngPair(input: String): LatLngPoint? {
        val m = plainLatLngRegex.find(input) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lng = m.groupValues[2].toDoubleOrNull() ?: return null
        val point = LatLngPoint(lat, lng)
        return point.takeIf { it.isValid() }
    }

    private fun buildCleanLabel(
        raw: String,
        url: String?,
        title: String?,
        subject: String?,
    ): String? {
        val explicit = listOfNotNull(title, subject)
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("http", ignoreCase = true) }

        val withoutUrl = if (url != null) raw.replace(url, "") else raw
        val cleaned = withoutUrl
            .lineSequence()
            .map { it.trim() }
            .filter { line ->
                line.isNotEmpty() &&
                    !line.equals("Shared location", ignoreCase = true) &&
                    !line.equals("Location", ignoreCase = true) &&
                    !line.equals("Check out this place", ignoreCase = true)
            }
            .joinToString(" - ")
            .trim(' ', '-', ':', '\n', '\r')

        return when {
            cleaned.isNotEmpty() -> cleaned.take(64)
            explicit != null -> explicit.take(64)
            else -> null
        }
    }

    private fun extractQueryParam(queryString: String, key: String): String? {
        if (queryString.isEmpty()) return null
        return queryString.split("&")
            .firstOrNull { it.startsWith("$key=", ignoreCase = true) }
            ?.substringAfter("=")
    }

    private fun urlDecode(value: String): String =
        runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)
}
