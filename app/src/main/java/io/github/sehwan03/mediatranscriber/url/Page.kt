package io.github.sehwan03.mediatranscriber.url

import io.github.sehwan03.mediatranscriber.url.UrlException.Kind
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.URL

/** 응답 크기 상한 (더 크면 영상 파일 등이므로 읽지 않는다) */
private const val MAX_BODY = 4 * 1024 * 1024
private const val MAX_IFRAMES = 6
private const val MAX_MEDIA = 20
private const val MAX_REDIRECTS = 5

/** 강의가 아닌 플레이어 부속 영상 */
private val IGNORED_MEDIA = listOf("/uniplayer/intro.mp4", "/uniplayer/preloader.mp4")

/** DRM·보안 플레이어 표시 (우회하지 않고 안내만 한다) */
private val DRM_MARKERS = listOf(
    "kollus.com" to "Kollus",
    "com.widevine.alpha" to "Widevine",
    "pallycon" to "PallyCon",
    "inkaentworks" to "INKA",
    "com.microsoft.playready" to "PlayReady",
    "com.apple.fps" to "FairPlay",
)

/** 영상과 관계없는 흔한 iframe */
private val IGNORED_HOSTS = listOf(
    "googletagmanager.com", "doubleclick.net", "google-analytics.com", "google.com/recaptcha",
    "facebook.com/plugins", "platform.twitter.com", "accounts.google.com", "googlesyndication.com",
)

/**
 * yt-dlp 가 영상을 찾지 못한 페이지를 직접 살펴본다 (로그인 쿠키 없이).
 *
 * 페이지에서 얻은 주소는 믿지 않는다: http/https 만, 길이·문자 검증, 내부망 주소는 페이지도 내부망일 때만.
 */
object Page {
    fun isIgnoredMedia(path: String) = path.asciiLower().let { p -> IGNORED_MEDIA.any(p::endsWith) }

    fun drmMarker(text: String): String? = text.asciiLower().let { t -> DRM_MARKERS.find { it.first in t }?.second }

