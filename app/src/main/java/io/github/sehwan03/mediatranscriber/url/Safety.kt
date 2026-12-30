package io.github.sehwan03.mediatranscriber.url

/** 허용하는 URL 최대 길이 */
private const val MAX_URL_LEN = 4096
private const val MAX_HEADER_VALUE = 8 * 1024

/** 외부 도구(FFmpeg)에 넘기는 요청 헤더. 나머지는 버린다. */
private val FORWARD_HEADERS = listOf("Cookie", "Referer", "User-Agent", "Origin")

/** 영문자만 소문자로 바꾼다 (글자 위치가 바뀌지 않는다) */
internal fun String.asciiLower(): String = buildString(length) {
    for (c in this@asciiLower) append(if (c in 'A'..'Z') c + 32 else c)
}

/** 사용자가 입력하거나 페이지에서 찾은 URL 을 검증하고 앞뒤 공백을 지운 값을 돌려준다. 아니면 null. */
fun validateUrl(input: String): String? {
    val url = input.trim()
    if (url.isEmpty() || url.length > MAX_URL_LEN) return null
    if (url.any { it.isWhitespace() || it.isISOControl() }) return null
    val lower = url.asciiLower()
    val rest = when {
        lower.startsWith("https://") -> lower.substring(8)
        lower.startsWith("http://") -> lower.substring(7)
        else -> return null
    }
    val host = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    // 사용자 정보(user:pass@)는 로그·프로세스 인자에 드러나고, 역슬래시는 도구마다 다르게 해석한다
    if (host.isEmpty() || '@' in host || '\\' in host) return null
    return url
}

/** 공유받은 글에서 첫 주소만 꺼낸다 (유튜브 등은 제목과 주소를 함께 보낸다) */
fun findUrl(text: String): String? =
    Regex("""https?://\S+""", RegexOption.IGNORE_CASE).findAll(text).firstNotNullOfOrNull { validateUrl(it.value) }

/** 로그용: 서명 토큰이 들어 있을 수 있는 쿼리와 조각을 지운다 */
fun redactUrl(url: String): String = url.substringBefore('?').substringBefore('#')

/** 외부 도구 오류 메시지 안의 URL 에서 쿼리를 지운다 */
fun redactText(text: String): String = text.split(' ').joinToString(" ") { word ->
    if ("://" !in word) return@joinToString word
    val start = word.indexOf("http").coerceAtLeast(0)
    word.substring(0, start) + redactUrl(word.substring(start))
}

/** 허용 목록의 헤더이고 값이 안전하면 (표준 이름, 값). 줄바꿈이 든 값은 거부한다 (헤더 주입 방지). */
fun cleanHeader(name: String, value: String): Pair<String, String>? {
    val canonical = FORWARD_HEADERS.find { it.equals(name.trim(), ignoreCase = true) } ?: return null
    val v = value.trim()
    if (v.isEmpty() || v.length > MAX_HEADER_VALUE || v.any(Char::isISOControl)) return null
    if ((canonical == "Referer" || canonical == "Origin") && validateUrl(v) == null) return null
    return canonical to v
}

/** FFmpeg `-headers` 값. 안전하지 않은 헤더는 빠지고, 같은 이름은 처음 것만 쓴다. */
fun ffmpegHeaderBlock(headers: List<Pair<String, String>>): String =
    headers.mapNotNull { cleanHeader(it.first, it.second) }.distinctBy { it.first }
        .joinToString("") { "${it.first}: ${it.second}\r\n" }

/** 저장할 파일 이름으로 쓸 수 있게 영상 제목을 정리한다 */
fun safeFileStem(title: String): String {
    val cleaned = title.map { if (it in "<>:\"/\\|?*" || it.isISOControl()) '_' else it }.joinToString("")
    val trimmed = cleaned.trim().trimEnd('.', ' ').trim()
    val end = trimmed.offsetByCodePoints(0, minOf(120, trimmed.codePointCount(0, trimmed.length)))
    return trimmed.substring(0, end).ifEmpty { "video" }
}
