package com.chrisuthe.hudsp.feature

import com.chrisuthe.hudsp.core.ImportBoundary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportStagerTest {

    private val validStereo = """
        {
          "format": "headunit-correction/1",
          "name": "test",
          "channels": "stereo",
          "overall_gain_db": 0.0,
          "curve": [[20, 2.5], [20000, -1.5]]
        }
    """.trimIndent()

    @Test
    fun stage_returns_profile_and_human_readable_summary() {
        val outcome = ImportStager.stage(validStereo.toByteArray(Charsets.UTF_8))
        assertTrue("expected a staged outcome, was $outcome", outcome is StageOutcome.Staged)
        val staged = outcome as StageOutcome.Staged
        assertEquals("test", staged.profile.name)
        assertEquals(
            "\"test\": stereo, 2 points, 20-20000 Hz, overall gain +0.0 dB",
            staged.summary,
        )
    }

    @Test
    fun stage_rejects_malformed_file_without_throwing() {
        val outcome = ImportStager.stage("not json at all {{{".toByteArray(Charsets.UTF_8))
        assertTrue("malformed input must be rejected, not staged", outcome is StageOutcome.Failed)
    }

    @Test
    fun stage_rejects_oversized_file() {
        val outcome = ImportStager.stage(ByteArray(ImportBoundary.DEFAULT_MAX_BYTES + 1))
        assertTrue("oversized input must be rejected at the boundary", outcome is StageOutcome.Failed)
    }
}
