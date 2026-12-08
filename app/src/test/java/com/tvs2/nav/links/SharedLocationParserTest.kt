package com.tvs2.nav.links

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedLocationParserTest {

    @Test
    fun `parses whatsapp shared location text with google maps URL`() {
        val shareText = "Shared location\nhttps://maps.google.com/?q=19.0760,72.8777"
        val parsed = SharedLocationParser.parseRawInput(shareText)
        assertTrue(parsed is ParsedShareInput.Coordinates)
        val coords = parsed as ParsedShareInput.Coordinates
        assertEquals(19.0760, coords.latitude, 0.0001)
        assertEquals(72.8777, coords.longitude, 0.0001)
    }

    @Test
    fun `parses google maps short URL as NeedsResolution`() {
        val shareText = "Gateway of India\nhttps://maps.app.goo.gl/xyz123"
        val parsed = SharedLocationParser.parseRawInput(shareText)
        assertTrue(parsed is ParsedShareInput.NeedsResolution)
        val pending = parsed as ParsedShareInput.NeedsResolution
        assertEquals("https://maps.app.goo.gl/xyz123", pending.url)
        assertEquals("Gateway of India", pending.label)
    }

    @Test
    fun `parses geo URI with label`() {
        val parsed = SharedLocationParser.parseGeoSchemeSpecificPart("0,0?q=12.9716,77.5946(Cubbon+Park)")
        assertTrue(parsed is ParsedShareInput.Coordinates)
        val coords = parsed as ParsedShareInput.Coordinates
        assertEquals(12.9716, coords.latitude, 0.0001)
        assertEquals(77.5946, coords.longitude, 0.0001)
        assertEquals("Cubbon Park", coords.label)
    }

    @Test
    fun `unshortener follows 302 redirect chain and extracts embedded 3d4d coordinates`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .addHeader(
                        "Location",
                        "https://www.google.com/maps/place/TVS+Showroom/@19.1136,72.8697,17z/data=!3d19.1142!4d72.8705",
                    ),
            )

            val shortUrl = server.url("/short123").toString()
            val result = UrlUnshortener().resolve(shortUrl)
            assertTrue(result is ResolutionResult.Success)
            val dest = (result as ResolutionResult.Success).destination
            assertEquals(19.1142, dest.latitude, 0.0001)
            assertEquals(72.8705, dest.longitude, 0.0001)
            assertEquals("TVS Showroom", dest.label)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `unshortener falls back to og image center metadata in HTML`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        """
                        <html><head>
                        <meta property="og:title" content="Bandra Worli Sea Link - Google Maps"/>
                        <meta property="og:image" content="https://maps.google.com/maps/api/staticmap?center=19.0301%2C72.8153&zoom=15"/>
                        </head></html>
                        """.trimIndent(),
                    ),
            )

            val url = server.url("/maps").toString()
            val result = UrlUnshortener().resolve(url)
            assertTrue(result is ResolutionResult.Success)
            val dest = (result as ResolutionResult.Success).destination
            assertEquals(19.0301, dest.latitude, 0.0001)
            assertEquals(72.8153, dest.longitude, 0.0001)
            assertEquals("Bandra Worli Sea Link", dest.label)
        } finally {
            server.shutdown()
        }
    }
}
