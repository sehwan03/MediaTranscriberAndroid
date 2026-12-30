package io.github.sehwan03.mediatranscriber.colab

import java.io.File

/**
 * 공개 저장소의 노트북을 Colab 에서 여는 주소.
 *
 * 앱이 "작성자 확인" 경고를 대신 넘기므로 확인한 커밋으로 고정한다 (Windows 앱의 NOTEBOOK_URL 과 같은 값).
 */
const val NOTEBOOK_URL =
    "https://colab.research.google.com/github/sehwan03/MediaTranscriber/blob/" +
        "57b5fc239d0d18d779505619dc7b8580f4a7dfe2" +
        "/colab/MediaTranscriber.ipynb"

/** 받을 TXT 크기 상한 (글자 수) */
const val MAX_RESULT_CHARS = 50 * 1024 * 1024

private const val COLAB_HOST = "colab.research.google.com"

/** 노트북 결과를 기다리는 작업. [stem] 은 올리는 파일 이름(확장자 제외)이고 결과 TXT 이름도 이것으로 시작한다. */
data class ColabWait(val stem: String, val audio: File)

/** 노트북은 이름에서 언어(auto)를 읽는다. */
fun uploadStem(epochSeconds: Long, id: Long) = "mt-auto-$epochSeconds-$id"

/** 지금 열린 맨 위 페이지가 Colab 인지 (다른 사이트로 옮겨 갔으면 음성을 넘기지 않는다) */
fun isColabPage(url: String?) = url != null && url.startsWith("https://$COLAB_HOST/")

/** Colab 페이지 또는 출력 영역의 출처인지 */
fun isColabOrigin(origin: String): Boolean {
    val host = origin.removePrefix("https://").takeIf { it != origin } ?: return false
    return host == COLAB_HOST || host.endsWith(".googleusercontent.com")
}

/** 받은 결과가 기다리는 작업의 것인지. [origin] 은 WebView 가 알려준 보낸 쪽 출처, [blobUrl] 은 결과의 주소. */
fun ColabWait.accepts(origin: String, blobUrl: String, fileName: String): Boolean {
    if (!isColabOrigin(origin) || !blobUrl.startsWith("blob:$origin/")) return false
    // 같은 파일을 다시 올리면 Colab 이 이름 뒤에 " (1)" 을 붙이므로 그것까지 허용한다
    if (!fileName.startsWith(stem) || !fileName.endsWith(".txt")) return false
    if (fileName.length < stem.length + ".txt".length) return false
    val rest = fileName.substring(stem.length, fileName.length - ".txt".length)
    return rest.isEmpty() || rest.startsWith(" (")
}

/** 노트북이 만든 TXT (한 줄에 한 문장) 정리 */
fun cleanResult(text: String): String =
    text.removePrefix("\uFEFF").lineSequence().map(String::trim).filter(String::isNotEmpty).joinToString("\n")

/** 노트북 진행 상태 (drive.js 가 돌려주는 이름) */
enum class NotebookState {
    Loading, Login, Stale, Confirm, NoGpu, Connecting, Clearing, Running, Ended;

    companion object {
        fun parse(name: String): NotebookState = entries.find { it.name.equals(name, ignoreCase = true) } ?: Loading
    }
}
