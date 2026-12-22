package com.mytv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeTvTest {

    @Test
    fun frontPageOpensTheTvInterface() {
        assertEquals(YouTubeTv.URL, YouTubeTv.rewrite("https://www.youtube.com/", true))
        assertEquals(YouTubeTv.URL, YouTubeTv.rewrite("https://www.youtube.com", true))
        assertEquals(YouTubeTv.URL, YouTubeTv.rewrite("https://m.youtube.com/?app=m", true))
    }

    @Test
    fun videoLinksAndOtherSitesAreLeftAlone() {
        val watch = "https://www.youtube.com/watch?v=abc"
        assertEquals(watch, YouTubeTv.rewrite(watch, true))
        assertEquals("https://www.youtube.com/", YouTubeTv.rewrite("https://www.youtube.com/", false))
        assertEquals("https://www.hotstar.com/", YouTubeTv.rewrite("https://www.hotstar.com/", true))
        assertEquals("https://music.youtube.com/", YouTubeTv.rewrite("https://music.youtube.com/", true))
    }

    @Test
    fun recognisesTvInterfacePages() {
        assertTrue(YouTubeTv.isTvUrl("https://www.youtube.com/tv"))
        assertTrue(YouTubeTv.isTvUrl("https://www.youtube.com/tv#/browse?c=FEtopics"))
        assertTrue(YouTubeTv.isTvUrl("https://www.youtube.com/tv/"))
        assertFalse(YouTubeTv.isTvUrl("https://www.youtube.com/tvshows"))
        assertFalse(YouTubeTv.isTvUrl("https://www.youtube.com/watch?v=tv"))
        assertFalse(YouTubeTv.isTvUrl("https://example.com/tv"))
        assertFalse(YouTubeTv.isTvUrl(null))
    }
}
