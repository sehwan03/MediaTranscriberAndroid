package io.github.sehwan03.mediatranscriber.url

import io.github.sehwan03.mediatranscriber.url.UrlException.Kind
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Windows 앱(Rust)의 단위 테스트와 같은 입력·기대값 */
class UrlTest {
    private val base = URL("https://lms.example.ac.kr/course/view?id=1")
    private fun List<URL>.strings() = map(URL::toString)

    @Test
    fun validatesUrls() {
        assertEquals("https://example.com/a.mp4", validateUrl("  https://example.com/a.mp4 "))
        assertNotNull(validateUrl("http://127.0.0.1:8080/x.m3u8"))
        for (bad in listOf(
            "", "ftp://x", "--exec calc", "-o evil", "--config-locations=x", "https://a.com/x\ny", "https://user:pw@a.com/",
            "https:///path", "https://a.com\\b.com/", "https://a.com/" + "x".repeat(5000),
        )) assertNull(bad.take(40), validateUrl(bad))
    }

    @Test
    fun findsUrlInSharedText() {
        assertEquals("https://youtu.be/abc?si=x", findUrl("강의 제목\nhttps://youtu.be/abc?si=x"))
        assertNull(findUrl("주소 없음"))
    }

    @Test
    fun linksOpenAndPlainTextSearchesGoogle() {
        fun link(s: String) = Address.Link(s)
        assertEquals(link("https://lms.example.ac.kr/ultra"), resolveInput("https://lms.example.ac.kr/ultra"))
        assertEquals(link("https://lms.example.ac.kr/course?id=1"), resolveInput(" lms.example.ac.kr/course?id=1 "))
        assertEquals(link("https://youtube.com"), resolveInput("youtube.com"))
        assertEquals(link("https://localhost:8080/x"), resolveInput("localhost:8080/x"))
        assertEquals(link("https://192.168.0.10"), resolveInput("192.168.0.10"))
        assertEquals(link("https://youtu.be/abc"), resolveInput("강의 제목 https://youtu.be/abc"))
        fun search(s: String) = Address.Search("https://www.google.com/search?q=$s")
        assertEquals(search("%ED%8C%8C%EC%9D%B4%EC%8D%AC"), resolveInput("파이썬"))
        assertEquals(search("rust+egui+tutorial"), resolveInput("rust egui tutorial"))
        assertEquals(search("3.5"), resolveInput("3.5"))
        assertEquals(Address.Search(searchUrl("node.js 강의")), resolveInput("node.js 강의"))
        assertEquals("https://www.google.com/search?q=a%26b%3Dc%23d", searchUrl("a&b=c#d"))
        assertNull(resolveInput("   "))
        assertNull(resolveInput("file:///C:/x"))
    }

    @Test
    fun redactsTokens() {
        assertEquals("https://cdn.x/v/a.m3u8", redactUrl("https://cdn.x/v/a.m3u8?token=SECRET#t=1"))
        val out = redactText("ERROR: HTTP 403 for https://cdn.x/a.m3u8?sig=SECRET (forbidden)")
        assertFalse("SECRET" in out)
        assertTrue("https://cdn.x/a.m3u8" in out)
    }

    @Test
    fun headersAreCleaned() {
        val block = ffmpegHeaderBlock(
            listOf("cookie" to "a=b", "X-Other" to "1", "Referer" to "https://a.com/\r\nX: y", "Origin" to "https://a.com", "Cookie" to "c=d"),
        )
        assertEquals("Cookie: a=b\r\nOrigin: https://a.com\r\n", block)
        val media = DirectMedia("https://a.com/v.mp4?t=SECRET", "https://a.com/", listOf("Cookie" to "SECRET"), browser = true)
        assertFalse("SECRET" in media.toString())
    }

    @Test
    fun fileStemsAreSafe() {
        assertEquals("1주차_ 강의 소개 _ Part 1_", safeFileStem("1주차: 강의 소개 / Part 1?"))
        assertEquals("video", safeFileStem("   ...  "))
        assertEquals(120, safeFileStem("가".repeat(300)).length)
    }

