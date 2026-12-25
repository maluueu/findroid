package dev.jdtech.jellyfin.player.local.domain

import okhttp3.Request
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackHttpClientTest {
    private val server = "https://example.org/jellyfin"
    private val stream = "$server/Videos/123/stream?Static=true&MediaSourceId=abc"
    private val client = ClientInfo("Findroid", "1")
    private val device = DeviceInfo("id", "Android", emptyList())

    @Test
    fun authenticatesStreamAndPreservesRangeAndUrl() {
        val request = Request.Builder().url(stream).header("Range", "bytes=123-").build()
        val signed = request.withPlaybackAuth("$server/", "sample", client, device)

        assertTrue(signed.header("Authorization").orEmpty().contains("Token=\"sample\""))
        assertEquals("bytes=123-", signed.header("Range"))
        assertEquals(request.url, signed.url)
    }

    @Test
    fun supportsRootServer() {
        val url = "https://example.org/Videos/123/stream"
        val request = Request.Builder().url(url).build()
        val signed = request.withPlaybackAuth("https://example.org", "sample", client, device)

        assertTrue(signed.header("Authorization").orEmpty().startsWith("MediaBrowser "))
    }

    @Test
    fun skipsUnrelatedTargets() {
        for (url in
            listOf(
                stream.replace("example.org", "example.org.invalid"),
                stream.replace("https:", "http:"),
                stream.replace("example.org", "example.org:8443"),
                stream.replace("jellyfin", "jellyfin-other"),
                "$server/other",
            )) {
            val request = Request.Builder().url(url).build()
            assertSame(request, request.withPlaybackAuth(server, "sample", client, device))
        }
    }

    @Test
    fun skipsMissingSessionAndExistingAuthorization() {
        val request = Request.Builder().url(stream).build()
        assertSame(request, request.withPlaybackAuth(server, null, client, device))
        assertSame(request, request.withPlaybackAuth(server, " ", client, device))
        assertSame(request, request.withPlaybackAuth(null, "sample", client, device))
        val signed = request.newBuilder().header("Authorization", "existing").build()
        assertSame(signed, signed.withPlaybackAuth(server, "sample", client, device))
    }
}
