package dev.jdtech.jellyfin.player.local.mpv

import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response

/** One sequential response per player. A seek or playlist change opens a new byte range. */
internal class StreamReader(private val client: Call.Factory) : Closeable {
    private var response: Response? = null
    private var current: HttpUrl? = null
    private var position = 0L
    private var responseEnd = 0L

    private fun open(url: HttpUrl, offset: Long): Response {
        close()
        val request = Request.Builder().url(url).header("Range", "bytes=$offset-").build()
        val result = client.newCall(request).execute()
        val range = result.header("Content-Range")
        responseEnd =
            when {
                result.code == 200 && offset == 0L -> result.body.contentLength()
                result.code == 206 && range?.startsWith("bytes $offset-") == true ->
                    range.substringAfter('-').substringBefore('/').toLongOrNull()?.plus(1) ?: -1
                else -> -1
            }
        if (responseEnd <= offset) {
            result.close()
            throw IOException("Unexpected stream response: HTTP ${result.code}")
        }
        current = url
        position = offset
        response = result
        return result
    }

    fun size(url: HttpUrl): Long {
        val result = open(url, 0)
        val length =
            if (result.code == 200) responseEnd
            else result.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
        if (length == null || length < responseEnd) {
            close()
            throw IOException("Missing stream length")
        }
        return length
    }

    fun read(url: HttpUrl, length: Long, offset: Long, size: Int, data: ByteArray): Int {
        if (offset >= length || size == 0) return 0
        val count = minOf(size.toLong(), length - offset).toInt()
        var copied = 0
        try {
            // Short FUSE reads can zero-fill the rest of the page, so fill the entire request.
            while (copied < count) {
                val next = offset + copied
                val result =
                    response?.takeIf { current == url && position == next } ?: open(url, next)
                val n = result.body.source().read(data, copied, count - copied)
                if (n <= 0) throw EOFException("Truncated stream")
                copied += n
                position += n
                if (position == responseEnd || position == length) close()
            }
        } catch (e: IOException) {
            close()
            throw e
        }
        return copied
    }

    override fun close() {
        response?.close()
        response = null
    }
}
