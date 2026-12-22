package com.mytv.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformsTest {

    @Test
    fun matchesPlatformBySiteAndSubdomain() {
        assertEquals("yt", Platforms.forUrl("https://www.youtube.com/watch?v=abc")?.id)
        assertEquals("yt", Platforms.forUrl("https://m.youtube.com/")?.id)
        assertEquals("hs", Platforms.forUrl("https://www.jiohotstar.com/in/home")?.id)
        assertEquals("pv", Platforms.forUrl("https://www.primevideo.com/region/eu/detail/0ABC")?.id)
        assertNull(Platforms.forUrl("https://notyoutube.com/"))
        assertNull(Platforms.forUrl("file:///android_asset/home.html#yt,hs"))
        assertNull(Platforms.forUrl(null))
    }

    @Test
    fun netflixIsNotAPlatform() {
        assertNull(Platforms.forUrl("https://www.netflix.com/browse"))
        assertTrue(Platforms.all.none { it.name.contains("Netflix", ignoreCase = true) })
    }

    @Test
    fun onlyTheFourKeptSites() {
        assertEquals(listOf("yt", "pv", "hs", "sl"), Platforms.all.map { it.id })
        assertNull(Platforms.forUrl("https://www.zee5.com/"))
    }

    @Test
    fun signInPagesAreNotResumed() {
        assertFalse(Platforms.isResumable("https://www.amazon.in/ap/signin?openid.return_to=x"))
        assertFalse(Platforms.isResumable("https://www.hotstar.com/in/login"))
        assertTrue(Platforms.isResumable("https://www.youtube.com/watch?v=abc"))
    }
}