    @Test
    fun findsIframesAndSkipsNoise() {
        val html = """<iframe width=640 src="https://player.example.com/em/abc?x=1&amp;y=2"></iframe>
            <IFRAME data-src='/viewer/play.php?id=7' src="about:blank"></IFRAME>
            <iframe src="https://www.googletagmanager.com/ns.html?id=GTM"></iframe>
            <iframe src="javascript:void(0)"></iframe>"""
        assertEquals(
            listOf("https://player.example.com/em/abc?x=1&y=2", "https://lms.example.ac.kr/viewer/play.php?id=7"),
            Page.findIframes(html, base).strings(),
        )
    }

    @Test
    fun findsMediaUrlsInScriptsAndJson() {
        val html = """<script>var cfg = {"file":"https:\/\/cdn.example.com\/v\/lec01.mp4?sig=a&e=1","poster":"x.jpg"};
            player.setup({ sources: [{ file: '/hls/lec02/index.m3u8' }] });
            var codec = "audio/mp4a.40.2"; </script>
            <video><source src="//cdn2.example.com/lec03.mp4"></video>"""
        assertEquals(
            listOf(
                "https://lms.example.ac.kr/hls/lec02/index.m3u8",
                "https://cdn.example.com/v/lec01.mp4?sig=a&e=1",
                "https://cdn2.example.com/lec03.mp4",
            ),
            Page.findMediaUrls(html, base).strings(),
        )
        for (space in listOf('\u00a0', '\u3000')) {
            assertEquals(1, Page.findMediaUrls("<p>강의${space}lec01.mp4${space}끝</p>", base).size)
        }
    }

    @Test
    fun skipsPlayerIntroAndDetectsDrm() {
        val html = "<script>a='/uniplayer/intro.mp4'; b='/contents/media_files/screen.mp4';</script>"
        assertEquals(listOf("https://lms.example.ac.kr/contents/media_files/screen.mp4"), Page.findMediaUrls(html, base).strings())
        assertEquals("Kollus", Page.drmMarker("<iframe src='https://v.kr.kollus.com/s?jwt=x'>"))
        assertEquals("Widevine", Page.drmMarker("keySystems: {'com.widevine.alpha': {}}"))
        assertNull(Page.drmMarker("<video src='a.mp4'>"))
    }

    @Test
    fun blocksInternalHostsFromPublicPages() {
        for (bad in listOf(
            "http://127.0.0.1:8080/a.mp4", "http://192.168.0.5/a.mp4", "http://127.1/a.mp4", "http://2130706433/a.mp4",
            "http://[::1]/a.mp4", "http://localhost/a.mp4", "ftp://x/a.mp4",
        )) assertNull(bad, Page.resolve(bad, base))
        assertNotNull(Page.resolve("https://8.8.8.8/a.mp4", base))
        assertNotNull(Page.resolve("/a.mp4", URL("http://127.0.0.1:9000/page.html")))
    }

    @Test
    fun readsTitleAndReferer() {
        assertEquals("3주차 & 실습", Page.title("<html><head><TITLE> 3주차 &amp; 실습 </TITLE>"))
        assertEquals("https://lms.example.ac.kr/", Page.originReferer(base))
        assertEquals("http://a.com:81/", Page.originReferer(URL("http://A.com:81/x")))
    }

    private val xml = """<?xml version="1.0"?>
<content version="1.0"><content_playing_info version="1.0"><content_id>691c78806e785</content_id><content_type>video1</content_type>
<content_duration>2327.43</content_duration>
<main_media><desktop><html5><method>progressive</method><media_uri>https://cdn.example.ac.kr/contents/media_files/mobile/ssmovie.mp4</media_uri></html5>
<flash_fallback><method>pseudo</method><media_uri>https://other/x.mp4</media_uri></flash_fallback></desktop></main_media>
</content_playing_info><content_metadata version="1.0"><title><![CDATA[2025-11-18 강의 & 실습]]></title></content_metadata></content>"""

