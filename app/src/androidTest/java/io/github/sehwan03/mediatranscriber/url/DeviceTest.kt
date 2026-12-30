package io.github.sehwan03.mediatranscriber.url

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.sehwan03.mediatranscriber.MainActivity
import io.github.sehwan03.mediatranscriber.browser.LectureBrowser
import io.github.sehwan03.mediatranscriber.browser.refine
import io.github.sehwan03.mediatranscriber.url.UrlException.Kind
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 휴대폰의 실제 yt-dlp · FFmpeg 로 확인한다. 외부 사이트 대신 기기 안의 HTTP 서버를 쓴다. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tools = Tools.get(context)
    private val find = Discovery(tools)
    private val dir = File(context.cacheDir, "test-site")
    private val work = File(context.cacheDir, "work")
    private val out = File(context.cacheDir, "test-out.m4a")
    private lateinit var base: String
    private val servers = mutableListOf<ServerSocket>()

    @Before
    fun setUp() {
        dir.deleteRecursively()
        dir.mkdirs()
        base = serve(0)
    }

    @After
    fun tearDown() {
        servers.forEach(ServerSocket::close)
        dir.deleteRecursively()
        out.delete()
        assertTrue("임시 파일이 남음", work.list().isNullOrEmpty())
    }

    private fun serve(delayMs: Long): String {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).also(servers::add)
        thread(isDaemon = true) {
            while (true) {
                val s = runCatching { server.accept() }.getOrNull() ?: return@thread
                thread(isDaemon = true) {
                    runCatching {
                        s.use {
                            val r = s.getInputStream().bufferedReader()
                            val (method, target) = r.readLine().split(' ')
                            var cookie = ""
                            while (true) {
                                val line = r.readLine()
                                if (line.isNullOrEmpty()) break
                                if (line.startsWith("Cookie:", ignoreCase = true)) cookie = line.substringAfter(':')
                            }
                            val path = target.substringBefore('?').trimStart('/')
                            // private/ 는 login 에서 받은 쿠키가 있어야 열린다
                            val f = if (path.startsWith("private/") && "sid=SECRETSID" !in cookie) File(dir, "denied") else File(dir, path)
                            val login = if (path == "login.html") "Set-Cookie: sid=SECRETSID; Path=/; HttpOnly\r\n" else ""
                            val type = mapOf("mp4" to "video/mp4", "m3u8" to "application/vnd.apple.mpegurl", "ts" to "video/mp2t", "html" to "text/html; charset=utf-8")
                            val body = if (f.isFile) f.readBytes() else "not found".toByteArray()
                            val o = s.getOutputStream()
                            o.write(
                                ("HTTP/1.1 ${if (f.isFile) "200 OK" else "404 Not Found"}\r\n${login}Content-Type: ${type[f.extension] ?: "application/octet-stream"}\r\n" +
                                    "Content-Length: ${body.size}\r\nAccept-Ranges: none\r\nConnection: close\r\n\r\n").toByteArray(),
                            )
                            if (method != "HEAD") {
                                if (delayMs == 0L) o.write(body) else body.asList().chunked(16 * 1024).forEach { o.write(it.toByteArray()); Thread.sleep(delayMs) }
                            }
                            o.flush()
                        }
                    }
                }
            }
        }
        return "http://127.0.0.1:${server.localPort}"
    }

    private fun ffmpeg(vararg args: String) {
        val r = tools.ffmpeg(dir, listOf("-loglevel", "error", "-y") + args).capture(Cancel(), 60)
        assertEquals(r.stderr, 0, r.code)
    }

    private fun video(name: String, sec: Int, faststart: Boolean = true, size: String = "160x120") {
        File(dir, name).parentFile?.mkdirs()
        val flags = if (faststart) arrayOf("-movflags", "+faststart") else emptyArray()
        ffmpeg(
            "-f", "lavfi", "-i", "testsrc2=duration=$sec:size=$size:rate=10", "-f", "lavfi", "-i", "sine=frequency=440:duration=$sec",
            "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", *flags, name,
        )
    }

    private fun page(name: String, html: String) = File(dir, name).apply { parentFile?.mkdirs() }.writeText(html)

    private fun assertAudio(v: UrlVideo, sec: Double) {
        val progress = mutableListOf<Float>()
        Extractor(tools).extract(v, out, Cancel()) { progress += it }
        val p = tools.ffprobe(dir, listOf("-v", "error", "-show_entries", "stream=codec_name,sample_rate,channels:format=duration", "-of", "default=nw=1", out.path)).capture(Cancel(), 20)
        assertTrue(p.stdout, "codec_name=aac" in p.stdout && "sample_rate=16000" in p.stdout && "channels=1" in p.stdout && "h264" !in p.stdout)
        assertEquals(sec, p.stdout.substringAfter("duration=").trim().toDouble(), 0.5)
        assertEquals(progress.sorted(), progress)
        assertEquals(1f, progress.last())
    }

    private fun expect(kind: Kind, body: () -> Unit) {
        try {
            body()
        } catch (e: UrlException) {
            assertEquals(e.message, kind, e.kind)
            assertFalse("SECRET" in e.message!!)
            return
        }
        fail("$kind 이어야 함")
    }

    @Test
    fun directMp4() {
        video("lecture.mp4", 3)
        val v = find.find("$base/lecture.mp4", Cancel()).single()
        assertEquals(3.0, v.durationSec!!, 0.3)
        assertAudio(v, 3.0)
    }

    @Test
    fun hls() {
        video("src.mp4", 6)
        ffmpeg("-i", "src.mp4", "-c", "copy", "-hls_time", "2", "-hls_playlist_type", "vod", "-f", "hls", "index.m3u8")
        val v = find.find("$base/index.m3u8?token=SECRET", Cancel()).single()
        assertTrue(v.ext, "HLS" in v.ext)
        assertAudio(v, 6.0)
    }

    /** 색인이 끝에 있는 MP4 는 임시 파일 경로로, 목록에서는 고른 영상만 */
    @Test
    fun choosesOneOfSeveral() {
        video("week1.mp4", 2)
        video("week2.mp4", 8, faststart = false, size = "640x360")
        page("course.html", "<title>강의</title><video><source src='week1.mp4' type='video/mp4'></video><video><source src='week2.mp4' type='video/mp4'></video>")
        val videos = find.find("$base/course.html", Cancel())
        assertEquals(2, videos.size)
        assertAudio(videos[1], 8.0)
    }

    @Test
    fun lecturePlayerInsideIframe() {
        video("contents/ssmovie.mp4", 3)
        page("course.html", "<title>강의실</title><iframe width='800' src='/em/abc123?userId=SECRETUSER'></iframe>")
        page("em/abc123", "<script>var contentUri = '/viewer/content.php?content_id=abc123';</script>")
        page(
            "viewer/content.php",
            "<content><content_playing_info><content_id>abc123</content_id><content_duration>3</content_duration><main_media><desktop><html5>" +
                "<method>progressive</method><media_uri>$base/contents/ssmovie.mp4</media_uri></html5></desktop></main_media></content_playing_info>" +
                "<content_metadata><title>3주차 강의</title></content_metadata></content>",
        )
        val v = find.find("$base/course.html", Cancel()).single()
        assertEquals("3주차 강의" to "Xinics", v.title to v.extractor)
        assertEquals("$base/", v.direct!!.referer)
        assertAudio(v, 3.0)
    }

    @Test
    fun mediaInPlayerConfig() {
        video("src.mp4", 5)
        File(dir, "vod/lec02").mkdirs()
        ffmpeg("-i", "src.mp4", "-c", "copy", "-hls_time", "2", "-hls_playlist_type", "vod", "-f", "hls", "vod/lec02/playlist.m3u8")
        video("vod/lec01.mp4", 2)
        page("player.html", """<title>온라인 강의</title><script>var conf={"items":[{"src":"\/vod\/lec01.mp4"},{"src":"\/vod\/lec02\/playlist.m3u8"}]};</script>""")
        val videos = find.find("$base/player.html?sid=SECRET", Cancel())
        assertEquals(2, videos.size)
        assertTrue(videos.all { it.durationSec != null })
        assertAudio(videos.first { it.ext == "HLS" }, 5.0)
    }

    @Test
    fun plainPageInsideIframe() {
        video("clip.mp4", 3)
        page("inner.html", "<title>inner</title><video src='clip.mp4'></video>")
        page("outer.html", "<p>강의 안내</p><iframe src='inner.html'></iframe>")
        val v = find.find("$base/outer.html", Cancel()).single()
        assertEquals("$base/", v.referer)
        assertAudio(v, 3.0)
    }

    @Test
    fun errors() {
        page("week5.html", "<iframe src='https://v.kr.kollus.com/s?jwt=SECRETJWT'></iframe>")
        expect(Kind.Drm) { find.find("$base/week5.html", Cancel()) }
        expect(Kind.InvalidUrl) { find.find("--exec calc", Cancel()) }
        expect(Kind.Failed) { find.find("$base/missing.mp4?token=SECRET", Cancel()) }
    }

    /** 추출 도중 취소하면 바로 끝나고 파일·프로세스가 남지 않는다 */
    @Test
    fun cancelLeavesNothing() {
        video("long.mp4", 60)
        val slow = serve(100)
        for (v in listOf(
            UrlVideo("$slow/long.mp4", title = "yt-dlp"),
            UrlVideo("$slow/long.mp4", title = "direct", direct = DirectMedia("$slow/long.mp4", "$slow/")),
        )) {
            val cancel = Cancel()
            thread { Thread.sleep(2500); cancel.cancel() }
            val t = System.currentTimeMillis()
            expect(Kind.Cancelled) { Extractor(tools).extract(v, out, cancel) {} }
            assertTrue(System.currentTimeMillis() - t < 6000)
            assertFalse(out.exists())
        }
        Thread.sleep(500)
        val left = File("/proc").list().orEmpty().filter { it.toIntOrNull() != null }
            .mapNotNull { runCatching { File("/proc/$it/cmdline").readText() }.getOrNull() }.filter { "libpython" in it || "libffmpeg" in it }
        assertEquals(emptyList<String>(), left)
    }

    /** https 는 인증서를 확인한다 */
    @Test
    fun https() {
        fun probe(url: String) = tools.ffprobe(dir, listOf("-v", "error") + tools.networkInput(url, "") + listOf("-show_entries", "format=duration", "-i", url)).capture(Cancel(), 30).stderr
        val bad = probe("https://expired.badssl.com/")
        assertTrue(bad, "certificate" in bad.lowercase())
        val good = probe("https://www.google.com/")
        assertFalse(good, "certificate" in good.lowercase() || "Option" in good)
    }

    /** 앱 안 브라우저로 [path] 를 열고 [done] 이 될 때까지 기다린 뒤 결과를 돌려준다 */
    private fun <R> browse(path: String, done: (LectureBrowser) -> Boolean, result: (LectureBrowser) -> R): R {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var b: LectureBrowser
            scenario.onActivity {
                b = LectureBrowser(it, "$base/$path")
                b.view.settings.mediaPlaybackRequiresUserGesture = false
                it.addContentView(b.view, b.view.layoutParams)
            }
            val end = System.currentTimeMillis() + 15_000
            var ok = false
            while (!ok && System.currentTimeMillis() < end) {
                Thread.sleep(200)
                scenario.onActivity { ok = done(b) }
            }
            var r: R? = null
            scenario.onActivity {
                r = result(b)
                b.destroy()
            }
            assertTrue("감지하지 못함", ok)
            return r!!
        }
    }

    private fun loginThen(body: String) = page("login.html", "<title>로그인</title><script>location.href='private/lecture.html'</script>").also {
        page("private/lecture.html", "<title>5주차 강의</title>$body")
    }

    /** 로그인 쿠키가 있어야 받을 수 있는 MP4 와 HLS (다른 프레임 안) */
    @Test
    fun browserCapturesAfterLogin() {
        video("private/lec.mp4", 20, size = "640x360")
        ffmpeg("-i", "private/lec.mp4", "-c", "copy", "-hls_time", "4", "-hls_playlist_type", "vod", "-f", "hls", "private/index.m3u8")
        page("private/player.html", "<video autoplay muted src='index.m3u8?sig=SECRET'></video>")
        loginThen("<video autoplay muted src='lec.mp4?sig=SECRET'></video><iframe src='player.html'></iframe>")
        expect(Kind.Extract) { Extractor(tools).extract(UrlVideo("$base/x", title = "x", direct = DirectMedia("$base/private/lec.mp4", "$base/")), out, Cancel()) {} }
        val found = browse("login.html", { it.count == 2 }) { it.videos() }
        assertFalse("SECRET" in found.toString())
        val videos = find.fillDurations(refine(found, Cancel()), Cancel())
        assertEquals(setOf("mp4", "HLS"), videos.map { it.ext }.toSet())
        for (v in videos) {
            assertTrue(v.title, v.title.startsWith("5주차 강의"))
            assertTrue("쿠키 없음", v.direct!!.headers.any { it.first == "Cookie" && "SECRETSID" in it.second })
            assertAudio(v, 20.0)
        }
        // Colab 이 쓰는 저장 공간과 섞이지 않는다
        assertFalse("SECRETSID" in android.webkit.CookieManager.getInstance().getCookie(base).orEmpty())
    }

    @Test
    fun browserMarksDrmPage() {
        video("private/lec.mp4", 3)
        loginThen(
            "<video autoplay muted src='lec.mp4'></video><script>navigator.requestMediaKeySystemAccess('org.w3.clearkey'," +
                "[{initDataTypes:['cenc'],videoCapabilities:[{contentType:'video/mp4; codecs=\"avc1.42E01E\"'}]}]).catch(()=>{})</script>",
        )
        val videos = browse("login.html", { it.drm && it.videos().isNotEmpty() }) { it.videos() }
        assertTrue(videos.all { it.unsupportedReason == "DRM" })
        expect(Kind.Drm) { Extractor(tools).extract(videos.first(), out, Cancel()) {} }
    }

    /** 공식 릴리스를 받아 확인하고, 실행되지 않는 파일이면 원래 것으로 되돌린다 */
    @Test
    fun updatesYtdlpSafely() {
        val updater = YtDlpUpdater(context, tools)
        val tag = updater.latestTag()!!
        assertTrue(tag, tag >= YTDLP_VERSION)
        val bytes = updater.download(tag, Cancel())
        assertNotNull(bytes)
        val before = tools.ytdlpFile
        assertFalse(tools.replaceYtdlp("2099.01.01", "broken".toByteArray(), Cancel()))
        assertFalse(tools.replaceYtdlp("2099.01.02", bytes!!, Cancel())) // 버전이 다름
        assertEquals(before, tools.ytdlpFile)
        assertEquals(listOf(before.name), before.parentFile!!.list()!!.toList())
    }

    @Test
    fun toolVersions() {
        val y = tools.ytdlp(dir, listOf("--version")).capture(Cancel(), 60)
        assertEquals(y.stderr, YTDLP_VERSION, y.stdout.trim())
        assertNotNull(Regex("ffmpeg version").find(tools.ffmpeg(dir, listOf("-version")).capture(Cancel(), 20).stdout))
    }
}
