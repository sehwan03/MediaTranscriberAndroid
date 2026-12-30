package io.github.sehwan03.mediatranscriber.url

import io.github.sehwan03.mediatranscriber.url.UrlException.Kind
import java.net.URL

private const val MARKER = "content.php?content_id="

/**
 * Xinics 커먼즈(UniPlayer) 강의 페이지. 플레이어와 같은 순서(페이지 → 설정 XML → MP4)로 읽는다.
 *
 * 접근 제어를 우회하지 않고, progressive MP4 가 아닌 것(스트리밍 보호 형식)은 다루지 않는다.
 */
object Xinics {
    class Info(val title: String, val durationSec: Double?, val mediaUri: String)

    /** Xinics 페이지가 아니면 null */
    fun fromPage(page: URL, html: String, sourceUrl: String, cancel: Cancel): UrlVideo? {
        val path = findContentUri(html) ?: return null
        val xmlUrl = Page.resolve(path, page) ?: return null
        // 설정 XML 은 같은 사이트에서만 읽는다
        if (Page.origin(xmlUrl) != Page.origin(page)) return null
        val (_, xml) = Page.fetchText(xmlUrl, null, cancel)
        val info = parseXml(xml) ?: throw UrlException(Kind.NoVideos)
        val media = Page.resolve(info.mediaUri, page)?.toString() ?: throw UrlException(Kind.NoVideos)
        return UrlVideo(
            sourceUrl = sourceUrl,
            title = info.title.ifBlank { "강의 영상" },
            durationSec = info.durationSec,
            extractor = "Xinics",
            mediaUrl = media,
            direct = DirectMedia(media, Page.originReferer(page)),
        )
    }

    internal fun findContentUri(html: String): String? {
        val at = html.indexOf(MARKER).takeIf { it >= 0 } ?: return null
        val quotes = charArrayOf('\'', '"')
        val start = html.lastIndexOfAny(quotes, at).takeIf { it >= 0 } ?: return null
        val end = html.indexOfAny(quotes, at).takeIf { it >= 0 } ?: return null
        val uri = html.substring(start + 1, end)
        // 짧고 단순한 경로만 (스크립트 조각이나 다른 사이트 주소가 섞이지 않게)
        fun alnum(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
        val ok = uri.length < 512 && uri.all { alnum(it) || it in "/._-?=&:" } && uri.substringAfter(MARKER).all(::alnum)
        return uri.takeIf { ok }
    }

    internal fun parseXml(xml: String): Info? {
        val main = section(xml, "main_media") ?: return null
        val media = section(main, "desktop")?.let { section(it, "html5") }?.let { tag(it, "media_uri") }
            ?: tag(main, "media_uri") ?: return null
        val method = section(main, "html5")?.let { tag(it, "method") }.orEmpty()
        if (method.isNotEmpty() && method != "progressive") return null
        return Info(
            title = section(xml, "content_metadata")?.let { tag(it, "title") }.orEmpty(),
            durationSec = tag(xml, "content_duration")?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 },
            mediaUri = media,
        )
    }

    private fun section(xml: String, name: String): String? {
        val start = xml.indexOf("<$name").takeIf { it >= 0 } ?: return null
        val body = xml.indexOf('>', start).takeIf { it >= 0 } ?: return null
        val end = xml.indexOf("</$name>", body).takeIf { it >= 0 } ?: return null
        return xml.substring(body + 1, end)
    }

    private fun tag(xml: String, name: String): String? {
        val raw = section(xml, name)?.trim() ?: return null
        val inner = if (raw.startsWith("<![CDATA[") && raw.endsWith("]]>")) raw.substring(9, raw.length - 3) else raw
        return Page.decodeEntities(inner.trim())
    }
}
