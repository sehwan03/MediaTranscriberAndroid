package io.github.sehwan03.mediatranscriber.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Windows 앱(capture.rs)의 단위 테스트와 같은 입력·기대값 */
class CaptureTest {
    private fun capture(page: String, title: String) = Capture().apply {
        pageStarted(page)
        titleChanged(title)
    }

    @Test
    fun classifiesMediaAndSkipsSegments() {
        assertEquals(MediaKind.Hls, classify("https://a/x/index.m3u8?t=1"))
        assertEquals(MediaKind.Dash, classify("https://a/manifest", "application/dash+xml"))
        assertEquals(MediaKind.Video, classify("https://a/v.mp4", "application/octet-stream"))
        assertEquals(MediaKind.Audio, classify("https://a/play", "audio/mpeg"))
        assertNull(classify("https://a/seg1.ts", "video/mp2t"))
        assertNull(classify("https://a/chunk.m4s", "video/iso.segment"))
        assertNull(classify("https://a/page.html", "text/html"))
    }

    @Test
    fun totalSizeFromRangeOrLength() {
        assertEquals(12345L, totalSize(206, "bytes 0-1/12345", 2))
        assertEquals(777L, totalSize(200, null, 777))
        assertNull(totalSize(206, null, 2))
        assertNull(totalSize(200, null, -1))
    }

    @Test
    fun mergesSameVideoAndKeepsOnlySafeHeaders() {
        val c = capture("https://lms.example/lecture", "3주차 강의")
        val headers = listOf(
            "Referer" to "https://lms.example/lecture", "User-Agent" to "Mozilla/5.0", "Authorization" to "Bearer secret", "Origin" to "a\r\nInjected: 1",
        )
        assertTrue(c.record("https://cdn.example/v/lec.mp4?sig=1", MediaKind.Video, headers))
        assertFalse(c.record("https://cdn.example/v/lec.mp4?sig=2", MediaKind.Video, headers))
        // 재생 이벤트는 길이만 더하고 실제 요청의 헤더를 덮어쓰지 않는다
        assertFalse(c.record("https://cdn.example/v/lec.mp4?sig=2", MediaKind.Video, listOf("Referer" to "https://lms.example/"), 90.0))
        assertFalse(c.record("https://cdn.example/uniplayer/intro.mp4", MediaKind.Video, emptyList()))
        assertFalse(c.record("https://rr1.googlevideo.com/videoplayback.mp4?x=1", MediaKind.Video, emptyList()))
        val v = c.toVideos { "s=1" }.single()
        val d = v.direct!!
        assertEquals("3주차 강의", v.title)
        assertEquals(90.0, v.durationSec!!, 0.0)
        assertTrue(d.browser && d.url.endsWith("sig=2"))
        assertEquals("Referer: https://lms.example/lecture\r\nUser-Agent: Mozilla/5.0\r\nCookie: s=1\r\n", d.headerBlock())
        assertFalse("s=1" in v.toString() || "sig=" in v.toString())
        // 값에 줄바꿈이 든 쿠키는 버린다
        assertFalse("Cookie" in c.toVideos { "a=1\r\nX: y" }.single().direct!!.headerBlock())
    }

    @Test
    fun blocksOnlyVideosFromDrmPages() {
        val c = capture("https://lms.example/p", "강의")
        c.record("https://cdn.example/a.mp4", MediaKind.Video, emptyList())
        c.record("https://cdn.example/b/index.m3u8", MediaKind.Hls, emptyList())
        assertEquals(listOf("강의 (1)" to "mp4", "강의 (2)" to "HLS"), c.toVideos { null }.map { it.title to it.ext })
        c.pageStarted("https://lms.example/drm")
        c.markDrm()
        c.record("https://cdn.example/c.mp4", MediaKind.Video, emptyList())
        assertTrue(c.drmHere)
        assertEquals(2, c.usable)
        val v = c.toVideos { null }
        assertNull(v[0].unsupportedReason)
        assertNotNull(v[2].unsupportedReason)
        c.pageStarted("https://lms.example/next")
        assertFalse(c.drmHere)
        assertTrue(c.toVideos { null }[2].drm)
    }

    @Test
    fun hlsMasterVariantsAndDrm() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\n720p/index.m3u8?t=1\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",URI=\"audio/en.m3u8\"\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=400000\nhttps://other.example/360p.m3u8\n"
        assertEquals(
            listOf("https://cdn.example/v/720p/index.m3u8", "https://cdn.example/v/audio/en.m3u8", "https://other.example/360p.m3u8"),
            hlsVariants(master, "https://cdn.example/v/master.m3u8?sig=9"),
        )
        assertTrue(hlsIsLive("#EXTM3U\n#EXTINF:6,\na.ts\n"))
        assertFalse(hlsIsLive("#EXTM3U\n#EXTINF:6,\na.ts\n#EXT-X-ENDLIST\n"))
        assertFalse(hlsIsLive(master))
        assertFalse(hlsHasDrm("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n"))
        assertTrue(hlsHasDrm("#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://x\",KEYFORMAT=\"com.apple.streamingkeydelivery\"\n"))
    }
}
