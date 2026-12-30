package io.github.sehwan03.mediatranscriber.url

import io.github.sehwan03.mediatranscriber.url.UrlException.Kind
import org.json.JSONException
import org.json.JSONObject

/** 한 페이지에서 가져올 최대 영상 수 (채널 전체를 끌어오지 않도록) */
private const val MAX_ENTRIES = 100
private const val DISCOVER_TIMEOUT_SEC = 180L

/** yt-dlp 로 영상 목록을 찾는다. DRM·접근 제한은 우회하지 않는다. */
class YtDlp(private val tools: Tools) {
    fun discover(input: String, referer: String?, cancel: Cancel): List<UrlVideo> {
        val url = validateUrl(input) ?: throw UrlException(Kind.InvalidUrl)
        val out = tools.withTemp { work ->
            // 영상과 재생목록이 함께 적힌 주소(watch?v=…&list=…)는 그 영상만 찾는다
            val args = listOf(
                "--dump-single-json", "--skip-download", "--no-playlist", "--socket-timeout", "30", "--playlist-end", "$MAX_ENTRIES",
            ) + refererArgs(referer) + listOf("--", url)
            tools.ytdlp(work, args).capture(cancel, DISCOVER_TIMEOUT_SEC)
        }
        // 목록에서 일부 영상만 읽지 못해도 실패로 끝난다. 읽은 영상이 있으면 그것을 쓴다.
        val videos = if (out.code == 0) parse(out.stdout, url) else parsePartial(out.stdout, url).ifEmpty { throw classify(out.stderr) }
        if (videos.isEmpty()) throw UrlException(Kind.NoVideos)
        return videos.map { it.copy(referer = referer) }
    }

    companion object {
        /** 검증을 통과한 값만 (헤더 주입 방지) */
        internal fun refererArgs(referer: String?): List<String> =
            referer?.let(::validateUrl)?.let { listOf("--add-headers", "Referer:$it") }.orEmpty()

        internal fun classify(stderr: String): UrlException {
            val lines = stderr.lines().map(String::trim).filter(String::isNotEmpty)
            val line = lines.lastOrNull { it.startsWith("ERROR") } ?: lines.lastOrNull().orEmpty()
            val detail = redactText(line.removePrefix("ERROR:").trim().take(300))
            val lower = stderr.asciiLower()
            val kind = when {
                "drm" in lower -> Kind.Drm
                "unsupported url" in lower -> Kind.Unsupported
                listOf("http error 401", "http error 403", "login", "sign in", "cookies", "authentication").any { it in lower } -> Kind.AuthRequired
                else -> Kind.Failed
            }
            return UrlException(kind, detail)
        }

        internal fun parsePartial(json: String, sourceUrl: String): List<UrlVideo> = try {
            if (JSONObject(json).str("_type") == "playlist") parse(json, sourceUrl) else emptyList()
        } catch (_: JSONException) {
            emptyList()
        }

        internal fun parse(json: String, sourceUrl: String): List<UrlVideo> {
            val root = try {
                JSONObject(json)
            } catch (_: JSONException) {
                throw UrlException(Kind.Failed, "응답 해석 실패")
            }
            if (root.str("_type") != "playlist") return listOf(video(root, sourceUrl, null))
            val entries = root.optJSONArray("entries") ?: return emptyList()
            return (0 until entries.length()).mapNotNull { i ->
                val e = entries.optJSONObject(i) ?: return@mapNotNull null // 접근할 수 없는 항목
                video(e, sourceUrl, e.optInt("playlist_index", 0).takeIf { it > 0 } ?: (i + 1))
            }
        }

        private fun JSONObject.str(key: String) = opt(key) as? String

        private fun video(v: JSONObject, sourceUrl: String, index: Int?): UrlVideo {
            val formats = v.optJSONArray("formats")
            val allDrm = formats != null && formats.length() > 0 &&
                (0 until formats.length()).all { formats.optJSONObject(it)?.optBoolean("has_drm") == true }
            val ext = v.str("ext")
            val hls = "m3u8" in v.str("protocol").orEmpty()
            return UrlVideo(
                sourceUrl = sourceUrl,
                playlistIndex = index,
                title = v.str("title") ?: v.str("fulltitle") ?: "제목 없음",
                durationSec = v.optDouble("duration").takeIf { it.isFinite() && it > 0 },
                ext = if (hls) listOfNotNull(ext, "HLS").joinToString(" ") else ext ?: "-",
                isLive = v.optBoolean("is_live") || v.str("live_status") == "is_live",
                drm = v.optBoolean("_has_drm") || allDrm,
                extractor = v.str("extractor_key") ?: v.str("extractor").orEmpty(),
                mediaUrl = v.str("url")?.let(::validateUrl),
            )
        }
    }
}