    @Test
    fun parsesLecturePlayer() {
        val info = Xinics.parseXml(xml)!!
        assertEquals("2025-11-18 강의 & 실습", info.title)
        assertEquals("https://cdn.example.ac.kr/contents/media_files/mobile/ssmovie.mp4", info.mediaUri)
        assertEquals(2327.43, info.durationSec!!, 0.0)
        assertNull(Xinics.parseXml(xml.replace("<method>progressive</method>", "<method>drm_stream</method>")))
        val uri = "/viewer/ssplayer/uniplayer_support/content.php?content_id=691c78806e785"
        assertEquals(uri, Xinics.findContentUri("var playerType = 'Uniplayer';\nvar contentUri = '$uri';"))
        assertNull(Xinics.findContentUri("<html>nothing</html>"))
        assertNull(Xinics.findContentUri("x = 'content.php?content_id=a b<script>'"))
    }

    @Test
    fun parsesYtDlpOutput() {
        val one = YtDlp.parse(
            """{"id":"a","title":"lecture","duration":125.5,"ext":"mp4","width":1280,"extractor_key":"Generic","protocol":"https"}""", "https://x/a.mp4",
        ).single()
        assertEquals("lecture", one.title)
        assertEquals(125.5, one.durationSec!!, 0.0)
        assertNull(one.playlistIndex)
        assertNull(one.unsupportedReason)
        val many = YtDlp.parse(
            """{"_type":"playlist","entries":[
            {"id":"1","title":"one","ext":"mp4","protocol":"m3u8_native","duration":null},
            null,
            {"id":"2","title":"two","is_live":true,"playlist_index":3},
            {"id":"3","title":"three","_has_drm":true}]}""", "https://lms/page",
        )
        assertEquals(listOf(1, 3, 4), many.map { it.playlistIndex })
        assertEquals("mp4 HLS", many[0].ext)
        assertNull(many[0].durationSec)
        assertNotNull(many[1].unsupportedReason)
        assertTrue(many[2].drm)
        val part = YtDlp.parsePartial("""{"_type":"playlist","entries":[null,{"id":"b","title":"둘째","playlist_index":2}]}""", "https://e.com/l")
        assertEquals("둘째" to 2, part.single().let { it.title to it.playlistIndex })
        assertTrue(YtDlp.parsePartial("null", "https://e.com/l").isEmpty())
        assertTrue(YtDlp.parsePartial("", "https://e.com/l").isEmpty())
    }

    @Test
    fun classifiesErrorsAndHidesTokens() {
        assertEquals(Kind.Unsupported, YtDlp.classify("ERROR: [generic] Unsupported URL: https://x/y?k=SECRET").kind)
        val auth = YtDlp.classify("ERROR: HTTP Error 403: Forbidden https://cdn/a.m3u8?token=SECRET")
        assertEquals(Kind.AuthRequired, auth.kind)
        assertFalse("SECRET" in auth.message!!)
        assertEquals(Kind.Drm, YtDlp.classify("ERROR: This video is DRM protected").kind)
        assertEquals(Kind.Expired, Extractor.directError(true, "Server returned 403 Forbidden").kind)
        assertEquals(Kind.AuthRequired, Extractor.directError(false, "Server returned 403 Forbidden").kind)
    }
}

class YtDlpUpdaterTest {
    @Test
    fun onlyNewerOfficialVersionsAreUsed() {
        assertTrue(YtDlpUpdater.isNewer("2027.01.05", "2026.12.12"))
        assertTrue(YtDlpUpdater.isNewer("2026.12.12.1", "2026.12.12"))
        assertFalse(YtDlpUpdater.isNewer("2026.12.12", "2026.12.12"))
        assertFalse(YtDlpUpdater.isNewer("2025.01.01", "2026.12.12"))
        assertFalse(YtDlpUpdater.isNewer("9999/../../x", "2026.12.12"))
        assertFalse(YtDlpUpdater.isNewer("2027.01.05.part", "2026.12.12"))
        val sum = "a".repeat(64)
        assertEquals(sum, YtDlpUpdater.checksum("${"b".repeat(64)}  yt-dlp.exe\n$sum  yt-dlp\n"))
        assertNull(YtDlpUpdater.checksum("xyz  yt-dlp\n"))
    }
}
