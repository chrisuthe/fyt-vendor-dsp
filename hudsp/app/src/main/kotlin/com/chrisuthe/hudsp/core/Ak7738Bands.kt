package com.chrisuthe.hudsp.core

/**
 * The 36 fixed center frequencies of the AK7738's stereo-linked graphic EQ, ascending.
 *
 * Transcribed verbatim from the driver's `C7738NOR7870.J6` table (the authoritative source;
 * the markdown reference in `AK7738_DSP.md` has a few transcription drifts, e.g. band 4 and
 * band 21). 17 bands sit below ~470 Hz, giving dense control over room modes. These are the
 * centers fed to [BandFit.fitToBands]; band gains are gain-only (fixed Fc/Q).
 */
object Ak7738Bands {
    val centersHz: List<Double> = listOf(
        20.0, 24.0, 29.0, 36.0, 45.0, 53.0, 65.0, 80.0, 100.0, 120.0,
        140.0, 170.0, 210.0, 260.0, 320.0, 390.0, 470.0, 570.0, 700.0, 850.0,
        1000.0, 1300.0, 1600.0, 1900.0, 2300.0, 2800.0, 3400.0, 4100.0, 5000.0, 6100.0,
        7500.0, 9000.0, 11000.0, 14000.0, 17000.0, 20000.0,
    )
}
