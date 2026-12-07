package com.chrisuthe.hudsp.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportBoundaryTest {

    @Test
    fun decodes_valid_utf8() {
        val text = """{"format":"headunit-correction/1"}"""
        val out = ImportBoundary.decode(text.toByteArray(Charsets.UTF_8)).getOrThrow()
        assertEquals(text, out)
    }

    @Test
    fun rejects_oversized() {
        val big = ByteArray(1024)
        assertTrue(ImportBoundary.decode(big, maxBytes = 512).isFailure)
    }

    @Test
    fun rejects_invalid_utf8() {
        // A lone continuation byte (0x80) is not valid UTF-8.
        assertTrue(ImportBoundary.decode(byteArrayOf(0x80.toByte())).isFailure)
    }
}
