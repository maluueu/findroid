package dev.jdtech.jellyfin.player.local.domain

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo

internal fun playbackHttpClient(api: ApiClient): OkHttpClient =
    OkHttpClient.Builder()
        .followSslRedirects(false)
        // Check each network hop, including redirects. Never put the session token in a media URI.
        .addNetworkInterceptor { chain ->
            val request =
                chain
                    .request()
                    .withPlaybackAuth(
                        api.baseUrl,
                        api.accessToken,
                        api.clientInfo,
                        api.deviceInfo,
                    )
            chain.proceed(request)
        }
        .build()

internal fun Request.withPlaybackAuth(
    baseUrl: String?,
    token: String?,
    client: ClientInfo,
    device: DeviceInfo,
): Request {
    if (token.isNullOrBlank() || header("Authorization") != null) return this
    val server = baseUrl?.toHttpUrlOrNull() ?: return this
    if (url.scheme != server.scheme || url.host != server.host || url.port != server.port)
        return this

    val videoPath = server.encodedPath.trimEnd('/') + "/Videos/"
    if (!url.encodedPath.startsWith(videoPath)) return this

    val authorization =
        AuthorizationHeaderBuilder.buildHeader(
            client.name,
            client.version,
            device.id,
            device.name,
            token,
        )
    return newBuilder().header("Authorization", authorization).build()
}
