package io.github.sehwan03.mediatranscriber.url

import io.github.sehwan03.mediatranscriber.url.UrlException.Kind
import java.net.URL

/**
 * 주소에서 영상을 찾는다: yt-dlp → 페이지 직접 분석(강의 플레이어 → mp4/m3u8 → iframe).
 *
 * Windows 앱의 "브라우저 흉내로 재시도"는 안드로이드용 yt-dlp 에 그 모듈(curl_cffi)이 없어 뺐다.
 * 그런 사이트는 [Kind.AuthRequired] 로 끝나고 앱 안 브라우저로 연다.
 */
class Discovery(private val tools: Tools) {
    private val ytdlp = YtDlp(tools)

    fun find(input: String, cancel: Cancel): List<UrlVideo> {
        val url = validateUrl(input) ?: throw UrlException(Kind.InvalidUrl)
        val first = try {
            return fillDurations(ytdlp.discover(url, null, cancel), cancel)
        } catch (e: UrlException) {
            e
        }
        if (first.kind != Kind.Unsupported && first.kind != Kind.NoVideos) throw first
        val found = try {
            inspect(url, cancel)
        } catch (e: UrlException) {
            // 플레이어는 찾았지만 못 읽은 경우 등은 그 오류가 더 정확하다
            throw if (e.kind in listOf(Kind.Cancelled, Kind.AuthRequired, Kind.Drm)) e else first
        }
        if (found.isEmpty()) throw first
        return fillDurations(found, cancel)
    }

    private fun inspect(url: String, cancel: Cancel): List<UrlVideo> {
        val (page, html) = Page.fetchText(URL(url), null, cancel)
        fromHtml(page, html, url, cancel).ifEmpty { null }?.let { return it }
        var drm = Page.drmMarker(html) != null
        val found = mutableListOf<UrlVideo>()
        // iframe 안의 페이지: 각각 yt-dlp → 직접 확인. 브라우저처럼 바깥 페이지를 Referer 로 보낸다.
        val referer = Page.originReferer(page)
        for (frame in Page.findIframes(html, page)) {
            cancel.check()
            if (Page.drmMarker(frame.toString()) != null) {
                drm = true // 보안 플레이어는 열어 보지 않는다
                continue
            }
            try {
                found += ytdlp.discover(frame.toString(), referer, cancel)
                continue
            } catch (e: UrlException) {
                if (e.kind == Kind.Cancelled) throw e
            }
            val (frameUrl, frameHtml) = try {
                Page.fetchText(frame, referer, cancel)
            } catch (e: UrlException) {
                if (e.kind == Kind.Cancelled) throw e
                continue
            }
            val videos = fromHtml(frameUrl, frameHtml, frame.toString(), cancel)
            if (videos.isEmpty() && Page.drmMarker(frameHtml) != null) drm = true
            found += videos
        }
        if (found.isEmpty() && drm) throw UrlException(Kind.Drm)
        return found
    }

    private fun fromHtml(page: URL, html: String, sourceUrl: String, cancel: Cancel): List<UrlVideo> {
        Xinics.fromPage(page, html, sourceUrl, cancel)?.let { return listOf(it) }
        val media = Page.findMediaUrls(html, page)
        val title = Page.title(html) ?: "영상"
        return media.mapIndexed { i, m ->
            UrlVideo(
                sourceUrl = sourceUrl,
                playlistIndex = i + 1,
                title = if (media.size > 1) "$title (${i + 1})" else title,
                ext = if (m.path.asciiLower().endsWith(".m3u8")) "HLS" else "mp4",
                extractor = "page",
                mediaUrl = m.toString(),
                direct = DirectMedia(m.toString(), Page.originReferer(page)),
            )
        }
    }

    /** 길이를 모르는 영상(주로 직접 MP4 주소)을 ffprobe 로 보완한다. 실패해도 그냥 둔다. */
    fun fillDurations(videos: List<UrlVideo>, cancel: Cancel): List<UrlVideo> = videos.map { v ->
        val url = v.mediaUrl
        if (v.durationSec != null || url == null) return@map v
        val headers = v.direct?.headerBlock() ?: ffmpegHeaderBlock(listOfNotNull(v.referer?.let { "Referer" to it }))
        val out = try {
            tools.withTemp { work ->
                val args = listOf("-v", "error") + tools.networkInput(url, headers) +
                    listOf("-show_entries", "format=duration", "-of", "default=nw=1:nk=1", "-i", url)
                tools.ffprobe(work, args).capture(cancel, 20)
            }
        } catch (e: UrlException) {
            if (e.kind == Kind.Cancelled) throw e
            return@map v
        }
        v.copy(durationSec = out.stdout.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 })
    }
}
