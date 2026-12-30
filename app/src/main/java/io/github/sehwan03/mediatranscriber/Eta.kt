package io.github.sehwan03.mediatranscriber

/** Colab 연결부터 업로드까지 */
private const val CONNECT_MS = 10_000L

/** 모델 준비 등 음성 길이와 상관없이 걸리는 시간 */
private const val SETUP_MS = 70_000L

/** 음성 1초를 변환하는 데 걸리는 시간 (17초·30분·53분·90분 음성으로 잰 값에 맞춘 어림) */
private const val MS_PER_AUDIO_SEC = 12.0

/**
 * 끝나는 시각 어림. 시각은 모두 같은 시계의 밀리초.
 * 처음에는 음성 길이로 어림하고, 진행률이 올라오면 실제 속도로 고친다.
 */
class Eta(private var audioSec: Double?) {
    /** 알 수 없으면 null */
    var endAt: Long? = null
        private set
    private var firstExtract: Pair<Float, Long>? = null
    private var first: Pair<Float, Long>? = null

    private fun convertMs() = audioSec?.let { (it * MS_PER_AUDIO_SEC).toLong() }

    fun extracting(p: Float, now: Long) {
        val convert = convertMs() ?: return
        // 받기가 시작되기 전의 준비 시간은 속도 계산에서 뺀다
        val (p0, t0) = firstExtract ?: (p to now).also { firstExtract = it }
        if (p - p0 < 0.03f || now - t0 < 1000) return
        endAt = now + ((now - t0) * (1 - p) / (p - p0)).toLong() + CONNECT_MS + SETUP_MS + convert
    }

    fun extracted(seconds: Double, now: Long) {
        audioSec = seconds
        endAt = now + CONNECT_MS + SETUP_MS + convertMs()!!
    }

    fun uploaded(now: Long) {
        endAt = now + SETUP_MS + (convertMs() ?: return)
    }

    fun converting(p: Float, now: Long) {
        val (p0, t0) = first ?: (p to now).also { first = it }
        val left = if (p - p0 >= 0.05f) (now - t0) * (1 - p) / (p - p0) else ((convertMs() ?: return) * (1 - p))
        endAt = now + left.toLong()
    }
}

/** "약 3분 뒤 완료". 예상보다 많이 늦어지면 보여주지 않는다. */
fun remainingText(endAt: Long, now: Long): String? {
    val left = endAt - now
    return when {
        left < -30_000 -> null
        left < 60_000 -> "곧 완료"
        else -> {
            val min = (left + 59_999) / 60_000
            if (min < 60) "약 ${min}분 뒤 완료" else "약 ${min / 60}시간 ${min % 60}분 뒤 완료"
        }
    }
}
