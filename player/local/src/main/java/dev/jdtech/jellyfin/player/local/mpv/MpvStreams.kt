package dev.jdtech.jellyfin.player.local.mpv

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import dev.jdtech.jellyfin.player.local.domain.isJellyfinVideo
import dev.jdtech.jellyfin.player.local.domain.playbackHttpClient
import java.io.Closeable
import java.io.IOException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jellyfin.sdk.api.client.ApiClient
import timber.log.Timber

internal fun HttpUrl.isDirectStream(baseUrl: String?): Boolean =
    isJellyfinVideo(baseUrl) &&
        encodedPath.endsWith("/stream") &&
        queryParameter("static") == "true"

/**
 * Keep the session in OkHttp, not mpv's global HTTP options. mpv borrows each fd for the playlist
 * lifetime. Android dispatches reads on a separate thread from libmpv.
 */
internal class MpvStreams(private val context: Context, private val api: ApiClient) : Closeable {
    private val descriptors = mutableMapOf<HttpUrl, ParcelFileDescriptor>()
    private val thread = HandlerThread("mpv-streams")
    private val handler by lazy {
        thread.start()
        Handler(thread.looper)
    }
    private val reader by lazy { StreamReader(playbackHttpClient(api)) }

    fun open(uri: String): String {
        val url = uri.toHttpUrlOrNull() ?: return uri
        if (!url.isDirectStream(api.baseUrl)) return uri

        val descriptor =
            descriptors.getOrPut(url) {
                val storage = checkNotNull(context.getSystemService(StorageManager::class.java))
                storage.openProxyFileDescriptor(
                    ParcelFileDescriptor.MODE_READ_ONLY,
                    StreamFile(url),
                    handler,
                )
            }
        return "fd://${descriptor.fd}"
    }

    private inner class StreamFile(private val url: HttpUrl) : ProxyFileDescriptorCallback() {
        private val length by lazy { reader.size(url) }

        override fun onGetSize(): Long = io { length }

        override fun onRead(offset: Long, size: Int, data: ByteArray): Int = io {
            reader.read(url, length, offset, size, data)
        }

        override fun onRelease() {}

        private inline fun <T> io(block: () -> T): T =
            try {
                block()
            } catch (e: IOException) {
                throw ErrnoException("mpv stream", OsConstants.EIO, e)
            }
    }

    override fun close() {
        if (!thread.isAlive) return
        for (descriptor in descriptors.values) {
            try {
                descriptor.close()
            } catch (e: IOException) {
                Timber.w(e, "Could not close mpv stream descriptor")
            }
        }
        descriptors.clear()
        handler.post { reader.close() }
        thread.quitSafely()
    }
}
