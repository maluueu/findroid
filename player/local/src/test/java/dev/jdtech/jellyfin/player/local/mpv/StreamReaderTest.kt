package dev.jdtech.jellyfin.player.local.mpv

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamReaderTest {
    private val url = "https://example.org/Videos/123/stream".toHttpUrl()
    private val requests = mutableListOf<Request>()

    private fun reader(
        code: Int = 206,
        wrongRange: Boolean = false,
        chunkSize: Int = 6,
    ): StreamReader {
        val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    requests.add(request)
                    val offset =
                        request.header("Range")!!.removePrefix("bytes=").removeSuffix("-").toInt()
                    val end = minOf(offset + chunkSize, 6)
                    val response =
                        Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .message("test")
                            .code(code)
                            .body("abcdef".substring(offset, end).toResponseBody())
                    if (code == 206) {
                        val start = if (wrongRange) 0 else offset
                        response.header("Content-Range", "bytes $start-${end - 1}/6")
                    }
                    response.build()
                }
                .build()
        return StreamReader(client)
    }

    @Test
    fun onlyProxyStaticJellyfinStreams() {
        val server = "https://example.org"
        val stream = url.newBuilder().addQueryParameter("static", "true").build()
        assertTrue(stream.isDirectStream(server))
        assertFalse(stream.isDirectStream("https://other.example.org"))
        assertFalse(url.isDirectStream(server))
        assertFalse(
            stream
                .newBuilder()
                .encodedPath("/Videos/123/master.m3u8")
                .build()
                .isDirectStream(server),
        )
    }

    @Test
    fun sequentialReadsReuseResponseAndSeekReopensIt() {
        reader().use {
            val length = it.size(url)
            assertEquals(6L, length)
            val buffer = ByteArray(3)
            assertEquals(3, it.read(url, length, 0, 3, buffer))
            assertEquals("abc", buffer.decodeToString())
            assertEquals(2, it.read(url, length, 3, 2, buffer))
            assertEquals("de", buffer.decodeToString(0, 2))
            assertEquals(3, it.read(url, length, 1, 3, buffer))
            assertEquals("bcd", buffer.decodeToString())
            assertEquals(2, it.read(url, length, 4, 3, buffer))
            assertEquals("ef", buffer.decodeToString(0, 2))
            assertEquals(0, it.read(url, length, 6, 3, buffer))
        }
        assertEquals(listOf("bytes=0-", "bytes=1-"), requests.map { it.header("Range") })
    }

    @Test
    fun fillsReadAcrossServerLimitedRanges() {
        reader(chunkSize = 2).use {
            val data = ByteArray(6)
            assertEquals(6, it.read(url, it.size(url), 0, 6, data))
            assertEquals("abcdef", data.decodeToString())
        }
        assertEquals(
            listOf("bytes=0-", "bytes=2-", "bytes=4-"),
            requests.map { it.header("Range") },
        )
    }

    @Test
    fun playlistSwitchDoesNotReusePreviousFile() {
        val next = "https://example.org/Videos/456/stream".toHttpUrl()
        reader().use {
            val length = it.size(url)
            it.read(next, length, 0, 2, ByteArray(2))
        }
        assertEquals(listOf(url, next), requests.map { it.url })
    }

    @Test
    fun rejectsAuthFailure() {
        reader(401).use { reader -> assertThrows(IOException::class.java) { reader.size(url) } }
    }

    @Test
    fun rejectsIgnoredOrMismatchedSeek() {
        for (reader in listOf(reader(200), reader(wrongRange = true))) {
            reader.use {
                val length = it.size(url)
                assertThrows(IOException::class.java) { it.read(url, length, 2, 1, ByteArray(1)) }
            }
        }
    }
}
