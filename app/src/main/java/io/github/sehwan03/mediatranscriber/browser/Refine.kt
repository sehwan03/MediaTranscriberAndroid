package io.github.sehwan03.mediatranscriber.browser

import io.github.sehwan03.mediatranscriber.url.Cancel
import io.github.sehwan03.mediatranscriber.url.DirectMedia
import io.github.sehwan03.mediatranscriber.url.Page
import io.github.sehwan03.mediatranscriber.url.UrlVideo
import io.github.sehwan03.mediatranscriber.url.asciiLower
import io.github.sehwan03.mediatranscriber.url.cleanHeader
import io.github.sehwan03.mediatranscriber.url.redactUrl
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL

/** 이보다 작은 영상은 버린다 (짧은 효과음·반복 배경 영상 등) */
private const val MIN_MEDIA_BYTES = 256 * 1024L
private const val MAX_PLAYLIST = 2 * 1024 * 1024

/**
 * 잡은 영상을 하나씩 확인해 정리한다 (백그라운드에서).
 * - 작은 파일은 뺀다.
 * - HLS 마스터 목록이면 그 안의 화질별 목록을 뺀다.
 * - DRM 방식 암호화면 DRM, 끝 표시가 없으면 실시간 방송으로 표시한다.
 */
fun refine(videos: List<UrlVideo>, cancel: Cancel): List<UrlVideo> {
    val variants = mutableSetOf<String>()
    val checked = videos.mapNotNull { v ->
        cancel.check()
        val direct = v.direct ?: return@mapNotNull v
        if (v.drm || v.ext == "DASH") return@mapNotNull v
        var ext = v.ext
        if (ext != "HLS") {
            val head = open(direct, range = true) { Head(it.contentType.orEmpty(), totalSize(it.responseCode, it.getHeaderField("Content-Range"), it.contentLengthLong)) }
            if (head != null && classify("", head.type) == MediaKind.Hls) ext = "HLS"
            else return@mapNotNull v.takeUnless { head?.size != null && head.size < MIN_MEDIA_BYTES }
        }
        val text = playlist(direct) ?: return@mapNotNull v.copy(ext = ext)
        var live = hlsIsLive(text)
        var drm = hlsHasDrm(text)
        if ("#EXT-X-STREAM-INF" in text) {
            variants += hlsVariants(text, direct.url)
            // 화질별 목록 하나를 열어 생방송인지, 암호화되었는지 본다
            val first = text.lines().map(String::trim).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
            val media = first?.let { join(direct.url, it) }?.let { playlist(DirectMedia(it, direct.referer, sameHostHeaders(direct, it), true)) }
            live = media != null && hlsIsLive(media)
            drm = drm || media != null && hlsHasDrm(media)
        }
        v.copy(ext = ext, isLive = live, drm = drm)
    }
    return checked.filterNot { v -> v.ext == "HLS" && v.direct != null && redactUrl(v.direct.url) in variants }
}

private class Head(val type: String, val size: Long?)

/** `Content-Range: bytes 0-1/12345` 또는 `Content-Length` 에서 전체 크기 */
internal fun totalSize(status: Int, contentRange: String?, contentLength: Long): Long? =
    if (contentRange != null) contentRange.substringAfterLast('/', "").trim().toLongOrNull() else contentLength.takeIf { status == 200 && it >= 0 }

/** 다른 서버로 넘어가면 쿠키를 보내지 않는다 */
private fun sameHostHeaders(from: DirectMedia, to: String) =
    if (URL(from.url).host.equals(URL(to).host, ignoreCase = true)) from.headers else from.headers.filterNot { it.first == "Cookie" }

/** 요청이 실패하면 null (목록에서 빼지는 않는다) */
private fun <R> open(media: DirectMedia, range: Boolean, read: (HttpURLConnection) -> R): R? {
    var url = URL(media.url)
    var headers = media.headers
    try {
        repeat(6) {
            val c = url.openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000
                c.readTimeout = 10_000
                c.instanceFollowRedirects = false
                (listOf("Referer" to media.referer) + headers).mapNotNull { cleanHeader(it.first, it.second) }
                    .forEach { c.setRequestProperty(it.first, it.second) }
                if (range) c.setRequestProperty("Range", "bytes=0-1")
                val status = c.responseCode
                if (status !in 300..399) return if (status in 200..299) read(c) else null
                val next = c.getHeaderField("Location")?.let { Page.resolve(it, url) } ?: return null
                headers = sameHostHeaders(DirectMedia(url.toString(), "", headers), next.toString())
                url = next
            } finally {
                c.disconnect()
            }
        }
    } catch (_: IOException) {
    }
    return null
}

private fun playlist(media: DirectMedia): String? = open(media, range = false) { c ->
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    c.inputStream.use {
        while (out.size() <= MAX_PLAYLIST) {
            val n = it.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
        }
    }
    out.toString("UTF-8").takeIf { out.size() <= MAX_PLAYLIST && it.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U") }
}

/** 끝 표시가 없는 목록은 계속 늘어나는 생방송이다 */
internal fun hlsIsLive(text: String) = "#EXTINF" in text && "#EXT-X-ENDLIST" !in text && "#EXT-X-PLAYLIST-TYPE:VOD" !in text

private val DRM_KEYS = listOf(
    "sample-aes",
    "edef8ba9-79d6-4ace-a3c8-27dcd51d21ed", // Widevine
    "9a04f079-9840-4286-ab92-e65be0885f95", // PlayReady
    "com.apple.streamingkeydelivery", "com.widevine", "com.microsoft.playready",
)

/** DRM 방식 암호화 표시가 있는지 (일반 AES-128 은 표준 암호화라 DRM 이 아니다) */
internal fun hlsHasDrm(text: String) = text.asciiLower().lineSequence()
    .filter { it.startsWith("#ext-x-key") || it.startsWith("#ext-x-session-key") }.any { l -> DRM_KEYS.any { it in l } }

/** 마스터 목록 안의 화질별 목록 주소 (쿼리 제외) */
internal fun hlsVariants(text: String, base: String): List<String> {
    val out = mutableListOf<String?>()
    var next = false
    for (line in text.lineSequence().map(String::trim)) {
        when {
            line.startsWith("#EXT-X-STREAM-INF") -> next = true
            line.startsWith("#EXT-X-MEDIA:") -> Regex("URI=\"([^\"]*)\"").find(line)?.let { out += join(base, it.groupValues[1]) }
            next && line.isNotEmpty() && !line.startsWith("#") -> {
                next = false
                out += join(base, line)
            }
        }
    }
    return out.filterNotNull().map(::redactUrl)
}

private fun join(base: String, ref: String): String? = try {
    Page.resolve(ref, URL(base))?.toString()
} catch (_: MalformedURLException) {
    null
}
