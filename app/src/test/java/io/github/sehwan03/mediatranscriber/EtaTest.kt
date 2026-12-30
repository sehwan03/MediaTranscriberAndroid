package io.github.sehwan03.mediatranscriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaTest {
    /** 실제로 잰 업로드 뒤 걸린 시간과 크게 다르지 않아야 한다 */
    @Test
    fun startsFromMeasuredTimes() {
        for ((audioSec, actualSec) in listOf(17.0 to 66, 1817.0 to 79, 3201.0 to 117, 5418.0 to 143)) {
            val e = Eta(null)
            e.extracted(audioSec, 0)
            e.uploaded(0)
            assertTrue("$audioSec", kotlin.math.abs(e.endAt!! / 1000 - actualSec) < 25)
        }
    }

    @Test
    fun followsActualSpeed() {
        val e = Eta(1800.0)
        e.extracting(0f, 5000)
        assertNull(e.endAt)
        e.extracting(0.5f, 10_000)
        assertEquals(10_000L + 5_000 + 10_000 + 70_000 + 21_600, e.endAt!!)
        e.converting(0.1f, 100_000)
        e.converting(0.3f, 140_000) // 20% 에 40초 → 70% 에 140초
        assertEquals(280_000.0, e.endAt!!.toDouble(), 100.0)
    }

    @Test
    fun unknownLengthShowsNothing() {
        val e = Eta(null)
        e.extracting(0f, 0)
        e.extracting(0.5f, 10_000)
        assertNull(e.endAt)
    }

    @Test
    fun formatsRemainingTime() {
        assertEquals("약 3분 뒤 완료", remainingText(150_000, 0))
        assertEquals("약 1시간 5분 뒤 완료", remainingText(65 * 60_000, 0))
        assertEquals("곧 완료", remainingText(59_000, 0))
        assertEquals("곧 완료", remainingText(0, 20_000))
        assertNull(remainingText(0, 31_000))
    }
}
