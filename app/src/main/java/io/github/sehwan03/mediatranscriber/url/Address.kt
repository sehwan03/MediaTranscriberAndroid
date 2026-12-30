package io.github.sehwan03.mediatranscriber.url

private const val SEARCH_URL = "https://www.google.com/search?q="

/** 입력란에 넣은 값의 해석 결과 */
sealed interface Address {
    val url: String

    data class Link(override val url: String) : Address

    /** 링크가 아닌 글 → 구글 검색 주소 */
    data class Search(override val url: String) : Address
}

/**
 * 링크면 주소로, 그냥 글이면 구글 검색 주소로 바꾼다. 공유 글처럼 주소가 섞여 있으면 그 주소를 쓴다.
 * 비었거나 `file://` 처럼 허용하지 않는 주소면 null.
 */
fun resolveInput(input: String): Address? {
    val t = input.trim()
    if (t.isEmpty()) return null
    findUrl(t)?.let { return Address.Link(it) }
    if ("://" in t) return null
    if (looksLikeAddress(t)) validateUrl("https://$t")?.let { return Address.Link(it) }
    return Address.Search(searchUrl(t))
}

/** `lms.example.ac.kr/course`, `localhost:8080`, `127.0.0.1` 등. 공백이 있거나 점이 없는 단어는 검색어로 본다. */
private fun looksLikeAddress(t: String): Boolean {
    if (t.any(Char::isWhitespace)) return false
    val hostPort = t.split('/', '?', '#').first()
    val port = hostPort.substringAfterLast(':', "")
    val host = if (port.isNotEmpty() && port.all { it in '0'..'9' }) hostPort.substringBeforeLast(':') else hostPort
    if (host.equals("localhost", ignoreCase = true)) return true
    val labels = host.split('.')
    if (labels.size < 2 || labels.any(String::isEmpty)) return false
    if (labels.size == 4 && labels.all { l -> l.all { it in '0'..'9' } && l.toIntOrNull() in 0..255 }) return true
    // 마지막 부분(최상위 도메인)은 숫자가 아닌 2자 이상 (예: 3.5 는 검색어)
    return labels.last().let { it.length >= 2 && it.all(Char::isLetter) }
}

internal fun searchUrl(query: String): String = SEARCH_URL + query.trim().toByteArray().joinToString("") { b ->
    val c = (b.toInt() and 0xFF).toChar()
    when {
        c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-_.~" -> c.toString()
        c == ' ' -> "+"
        else -> "%%%02X".format(c.code)
    }
}
