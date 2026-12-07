package com.chrisuthe.hudsp.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Ak7738BandsTest {

    @Test
    fun has_36_ascending_centers_spanning_20hz_to_20khz() {
        val c = Ak7738Bands.centersHz
        assertEquals(36, c.size)
        assertEquals(20.0, c.first(), 1e-9)
        assertEquals(20000.0, c.last(), 1e-9)
        for (i in 1 until c.size) {
            assertTrue("centers must strictly ascend at $i: ${c[i - 1]} !< ${c[i]}", c[i] > c[i - 1])
        }
    }
}
