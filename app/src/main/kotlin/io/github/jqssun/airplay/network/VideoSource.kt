// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.network

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Only these exact addresses are passed to the socket layer. No second DNS lookup. */
internal fun publicV4(address: InetAddress): Boolean {
    if (address !is Inet4Address || address.isLoopbackAddress || address.isAnyLocalAddress ||
        address.isSiteLocalAddress || address.isLinkLocalAddress || address.isMulticastAddress) return false
    val (a, b, c) = address.address.map { it.toInt() and 255 }
    return a in 1..223 && !(a == 100 && b in 64..127) &&
        !(a == 192 && (b == 0 || b == 88 && c == 99)) &&
        !(a == 198 && (b in 18..19 || b == 51 && c == 100)) &&
        !(a == 203 && b == 0 && c == 113)
}

internal class VideoDns(private val link: VideoLink, private val resolver: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        if (hostname != link.host) throw UnknownHostException()
        if (link.local) return listOf(InetAddress.getByName(hostname)) // canonical literal verified at submission
        val public = resolver.lookup(hostname).filter(::publicV4)
        if (public.isEmpty()) throw UnknownHostException()
        return public
    }
}

internal fun videoClient(link: VideoLink): OkHttpClient {
    val url = link.raw.toHttpUrl()
    require(url.host == link.host && url.isHttps != link.local)
    return OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .dns(VideoDns(link))
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request().newBuilder().url(url).build()
            val response = chain.proceed(request)
            val type = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
            if (response.isSuccessful && type.isNotEmpty() && type !in setOf(
                    "application/octet-stream", "binary/octet-stream", "video/mp4", "video/x-m4v", "video/quicktime")) {
                response.close()
                throw IOException("Unsupported media type")
            }
            response
        }.build()
}

// Only the transport knows the submitted path and query. Keep them out of player events and errors.
internal const val MEDIA_PLACEHOLDER = "https://media.invalid/video.mp4"

@UnstableApi
internal fun networkSource(link: VideoLink): ProgressiveMediaSource {
    // Even a response labelled as generic binary must contain a progressive MP4 container.
    val extractors = ExtractorsFactory {
        val subtitles = DefaultSubtitleParserFactory()
        arrayOf(Mp4Extractor(subtitles), FragmentedMp4Extractor(subtitles))
    }
    return ProgressiveMediaSource.Factory(OkHttpDataSource.Factory(videoClient(link)), extractors)
        .createMediaSource(MediaItem.fromUri(MEDIA_PLACEHOLDER))
}
