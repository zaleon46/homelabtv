package dev.homelabtv.data

import java.io.IOException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer

internal const val MAX_GUIDE_BYTES = 32L * 1024 * 1024
internal const val MAX_ARTWORK_BYTES = 5L * 1024 * 1024

/** Same origin and transport as the server explicitly configured by the viewer. */
internal fun guideBaseUrl(value: String): HttpUrl? {
    val url = value.trim().toHttpUrlOrNull() ?: return null
    if (url.encodedUsername.isNotEmpty() || url.encodedPassword.isNotEmpty() ||
        url.query != null || url.fragment != null
    ) return null
    return if (url.encodedPath.endsWith("/")) url
    else url.newBuilder().addPathSegment("").build()
}

/** Reject arbitrary remote, local-file and content-provider image references. */
internal fun safeGuideArtwork(value: String?, base: HttpUrl?): String? {
    if (value.isNullOrBlank() || base == null || value.any { it.code < 32 || it.code == 127 }) return null
    val image = base.resolve(value) ?: return null
    if (image.scheme != base.scheme || image.host != base.host || image.port != base.port ||
        image.encodedUsername.isNotEmpty() || image.encodedPassword.isNotEmpty() || image.fragment != null
    ) return null
    val prefix = base.encodedPath
    val path = image.encodedPath
    if (path != prefix + "img" && !path.startsWith(prefix + "static/logos/") &&
        !path.startsWith(prefix + "static/imgcache/")
    ) return null
    return image.toString()
}

/** Avoid copying every listing when a trusted server returns already-valid URLs. */
internal fun sanitizeGuideArtwork(guide: List<ChannelGuide>, base: HttpUrl?): List<ChannelGuide> =
    guide.map { channel ->
        val logo = safeGuideArtwork(channel.logo_url, base)
        var changed = false
        val programs = channel.programs?.map { program ->
            val poster = safeGuideArtwork(program.poster_url, base)
            val backdrop = safeGuideArtwork(program.backdrop_url, base)
            if (poster == program.poster_url && backdrop == program.backdrop_url) program
            else {
                changed = true
                program.copy(poster_url = poster, backdrop_url = backdrop)
            }
        }
        if (!changed && logo == channel.logo_url) channel
        else channel.copy(logo_url = logo, programs = programs)
    }

/**
 * The application interceptor sees OkHttp's decoded response, so the limit
 * covers both a declared Content-Length and unknown-length/gzip responses.
 */
internal class BoundedResponseInterceptor(private val limit: Long) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val body = response.body ?: return response
        if (body.contentLength() > limit) {
            response.close()
            throw IOException("Response exceeds byte limit")
        }
        return response.newBuilder().body(BoundedResponseBody(body, limit)).build()
    }
}

internal class BoundedResponseBody(private val delegate: ResponseBody, private val limit: Long) : ResponseBody() {
    private val bounded: BufferedSource = object : ForwardingSource(delegate.source()) {
        private var received = 0L
        override fun read(sink: Buffer, byteCount: Long): Long {
            val count = super.read(sink, minOf(byteCount, limit - received + 1))
            if (count > 0) {
                received += count
                if (received > limit) throw IOException("Response exceeds byte limit")
            }
            return count
        }
    }.buffer()

    override fun contentType() = delegate.contentType()
    override fun contentLength() = delegate.contentLength()
    override fun source(): BufferedSource = bounded
}
