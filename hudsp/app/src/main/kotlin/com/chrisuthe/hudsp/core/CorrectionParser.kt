package com.chrisuthe.hudsp.core

import com.chrisuthe.hudsp.core.model.Channels
import com.chrisuthe.hudsp.core.model.CorrectionProfile
import com.chrisuthe.hudsp.core.model.CurvePoint
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Parses and validates the `headunit-correction/1` interchange file.
 *
 * Producer-agnostic (Music Assistant, REW, hand-written). Returns [Result.failure] with a
 * human-readable message on any violation and never throws, so a malformed or hostile file is
 * rejected cleanly rather than crashing the import (design Review Focus #5). Byte-level limits
 * (size, UTF-8 decoding) are enforced upstream at the import boundary; this operates on a
 * String that has already been decoded.
 */
object CorrectionParser {

    private const val FORMAT_TAG = "headunit-correction/1"

    fun parse(json: String): Result<CorrectionProfile> {
        val root: JsonElement = try {
            JsonParser.parseString(json)
        } catch (e: Exception) {
            return fail("not valid JSON: ${e.message}")
        }
        if (!root.isJsonObject) return fail("top level must be a JSON object")
        val obj = root.asJsonObject

        val format = obj.stringOrNull("format") ?: return fail("missing \"format\"")
        if (format != FORMAT_TAG) {
            return fail("unsupported format \"$format\"; expected \"$FORMAT_TAG\"")
        }

        val name = obj.stringOrNull("name") ?: return fail("missing \"name\"")

        val channels = when (val c = obj.stringOrNull("channels")) {
            "mono" -> Channels.MONO
            "stereo" -> Channels.STEREO
            else -> return fail("\"channels\" must be \"mono\" or \"stereo\" (was ${c ?: "absent"})")
        }

        val overallGainDb = obj.numberOrNull("overall_gain_db")
            ?: return fail("\"overall_gain_db\" must be a number")

        val curveEl = obj.get("curve")
        if (curveEl == null || !curveEl.isJsonArray) return fail("\"curve\" must be an array")
        val curveArr = curveEl.asJsonArray
        if (curveArr.isEmpty) return fail("\"curve\" must not be empty")

        val curve = ArrayList<CurvePoint>(curveArr.size())
        for (i in 0 until curveArr.size()) {
            val el = curveArr[i]
            if (!el.isJsonArray) return fail("curve[$i] must be a [freq, gain] pair")
            val pair = el.asJsonArray
            if (pair.size() != 2) return fail("curve[$i] must have exactly 2 numbers")
            val freq = pair[0].numberOrNull() ?: return fail("curve[$i] frequency is not a number")
            val gain = pair[1].numberOrNull() ?: return fail("curve[$i] gain is not a number")
            if (!freq.isFinite() || freq <= 0.0) {
                return fail("curve[$i] frequency must be a positive, finite number (was $freq)")
            }
            if (!gain.isFinite()) return fail("curve[$i] gain must be a finite number (was $gain)")
            if (i > 0 && freq <= curve[i - 1].freqHz) {
                return fail("curve frequencies must strictly ascend (curve[$i] = $freq)")
            }
            curve.add(CurvePoint(freq, gain))
        }

        return Result.success(CorrectionProfile(name, channels, overallGainDb, curve))
    }

    private fun fail(message: String): Result<CorrectionProfile> =
        Result.failure(IllegalArgumentException(message))

    private fun JsonObject.stringOrNull(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonObject.numberOrNull(key: String): Double? = get(key)?.numberOrNull()

    private fun JsonElement.numberOrNull(): Double? =
        takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
}
