package io.github.sehwan03.mediatranscriber.url

import io.github.sehwan03.mediatranscriber.url.UrlException.Kind
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** 대체 경로에서 받기가 차지하는 진행률 비중 */
private const val DOWNLOAD_SHARE = 0.8f

/**
 * 고른 영상의 음성만 m4a(AAC 48 kbps, 16 kHz mono)로 뽑는다. 1시간에 약 21 MB.
 *
 * 1차: yt-dlp 출력을 FFmpeg 로 바로 넘긴다 (영상 파일을 저장하지 않는다).
 * 2차: 색인이 끝에 있는 MP4 처럼 흘려서 읽을 수 없으면 임시 파일로 받아 뽑고 바로 지운다.
 */
class Extractor(private val tools: Tools) {
    fun extract(video: UrlVideo, out: File, cancel: Cancel, onProgress: (Float) -> Unit) {
        val url = validateUrl(video.sourceUrl) ?: throw UrlException(Kind.InvalidUrl)
        if (video.unsupportedReason != null) throw UrlException(if (video.drm) Kind.Drm else Kind.Unsupported)
        var best = 0f // 2차로 넘어가도 진행률이 줄어들지 않게
        val emit = { p: Float ->
            if (p > best) {
                best = p
                onProgress(p)
            }
        }
        var ok = false
        try {
            tools.withTemp { work ->
                if (video.direct != null) {
                    direct(work, video.direct, video.durationSec, out, cancel, emit)
                } else if (!pipe(work, video, url, out, cancel, emit)) {
                    viaFile(work, video, url, out, cancel, emit)
                }
            }
            if (out.length() == 0L) throw UrlException(Kind.Extract)
            ok = true
            emit(1f)
        } catch (e: IOException) {
            cancel.check()
            throw UrlException(Kind.Extract, redactText(e.message.orEmpty()))
        } finally {
            if (!ok) out.delete()
        }
    }

    private fun ytdlpArgs(video: UrlVideo, url: String, output: String, extra: List<String> = emptyList()) =
        listOf("--quiet", "--no-part", "--socket-timeout", "30", "-f", "bestaudio/best", "-o", output) + extra +
            (video.playlistIndex?.let { listOf("--playlist-items", "$it") } ?: listOf("--no-playlist")) +
            YtDlp.refererArgs(video.referer) + listOf("--", url)

    private fun encode(input: List<String>, out: File) = listOf("-loglevel", "error", "-y") + input + listOf(
        "-map", "0:a:0", "-vn", "-sn", "-dn", "-ac", "1", "-ar", "16000", "-c:a", "aac", "-b:a", "48k",
        "-map_metadata", "-1", "-movflags", "+faststart", "-progress", "pipe:1", "-f", "ipod", out.path,
    )

    /** ffmpeg 를 끝까지 읽는다. 소리가 조금이라도 나왔으면 true. */
    private fun readProgress(p: Process, totalSec: Double?, emit: (Float) -> Unit): Boolean {
        var any = false
        p.inputStream.bufferedReader().forEachLine { line ->
            val us = line.removePrefix("out_time_us=").takeIf { it != line }?.trim()?.toLongOrNull() ?: return@forEachLine
            if (us <= 0) return@forEachLine
            any = true
            if (totalSec != null) emit((us / 1e6 / totalSec).toFloat().coerceIn(0f, 0.99f))
        }
        return any
    }

