package com.chrisuthe.hudsp.core

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * The import byte boundary: enforces a size cap and strict UTF-8 before a String reaches
 * [CorrectionParser]. This is where the byte-level cases of the hostile-file requirement live
 * (oversized, non-UTF-8) — the parser itself only sees a decoded String.
 */
object ImportBoundary {

    /** Correction files are a few KB; 1 MiB is a generous cap that still bounds a hostile file. */
    const val DEFAULT_MAX_BYTES = 1_048_576

    fun decode(bytes: ByteArray, maxBytes: Int = DEFAULT_MAX_BYTES): Result<String> {
        if (bytes.size > maxBytes) {
            return Result.failure(IllegalArgumentException("file too large (${bytes.size} > $maxBytes bytes)"))
        }
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            Result.success(decoder.decode(ByteBuffer.wrap(bytes)).toString())
        } catch (e: CharacterCodingException) {
            Result.failure(IllegalArgumentException("file is not valid UTF-8", e))
        }
    }
}
