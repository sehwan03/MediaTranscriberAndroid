package io.github.sehwan03.mediatranscriber.url

import android.content.Context
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

private const val RELEASES = "https://github.com/yt-dlp/yt-dlp/releases"
private const val INTERVAL_MS = 12 * 60 * 60 * 1000L
private const val MAX_BYTES = 20 * 1024 * 1024

/** 사이트가 바뀌어 막혔을 때 yt-dlp 공식 릴리스로 갱신한다. SHA-256 이 맞을 때만 바꾼다. */
class YtDlpUpdater(context: Context, private val tools: Tools) {
    private val prefs = context.getSharedPreferences("ytdlp", Context.MODE_PRIVATE)

    /** 새 버전으로 바꿨으면 true. 자주 확인하지 않는다. */
    fun update(cancel: Cancel): Boolean {
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("checked", 0) in 0 until INTERVAL_MS) return false
        return try {
            val tag = latestTag() ?: return false
            prefs.edit { putLong("checked", now) }
            if (!isNewer(tag, tools.ytdlpFile.name)) return false
            val bytes = download(tag, cancel) ?: return false
            tools.replaceYtdlp(tag, bytes, cancel)
        } catch (_: IOException) {
            false
        }
    }

    /** 체크섬이 다르면 null */
    internal fun download(tag: String, cancel: Cancel): ByteArray? {
        cancel.check()
        val expected = checksum(fetch("$RELEASES/download/$tag/SHA2-256SUMS").toString(Charsets.UTF_8)) ?: return null
        val bytes = fetch("$RELEASES/download/$tag/yt-dlp")
        cancel.check()
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return bytes.takeIf { actual == expected }
    }

    internal fun latestTag(): String? {
        val c = URL("$RELEASES/latest").openConnection() as HttpURLConnection
        return try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            c.getHeaderField("Location")?.substringAfterLast('/')?.takeIf(::isVersion)
        } finally {
            c.disconnect()
        }
    }

    private fun fetch(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection // 같은 https 안에서만 따라간다
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 30_000
            if (c.responseCode != 200 || c.contentLengthLong > MAX_BYTES) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    companion object {
        private val VERSION = Regex("""\d{4}\.\d{2}\.\d{2}(\.\d{1,6})?""")

        internal fun isVersion(tag: String) = VERSION.matches(tag)

        internal fun isNewer(tag: String, current: String) = isVersion(tag) && tag > current

        internal fun checksum(sums: String): String? = sums.lineSequence().map { it.trim().split(Regex("""\s+\*?""")) }
            .find { it.size == 2 && it[1] == "yt-dlp" }?.get(0)?.lowercase()?.takeIf { Regex("[0-9a-f]{64}").matches(it) }
    }
}
