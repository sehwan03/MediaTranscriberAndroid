package io.github.sehwan03.mediatranscriber.browser

import io.github.sehwan03.mediatranscriber.url.DirectMedia
import io.github.sehwan03.mediatranscriber.url.Page
import io.github.sehwan03.mediatranscriber.url.UrlVideo
import io.github.sehwan03.mediatranscriber.url.asciiLower
import io.github.sehwan03.mediatranscriber.url.cleanHeader
import io.github.sehwan03.mediatranscriber.url.redactUrl
import io.github.sehwan03.mediatranscriber.url.validateUrl

private const val MAX_ITEMS = 50

/** 조각 단위로만 요청이 나가 미디어 주소로는 받을 수 없는 곳 (페이지 주소로 찾아야 한다) */
private val SEGMENTED_HOSTS = listOf("googlevideo.com", "akamaihd.net/hds", "vimeocdn.com")

enum class MediaKind { Hls, Dash, Video, Audio }

/** 주소·응답 형식으로 미디어 종류를 정한다. HLS·DASH 조각과 그 밖의 것은 null. */
fun classify(url: String, contentType: String = ""): MediaKind? {
    val path = redactUrl(url).asciiLower()
    val ct = contentType.asciiLower()
    fun ends(vararg ext: String) = ext.any(path::endsWith)
    return when {
        ends(".ts", ".m4s", ".m4f", ".aac.part") || "mp2t" in ct || "iso.segment" in ct -> null
        ends(".m3u8") || "mpegurl" in ct -> MediaKind.Hls
        ends(".mpd") || "dash+xml" in ct -> MediaKind.Dash
        ct.startsWith("video/") || ends(".mp4", ".webm", ".mov", ".m4v", ".mkv") -> MediaKind.Video
        ct.startsWith("audio/") || ends(".m4a", ".mp3", ".aac", ".ogg", ".opus", ".wav", ".flac") -> MediaKind.Audio
        else -> null
    }
}

/**
 * 앱 안 브라우저에서 잡은 미디어. 여러 스레드에서 부른다.
 *
 * 같은 영상의 요청은 하나로 합치고 서명 쿼리가 바뀌면 새 주소로 갱신한다.
 * 요청 헤더와 쿠키는 메모리에만 두고 로그에 남기지 않는다.
 */
class Capture {
    private class Item(
        var url: String, var kind: MediaKind, var headers: List<Pair<String, String>>, var pageUrl: String, var title: String, var duration: Double?,
    )

    private val items = mutableListOf<Item>()

    /** DRM 재생을 요청한 페이지들 (쿼리 제외). 여기서 잡은 영상은 처리하지 않는다. */
    private val drmPages = mutableSetOf<String>()
    private var pageUrl = ""
    private var title = ""

    val usable: Int @Synchronized get() = items.count { !isDrm(it) }

    /** 지금 페이지가 DRM 재생을 요청했는지 */
    val drmHere: Boolean @Synchronized get() = redactUrl(pageUrl) in drmPages

    @Synchronized
    fun pageStarted(url: String) {
        if (url == pageUrl) return
        pageUrl = url
        title = ""
    }

    @Synchronized
    fun titleChanged(value: String) {
        title = value.trim()
        items.filter { it.pageUrl == pageUrl && it.title.isEmpty() }.forEach { it.title = title }
    }

    @Synchronized
    fun markDrm() {
        drmPages += redactUrl(pageUrl)
    }

    /** 목록이 바뀌었으면 true */
    @Synchronized
    fun record(raw: String, kind: MediaKind, headers: List<Pair<String, String>>, durationSec: Double? = null): Boolean {
        val url = validateUrl(raw) ?: return false
        val path = redactUrl(url)
        if (Page.isIgnoredMedia(path) || path.asciiLower().let { p -> SEGMENTED_HOSTS.any { it in p } }) return false
        val clean = headers.mapNotNull { cleanHeader(it.first, it.second) }
        val duration = durationSec?.takeIf { it.isFinite() && it > 0 }
        val old = items.find { redactUrl(it.url) == path }
        if (old != null) {
            if (old.pageUrl != pageUrl) {
                old.pageUrl = pageUrl
                old.title = title
            }
            if (old.url != url) old.duration = null
            old.url = url
            old.duration = duration ?: old.duration
            // 실제 요청에서 얻은 헤더가 재생 이벤트로 짐작한 것보다 정확하다
            if (durationSec == null || old.headers.isEmpty()) old.headers = clean
            return false
        }
        if (items.size >= MAX_ITEMS) return false
        items += Item(url, kind, clean, pageUrl, title, duration)
        return true
    }

    private fun isDrm(item: Item) = redactUrl(item.pageUrl) in drmPages

    /** 영상 목록 항목으로 바꾼다. [cookie] 는 그 주소로 보낼 쿠키를 준다. */
    @Synchronized
    fun toVideos(cookie: (String) -> String?): List<UrlVideo> = items.mapIndexed { i, c ->
        val name = redactUrl(c.url).substringAfterLast('/')
        val base = c.title.ifEmpty { name.ifEmpty { "영상" } }
        UrlVideo(
            sourceUrl = c.pageUrl.ifEmpty { redactUrl(c.url) },
            title = if (items.size > 1) "$base (${i + 1})" else base,
            durationSec = c.duration,
            ext = when (c.kind) {
                MediaKind.Hls -> "HLS"
                MediaKind.Dash -> "DASH"
                else -> name.substringAfterLast('.', "").asciiLower().takeIf { it.length in 1..4 } ?: "mp4"
            },
            drm = isDrm(c),
            extractor = "browser",
            mediaUrl = c.url,
            direct = DirectMedia(
                url = c.url,
                referer = c.headers.find { it.first == "Referer" }?.second ?: c.pageUrl,
                headers = c.headers.filter { it.first != "Referer" && it.first != "Cookie" } +
                    listOfNotNull(cookie(c.url)?.let { cleanHeader("Cookie", it) }),
                browser = true,
            ),
        )
    }
}