    /** 페이지를 받아 (리다이렉트 후 최종 주소, 본문). 본문이 너무 크거나 미디어면 빈 문자열. */
    fun fetchText(start: URL, referer: String?, cancel: Cancel): Pair<URL, String> {
        var url = start
        try {
            repeat(MAX_REDIRECTS + 1) {
                cancel.check()
                val c = url.openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 15_000
                    c.readTimeout = 30_000
                    c.instanceFollowRedirects = false
                    // 일부 사이트는 브라우저가 아닌 요청에 다른 페이지를 준다
                    c.setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36",
                    )
                    referer?.let { r -> c.setRequestProperty("Referer", r) }
                    val status = c.responseCode
                    if (status in 300..399) {
                        url = c.getHeaderField("Location")?.let { l -> resolve(l, url) } ?: throw UrlException(Kind.Failed, "HTTP $status")
                        return@repeat
                    }
                    if (status == 401 || status == 403) throw UrlException(Kind.AuthRequired, "HTTP $status")
                    if (status !in 200..299) throw UrlException(Kind.Failed, "HTTP $status")
                    val type = c.contentType.orEmpty().trim()
                    if (listOf("video/", "audio/", "image/", "font/").any(type::startsWith)) return url to ""
                    return url to c.inputStream.use(::readLimited)
                } finally {
                    c.disconnect()
                }
            }
        } catch (e: SocketTimeoutException) {
            throw UrlException(Kind.Timeout)
        } catch (e: IOException) {
            throw UrlException(Kind.Failed, redactText(e.message.orEmpty()))
        }
        throw UrlException(Kind.Failed, "리다이렉트가 너무 많음")
    }

    private fun readLimited(input: java.io.InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toString("UTF-8")
            out.write(buffer, 0, n)
            if (out.size() > MAX_BODY) return ""
        }
    }

    /** 페이지 출처 + "/" (브라우저가 다른 사이트의 iframe·영상 요청에 보내는 Referer 와 같은 형태) */
    fun originReferer(page: URL) = origin(page) + "/"

    fun origin(url: URL): String {
        val port = if (url.port == -1 || url.port == url.defaultPort) "" else ":${url.port}"
        return "${url.protocol}://${url.host.asciiLower()}$port"
    }

    fun title(html: String): String? {
        val lower = html.asciiLower()
        val start = lower.indexOf("<title").takeIf { it >= 0 } ?: return null
        val body = lower.indexOf('>', start).takeIf { it >= 0 } ?: return null
        val end = lower.indexOf("</title>", body).takeIf { it >= 0 } ?: return null
        return decodeEntities(html.substring(body + 1, end).trim()).ifEmpty { null }
    }

    /** `<iframe src>` (와 지연 로딩용 `data-src`) 주소들 */
    fun findIframes(html: String, base: URL): List<URL> {
        val lower = html.asciiLower()
        val out = LinkedHashMap<String, URL>()
        var pos = 0
        while (out.size < MAX_IFRAMES) {
            val start = lower.indexOf("<iframe", pos).takeIf { it >= 0 } ?: break
            val end = lower.indexOf('>', start).takeIf { it >= 0 } ?: lower.length
            val tag = html.substring(start, end)
            for (name in listOf("src", "data-src")) {
                val u = attrValue(tag, name)?.let { resolve(decodeEntities(it), base) } ?: continue
                if (IGNORED_HOSTS.none { it in u.toString() }) out.putIfAbsent(u.toString(), u)
            }
            pos = end
        }
        return out.values.toList()
    }

    /** HTML · 스크립트 · JSON 안의 `.m3u8` / `.mp4` 주소들 (이스케이프 해제) */
    fun findMediaUrls(html: String, base: URL): List<URL> {
        val text = html.replace("\\/", "/").replace("\\u0026", "&").replace("\\u002F", "/").replace("&amp;", "&")
        val lower = text.asciiLower()
        val out = LinkedHashMap<String, URL>()
        for (ext in listOf(".m3u8", ".mp4")) {
            var pos = 0
            while (true) {
                val hit = lower.indexOf(ext, pos).takeIf { it >= 0 } ?: break
                pos = hit + ext.length
                // 확장자 바로 뒤가 문자/숫자면 (.mp4a 등) 주소가 아니다
                if (lower.getOrNull(pos)?.let { it in 'a'..'z' || it in '0'..'9' } == true) continue
                var start = hit
                while (start > 0 && !isBoundary(text[start - 1])) start--
                var end = pos
                while (end < text.length && !isBoundary(text[end])) end++
                val u = resolve(text.substring(start, end), base) ?: continue
                if (isIgnoredMedia(u.path)) continue
                out.putIfAbsent(u.toString(), u)
                if (out.size >= MAX_MEDIA) return out.values.toList()
            }
        }
        return out.values.toList()
    }

    private fun isBoundary(c: Char) = c.isWhitespace() || c in "\"'`<>()[]{},;\\"

    private fun attrValue(tag: String, name: String): String? {
        // 앞 글자가 공백이어야 정확히 그 속성 (data-src 안의 src 와 구분)
        val m = Regex("""\s$name\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]*))""", RegexOption.IGNORE_CASE).find(tag) ?: return null
        return m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
    }

    /** 페이지 기준으로 주소를 풀고 검증한다. 내부망 주소는 페이지도 내부망일 때만 허용. */
    fun resolve(raw: String, base: URL): URL? {
        val r = raw.trim()
        if (r.isEmpty() || r.length > 2048) return null
        val url = try {
            URL(base, r)
        } catch (e: MalformedURLException) {
            return null
        }
        if (url.protocol != "http" && url.protocol != "https") return null
        if (validateUrl(url.toString()) == null) return null
        if (isPrivateHost(url.host) && !isPrivateHost(base.host)) return null
        return url
    }

    internal fun isPrivateHost(raw: String): Boolean {
        val host = raw.removePrefix("[").removeSuffix("]").asciiLower().trimEnd('.')
        if (host.isEmpty() || host == "localhost" || host.endsWith(".localhost")) return true
        if (':' in host) return host == "::1" || host == "::" || host.startsWith("fe80") || host.startsWith("fc") || host.startsWith("fd") || "::ffff:" in host
        val parts = host.split('.')
        val last = parts.last()
        if (last.isEmpty() || !(last[0].isDigit())) return false
        // 숫자로 끝나는 호스트는 IPv4 다. 줄여 쓴 형식(127.1, 0x7f…)은 해석이 갈리므로 막는다.
        val n = parts.map { it.toIntOrNull()?.takeIf { v -> v in 0..255 && v.toString() == it } ?: return true }
        if (n.size != 4) return true
        return n[0] == 0 || n[0] == 127 || n[0] == 10 || (n[0] == 172 && n[1] in 16..31) ||
            (n[0] == 192 && n[1] == 168) || (n[0] == 169 && n[1] == 254)
    }

    internal fun decodeEntities(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&")
}
