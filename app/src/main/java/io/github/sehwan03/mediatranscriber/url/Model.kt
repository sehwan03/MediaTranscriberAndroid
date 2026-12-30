package io.github.sehwan03.mediatranscriber.url

/** 영상 찾기·추출이 실패한 이유. 화면 문구는 짧게, 자세한 내용([detail])은 주소 토큰을 지운 것만 담는다. */
class UrlException(val kind: Kind, val detail: String = "") : Exception("${kind.message} $detail".trim()) {
    enum class Kind(val message: String) {
        InvalidUrl("주소를 확인하세요"),
        NoVideos("영상을 찾지 못했습니다"),
        Unsupported("영상을 찾지 못했습니다"),
        AuthRequired("로그인이 필요합니다"),
        Drm("DRM 영상은 지원하지 않습니다"),
        Expired("주소가 만료되었습니다. 다시 재생하세요"),
        Timeout("응답이 없습니다"),
        Failed("영상을 받지 못했습니다"),
        Extract("음성을 추출하지 못했습니다"),
        Cancelled("취소함"),
    }
}

/** FFmpeg 가 직접 읽는 미디어 주소와 그때 보낼 헤더. 헤더(쿠키 포함)는 메모리에만 둔다. */
class DirectMedia(
    val url: String,
    val referer: String,
    val headers: List<Pair<String, String>> = emptyList(),
    /** 앱 안 브라우저에서 잡은 미디어 (주소가 금방 만료될 수 있다) */
    val browser: Boolean = false,
) {
    fun headerBlock(): String =
        ffmpegHeaderBlock(listOf("Referer" to referer) + headers.filterNot { it.first.equals("referer", ignoreCase = true) })

    override fun toString() = "DirectMedia(${redactUrl(url)}, ${headers.map { it.first }})"
}

/** 찾은 영상 하나 */
data class UrlVideo(
    /** 사용자가 입력한 페이지/영상 주소 (다시 받을 때 사용) */
    val sourceUrl: String,
    /** 페이지에 영상이 여러 개면 그 안의 번호 (yt-dlp --playlist-items) */
    val playlistIndex: Int? = null,
    val title: String,
    val durationSec: Double? = null,
    val ext: String = "mp4",
    val isLive: Boolean = false,
    val drm: Boolean = false,
    val extractor: String = "",
    /** 실제 미디어 주소 (길이를 모를 때 확인하는 데만 사용) */
    val mediaUrl: String? = null,
    /** yt-dlp 대신 FFmpeg 가 직접 읽을 미디어 */
    val direct: DirectMedia? = null,
    /** iframe 안의 영상이면 바깥 페이지 (찾을 때와 받을 때 같은 Referer 를 보낸다) */
    val referer: String? = null,
) {
    /** 변환할 수 없는 이유 (없으면 선택 가능) */
    val unsupportedReason: String?
        get() = if (drm) "DRM" else if (isLive) "실시간 방송" else null

    /** 서명 토큰이 로그에 찍히지 않게 한다 */
    override fun toString() = "UrlVideo(${redactUrl(sourceUrl)}#$playlistIndex, $title, $durationSec, $ext, $extractor, $direct)"
}
