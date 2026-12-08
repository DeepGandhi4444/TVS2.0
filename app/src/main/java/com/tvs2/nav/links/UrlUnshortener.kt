package com.tvs2.nav.links

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class ResolvedDestination(
    val latitude: Double,
    val longitude: Double,
    val label: String?,
    val resolvedUrl: String,
)

sealed interface ResolutionResult {
    data class Success(val destination: ResolvedDestination) : ResolutionResult
    data class Error(val message: String, val lastUrl: String? = null) : ResolutionResult
}

/**
 * Expands shortened WhatsApp/Google Maps URLs (`maps.app.goo.gl`, `goo.gl/maps`, etc.)
 * locally on-device using manual redirect hops and HTML metadata fallback.
 */
class UrlUnshortener(
    baseClient: OkHttpClient = defaultClient(),
) {
    private val client: OkHttpClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun resolve(
        url: String,
        fallbackLabel: String? = null,
        maxHops: Int = 8,
    ): ResolutionResult = withContext(Dispatchers.IO) {
        SharedLocationParser.extractCoordinatesFromUrl(url)?.let { direct ->
            return@withContext ResolutionResult.Success(
                ResolvedDestination(
                    latitude = direct.latitude,
                    longitude = direct.longitude,
                    label = SharedLocationParser.extractLabelFromUrl(url) ?: fallbackLabel,
                    resolvedUrl = url,
                ),
            )
        }

        var currentUrl = url
        repeat(maxHops) {
            val parsedHttpUrl = currentUrl.toHttpUrlOrNull()
                ?: return@withContext ResolutionResult.Error("Invalid URL: $currentUrl", currentUrl)

            val request = Request.Builder()
                .url(parsedHttpUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .get()
                .build()

            val response = runCatching { client.newCall(request).execute() }
                .getOrElse { ex ->
                    return@withContext ResolutionResult.Error(
                        message = ex.message ?: "Network error resolving URL",
                        lastUrl = currentUrl,
                    )
                }

            response.use { res ->
                val location = res.header("Location")
                if (res.code in 300..399 && !location.isNullOrBlank()) {
                    val nextUrl = parsedHttpUrl.resolve(location)?.toString() ?: location
                    SharedLocationParser.extractCoordinatesFromUrl(nextUrl)?.let { coords ->
                        return@withContext ResolutionResult.Success(
                            ResolvedDestination(
                                latitude = coords.latitude,
                                longitude = coords.longitude,
                                label = SharedLocationParser.extractLabelFromUrl(nextUrl) ?: fallbackLabel,
                                resolvedUrl = nextUrl,
                            ),
                        )
                    }
                    currentUrl = nextUrl
                    return@repeat
                }

                // Non-redirect final response: check final URL then HTML metadata/body patterns.
                SharedLocationParser.extractCoordinatesFromUrl(currentUrl)?.let { coords ->
                    return@withContext ResolutionResult.Success(
                        ResolvedDestination(
                            latitude = coords.latitude,
                            longitude = coords.longitude,
                            label = SharedLocationParser.extractLabelFromUrl(currentUrl) ?: fallbackLabel,
                            resolvedUrl = currentUrl,
                        ),
                    )
                }

                val bodySnippet = runCatching {
                    res.body?.charStream()?.use { reader ->
                        val buf = CharArray(MAX_BODY_CHARS)
                        val read = reader.read(buf)
                        if (read > 0) String(buf, 0, read) else ""
                    } ?: ""
                }.getOrDefault("")

                extractCoordinatesFromHtml(bodySnippet)?.let { htmlCoords ->
                    val title = extractHtmlTitle(bodySnippet) ?: fallbackLabel
                    return@withContext ResolutionResult.Success(
                        ResolvedDestination(
                            latitude = htmlCoords.latitude,
                            longitude = htmlCoords.longitude,
                            label = title,
                            resolvedUrl = currentUrl,
                        ),
                    )
                }

                val metaRefreshTarget = extractMetaRefreshUrl(bodySnippet)
                if (metaRefreshTarget != null) {
                    val resolvedRefresh = parsedHttpUrl.resolve(metaRefreshTarget)?.toString() ?: metaRefreshTarget
                    SharedLocationParser.extractCoordinatesFromUrl(resolvedRefresh)?.let { coords ->
                        return@withContext ResolutionResult.Success(
                            ResolvedDestination(
                                latitude = coords.latitude,
                                longitude = coords.longitude,
                                label = SharedLocationParser.extractLabelFromUrl(resolvedRefresh) ?: fallbackLabel,
                                resolvedUrl = resolvedRefresh,
                            ),
                        )
                    }
                    currentUrl = resolvedRefresh
                    return@repeat
                }

                return@withContext ResolutionResult.Error(
                    message = "No coordinates found in final page (HTTP ${res.code})",
                    lastUrl = currentUrl,
                )
            }
        }

        ResolutionResult.Error("Exceeded $maxHops redirect hops", currentUrl)
    }

    internal fun extractCoordinatesFromHtml(html: String): LatLngPoint? {
        if (html.isEmpty()) return null

        SharedLocationParser.extractCoordinatesFromUrl(html)?.let { return it }

        val centerParam = CENTER_REGEX.find(html)
        if (centerParam != null) {
            val point = LatLngPoint(
                centerParam.groupValues[1].toDouble(),
                centerParam.groupValues[2].toDouble(),
            )
            if (point.isValid()) return point
        }

        val jsonPair = JSON_COORD_PAIR_REGEX.find(html)
        if (jsonPair != null) {
            val point = LatLngPoint(
                jsonPair.groupValues[1].toDouble(),
                jsonPair.groupValues[2].toDouble(),
            )
            if (point.isValid()) return point
        }

        return null
    }

    internal fun extractMetaRefreshUrl(html: String): String? =
        META_REFRESH_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()

    internal fun extractHtmlTitle(html: String): String? {
        val raw = OG_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?: TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)
            ?: return null
        val cleaned = raw.replace(" - Google Maps", "").trim()
        return cleaned.takeIf { it.isNotEmpty() && !it.equals("Google Maps", ignoreCase = true) }
    }

    companion object {
        private const val MAX_BODY_CHARS = 256 * 1024
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val CENTER_REGEX = Regex("""center=(-?\d{1,3}\.\d+)(?:%2C|,)(-?\d{1,3}\.\d+)""", RegexOption.IGNORE_CASE)
        private val JSON_COORD_PAIR_REGEX = Regex("""\[null,null,(-?\d{1,3}\.\d{4,}),(-?\d{1,3}\.\d{4,})\]""")
        private val META_REFRESH_REGEX = Regex(
            """<meta[^>]+http-equiv=["']?refresh["']?[^>]+url=([^"'>\s]+)""",
            RegexOption.IGNORE_CASE,
        )
        private val OG_TITLE_REGEX = Regex(
            """<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        private val TITLE_REGEX = Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
