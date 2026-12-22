package com.mytv.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {

    @Test
    fun comparesVersionsNumerically() {
        assertTrue(Updater.isNewer("0.1.2", "0.1.1"))
        assertTrue(Updater.isNewer("0.2.0", "0.1.9"))
        assertTrue(Updater.isNewer("0.10.0", "0.9.0"))
        assertTrue(Updater.isNewer("1.0", "0.9.9"))
        assertFalse(Updater.isNewer("0.1.1", "0.1.1"))
        assertFalse(Updater.isNewer("0.1.0", "0.1.1"))
        assertFalse(Updater.isNewer("0.1", "0.1.0"))
    }
}
