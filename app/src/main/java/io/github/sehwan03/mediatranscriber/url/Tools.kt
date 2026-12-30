package io.github.sehwan03.mediatranscriber.url

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import io.github.sehwan03.mediatranscriber.R
import java.io.File
import java.util.UUID

/** 앱에 넣은 yt-dlp (res/raw/ytdlp). 바꾸면 이 값도 바꾼다. */
const val YTDLP_VERSION = "2026.12.12"

/**
 * 휴대폰에서 돌리는 yt-dlp · FFmpeg.
 *
 * youtubedl-android 는 실행 파일을 푸는 데만 쓰고 실행은 직접 한다
 * (yt-dlp 출력을 FFmpeg 로 바로 넘기고, 취소할 때 자식 프로세스까지 끝내기 위해).
 */
class Tools private constructor(context: Context) {
    private val bin = File(context.applicationInfo.nativeLibraryDir)
    private val packages = File(context.noBackupFilesDir, "youtubedl-android/packages")
    private val python = File(packages, "python/usr")
    private val certs = File(python, "etc/tls/cert.pem")
    private val temp = File(context.cacheDir, "work")
    private val ytdlpDir = File(context.noBackupFilesDir, "yt-dlp")

    /** 파일 이름이 버전이다 */
    @Volatile
    internal var ytdlpFile = File(ytdlpDir, YTDLP_VERSION)
        private set

    init {
        YoutubeDL.init(context)
        FFmpeg.init(context)
        temp.deleteRecursively() // 강제 종료로 남은 임시 파일
        // 갱신해 둔 것이 앱에 넣은 것보다 새 버전이면 그것을 쓴다
        val updated = ytdlpDir.listFiles().orEmpty().filter { YtDlpUpdater.isNewer(it.name, YTDLP_VERSION) }.maxByOrNull { it.name }
        if (updated != null) {
            ytdlpFile = updated
        } else if (!ytdlpFile.isFile) {
            ytdlpDir.deleteRecursively()
            ytdlpDir.mkdirs()
            val part = File(ytdlpFile.path + ".part")
            context.resources.openRawResource(R.raw.ytdlp).use { i -> part.outputStream().use(i::copyTo) }
            part.renameTo(ytdlpFile)
        }
    }

    /** 끝나면(성공·실패·취소) 지워지는 임시 폴더 */
    fun <R> withTemp(body: (File) -> R): R {
        val dir = File(temp, UUID.randomUUID().toString())
        dir.mkdirs()
        try {
            return body(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    /** 새 yt-dlp 가 실제로 실행되면 바꾼다 */
    internal fun replaceYtdlp(version: String, bytes: ByteArray, cancel: Cancel): Boolean {
        val old = ytdlpFile
        val next = File(ytdlpDir, version)
        val part = File(ytdlpDir, "$version.part")
        part.writeBytes(bytes)
        if (!part.renameTo(next)) return false
        ytdlpFile = next
        var ok = false
        try {
            ok = withTemp { work -> ytdlp(work, listOf("--version")).capture(cancel, 60) }.let { it.code == 0 && it.stdout.trim() == version }
        } finally {
            if (!ok) {
                ytdlpFile = old
                next.delete()
            }
        }
        if (ok) old.delete()
        return ok
    }

    /** 사용자 설정 파일은 읽지 않는다. URL 은 부르는 쪽이 `--` 뒤에 붙인다. */
    fun ytdlp(work: File, args: List<String>) = builder(
        work,
        listOf(
            File(bin, "libpython.so").path, ytdlpFile.path, "--ignore-config", "--no-warnings", "--no-color", "--no-cache-dir",
            "--js-runtimes", "quickjs:${File(bin, "libqjs.so").path}", "--ffmpeg-location", File(bin, "libffmpeg.so").path,
        ) + args,
    )

    fun ffmpeg(work: File, args: List<String>) = builder(work, listOf(File(bin, "libffmpeg.so").path, "-hide_banner", "-nostats") + args)

    fun ffprobe(work: File, args: List<String>) = builder(work, listOf(File(bin, "libffprobe.so").path, "-hide_banner") + args)

    /** 직접 읽는 미디어 주소의 입력 옵션 (네트워크 프로토콜만 허용, 인증서 확인) */
    fun networkInput(url: String, headers: String): List<String> = buildList {
        addAll(listOf("-protocol_whitelist", "http,https,tcp,tls,crypto", "-rw_timeout", "30000000"))
        if (url.asciiLower().startsWith("https://")) addAll(listOf("-tls_verify", "1", "-ca_file", certs.path))
        if (headers.isNotEmpty()) addAll(listOf("-headers", headers))
    }

    private fun builder(work: File, command: List<String>) = ProcessBuilder(command).directory(work).apply {
        environment().apply {
            put("LD_LIBRARY_PATH", "$python/lib:$packages/ffmpeg/usr/lib")
            put("SSL_CERT_FILE", certs.path)
            put("PATH", System.getenv("PATH").orEmpty() + ":" + bin.path)
            put("PYTHONHOME", python.path)
            put("HOME", work.path)
            put("TMPDIR", work.path)
        }
    }

    companion object {
        @Volatile
        private var instance: Tools? = null

        /** 처음에는 실행 파일을 푸느라 몇 초 걸린다. 백그라운드 스레드에서 부른다. */
        fun get(context: Context): Tools = instance ?: synchronized(this) {
            instance ?: Tools(context.applicationContext).also { instance = it }
        }
    }
}
