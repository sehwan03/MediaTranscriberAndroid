package io.github.sehwan03.mediatranscriber.colab

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColabLinkTest {
    private val origin = "https://abc-0-colab.googleusercontent.com"
    private val blob = "blob:$origin/1234"
    private val wait = ColabWait("mt-auto-1-2", File("a.m4a"))

    @Test
    fun onlyTheAwaitedTxtFromColabIsAccepted() {
        assertTrue(wait.accepts(origin, blob, "mt-auto-1-2.txt"))
        assertTrue(wait.accepts(origin, blob, "mt-auto-1-2 (1).txt"))
        assertFalse(wait.accepts(origin, blob, "mt-auto-1-20.txt"))
        assertFalse(wait.accepts(origin, blob, "mt-auto-1-2.exe"))
        assertFalse(wait.accepts(origin, blob, "other.txt"))
        assertFalse(wait.accepts("https://evil.example", "blob:https://evil.example/x", "mt-auto-1-2.txt"))
        assertFalse(wait.accepts(origin, "blob:https://evil.example/x", "mt-auto-1-2.txt"))
        assertFalse(wait.accepts(origin, "https://evil.example/x", "mt-auto-1-2.txt"))
        val fake = "https://googleusercontent.com.evil.example"
        assertFalse(wait.accepts(fake, "blob:$fake/x", "mt-auto-1-2.txt"))
    }

    @Test
    fun audioIsOnlyForColab() {
        assertTrue(isColabPage(NOTEBOOK_URL))
        assertFalse(isColabPage("https://colab.research.google.com.evil.example/"))
        assertFalse(isColabPage(null))
        assertFalse(isColabOrigin("http://abc.googleusercontent.com"))
        assertFalse(isColabOrigin("https://evilgoogleusercontent.com"))
    }

    @Test
    fun resultAndStatesAreRead() {
        assertEquals("안녕하세요.\n끝", cleanResult("\uFEFF안녕하세요.\r\n\n  끝 \n"))
        assertEquals(NotebookState.Clearing, NotebookState.parse("clearing"))
        assertEquals(NotebookState.Loading, NotebookState.parse("other"))
        assertEquals(NotebookState.NoGpu, NotebookState.parse("nogpu"))
        assertEquals(NotebookState.Stale, NotebookState.parse("stale"))
        assertEquals("mt-auto-10-3", uploadStem(10, 3))
    }
}