    /** 흘려서 읽을 수 없는 형식이면 false */
    private fun pipe(work: File, video: UrlVideo, url: String, out: File, cancel: Cancel, emit: (Float) -> Unit): Boolean {
        cancel.check()
        val y = tools.ytdlp(work, ytdlpArgs(video, url, "-")).start()
        y.outputStream.close()
        val f = try {
            tools.ffmpeg(work, encode(listOf("-i", "pipe:0"), out)).start()
        } catch (e: IOException) {
            killTree(y)
            throw e
        }
        val yErr = Tail(y.errorStream)
        Tail(f.errorStream)
        return cancel.watch(y, f) {
            val copy = thread(isDaemon = true) {
                try {
                    f.outputStream.use { o -> y.inputStream.copyTo(o, 64 * 1024) }
                } catch (_: IOException) {
                    // ffmpeg 가 먼저 포기하면 파이프가 끊긴다
                } finally {
                    runCatching { y.inputStream.close() }
                }
            }
            val any = readProgress(f, video.durationSec, emit)
            val fCode = f.waitFor()
            copy.join()
            val yCode = y.waitFor()
            cancel.check()
            if (yCode != 0) {
                // 로그인·DRM 등 분명한 오류는 그대로 알리고, 파이프가 끊긴 일반 오류는 파일로 다시 한다
                val e = YtDlp.classify(yErr.text())
                if (e.kind != Kind.Failed || (fCode == 0 && any)) throw e
                return@watch false
            }
            fCode == 0 && any
        }
    }

    private fun viaFile(work: File, video: UrlVideo, url: String, out: File, cancel: Cancel, emit: (Float) -> Unit) {
        val extra = listOf(
            "--progress", "--newline", "--force-overwrites", "--progress-template",
            "download:MT %(progress.downloaded_bytes)s %(progress.total_bytes,progress.total_bytes_estimate)s",
        )
        val y = tools.ytdlp(work, ytdlpArgs(video, url, File(work, "media.%(ext)s").path, extra)).start()
        y.outputStream.close()
        val err = Tail(y.errorStream)
        cancel.watch(y) {
            y.inputStream.bufferedReader().forEachLine { line ->
                val n = line.trim().removePrefix("MT ").split(' ').mapNotNull(String::toDoubleOrNull)
                if (n.size == 2 && n[1] > 0) emit((n[0] / n[1]).toFloat().coerceIn(0f, 1f) * DOWNLOAD_SHARE)
            }
            if (y.waitFor() != 0) {
                cancel.check()
                throw YtDlp.classify(err.text())
            }
        }
        val media = work.listFiles()?.find { it.isFile && it.nameWithoutExtension == "media" } ?: throw UrlException(Kind.Extract)
        run(work, listOf("-i", media.path), video.durationSec, out, cancel, { emit(DOWNLOAD_SHARE + it * (1 - DOWNLOAD_SHARE)) }) {
            UrlException(Kind.Extract, it)
        }
    }

    private fun direct(work: File, media: DirectMedia, totalSec: Double?, out: File, cancel: Cancel, emit: (Float) -> Unit) {
        val url = validateUrl(media.url) ?: throw UrlException(Kind.InvalidUrl)
        val input = tools.networkInput(url, media.headerBlock()) +
            listOf("-reconnect", "1", "-reconnect_on_network_error", "1", "-reconnect_delay_max", "10", "-i", url)
        run(work, input, totalSec, out, cancel, emit) { directError(media.browser, it) }
    }

    private fun run(
        work: File, input: List<String>, totalSec: Double?, out: File, cancel: Cancel, emit: (Float) -> Unit, fail: (String) -> UrlException,
    ) {
        cancel.check()
        val f = tools.ffmpeg(work, listOf("-nostdin") + encode(input, out)).start()
        f.outputStream.close()
        val err = Tail(f.errorStream)
        cancel.watch(f) {
            val any = readProgress(f, totalSec, emit)
            val code = f.waitFor()
            cancel.check()
            if (code != 0 || !any) throw fail(redactText(err.text().lines().lastOrNull(String::isNotBlank)?.trim().orEmpty()))
        }
    }

    companion object {
        /** 브라우저에서 잡은 주소가 거부되면 대개 만료 때문이다 */
        internal fun directError(browser: Boolean, line: String): UrlException {
            fun has(vararg codes: String) = codes.any { it in line }
            return when {
                browser && has("401", "403", "404", "410") -> UrlException(Kind.Expired, line)
                has("401", "403") -> UrlException(Kind.AuthRequired, line)
                else -> UrlException(Kind.Extract, line)
            }
        }
    }
}
