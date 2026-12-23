package dev.homelabtv.data

import java.io.IOException
import okhttp3.MediaType
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class GuideNetworkSafetyTest {
    private val base = guideBaseUrl("http://10.10.20.99:30060")!!

    @Test
    fun `base URL preserves local HTTP and HTTPS while rejecting credentials and nonnetwork schemes`() {
        assertEquals("http://10.10.20.99:30060/", base.toString())
        assertEquals("https://guide.local/epg/", guideBaseUrl("https://guide.local/epg").toString())
        for (url in listOf("", "file:///etc/passwd", "content://local/foo", "ftp://guide.local",
            "http://user:pass@guide.local", "http://guide.local/?key=x", "http://guide.local/#fragment")
        ) assertNull(url, guideBaseUrl(url))
    }

    @Test
    fun `only same origin artwork endpoints are accepted`() {
        assertEquals("http://10.10.20.99:30060/static/logos/2.1.png", safeGuideArtwork("/static/logos/2.1.png", base))
        val proxy = "http://10.10.20.99:30060/img?u=https%3A%2F%2Fcdn2.titantv.com%2Flogo.png"
        assertEquals(proxy, safeGuideArtwork(proxy, base))
        for (url in listOf(
            "file:///data/local/tmp/private.png", "content://other.provider/image",
            "https://10.10.20.99:30060/img?u=abc", "http://10.10.20.99:30061/img?u=abc",
            "http://example.invalid/static/logos/a.png", "//other.local/img?u=abc",
            "http://user@10.10.20.99:30060/static/logos/a.png", "/api/guide", "/static/logos/../admin.js",
        )) assertNull(url, safeGuideArtwork(url, base))
    }

    @Test
    fun `reverse proxy prefix is preserved`() {
        val prefix = guideBaseUrl("https://guide.local/epg")!!
        assertEquals("https://guide.local/epg/static/logos/2.1.png", safeGuideArtwork("static/logos/2.1.png", prefix))
        assertNull(safeGuideArtwork("/static/logos/2.1.png", prefix))
    }

    @Test
    fun `sanitize images without replacing valid program identities`() {
        val valid = Program("A", null, null, null, null, null)
        val invalid = Program("B", null, null, null, "file:///private.png", "http://other.local/img")
        val row = ChannelGuide("2.1", "a", "A", "/static/logos/2.1.png", listOf(valid, invalid))
        val actual = sanitizeGuideArtwork(listOf(row), base).single()
        assertSame(valid, actual.safePrograms[0])
        assertNull(actual.safePrograms[1].poster_url)
        assertNull(actual.safePrograms[1].backdrop_url)
        assertEquals("http://10.10.20.99:30060/static/logos/2.1.png", actual.logo_url)
    }

    private fun unknownLengthBody(text: String): ResponseBody = object : ResponseBody() {
        private val bytes = Buffer().writeUtf8(text)
        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = -1
        override fun source(): BufferedSource = bytes
    }

    @Test
    fun `stream byte limit accepts complete body at limit`() {
        BoundedResponseBody(unknownLengthBody("12345"), 5).use {
            assertEquals("12345", it.string())
        }
    }

    @Test
    fun `stream byte limit rejects unknown length oversized body`() {
        assertThrows(IOException::class.java) {
            BoundedResponseBody(unknownLengthBody("123456"), 5).use { it.string() }
        }
    }
}
