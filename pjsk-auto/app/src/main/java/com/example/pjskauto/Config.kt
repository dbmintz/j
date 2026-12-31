// Kotlin, Config.kt, Android 8+ (API 26+), loaded from <externalFilesDir>/config.json
package com.example.pjskauto

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// All screen positions are fractions of the landscape screen (0..1).
// DEFAULTS ARE UNCALIBRATED PLACEHOLDERS, not measured from the game.
class Config(
    val sampleY: Float,          // row where notes are detected (above the judgment line = lead time)
    val tapY: Float,             // row where taps are injected (judgment line)
    val sampleX: FloatArray,     // per-lane detection x
    val tapX: FloatArray,        // per-lane tap x
    val threshold: Int,          // summed |dR|+|dG|+|dB| vs lane baseline to count as a note
    val patchW: Int,
    val patchH: Int,
    val cooldownMs: Long,        // min time between taps in one lane
    val tapMs: Long,             // tap stroke duration
    val dumpFrameAfterMs: Long,  // 0 = never; saves frame.png with sample(red)/tap(green) markers
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("_note", "UNCALIBRATED placeholders. Measure on frame.png, edit, push back, restart.")
        put("sampleY", sampleY.toDouble()); put("tapY", tapY.toDouble())
        put("sampleX", JSONArray(sampleX.map { it.toDouble() }))
        put("tapX", JSONArray(tapX.map { it.toDouble() }))
        put("threshold", threshold); put("patchW", patchW); put("patchH", patchH)
        put("cooldownMs", cooldownMs); put("tapMs", tapMs); put("dumpFrameAfterMs", dumpFrameAfterMs)
    }

    companion object {
        const val LANES = 7
        private fun arr(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }

        fun default() = Config(
            sampleY = 0.70f, tapY = 0.86f,
            sampleX = FloatArray(LANES) { 0.30f + 0.40f * it / (LANES - 1) },
            tapX = FloatArray(LANES) { 0.22f + 0.56f * it / (LANES - 1) },
            threshold = 120, patchW = 9, patchH = 3,
            cooldownMs = 60, tapMs = 12, dumpFrameAfterMs = 4000,
        )

        fun load(dir: File): Config {
            val f = File(dir, "config.json")
            if (!f.exists()) { val d = default(); f.writeText(d.toJson().toString(2)); return d }
            val j = JSONObject(f.readText())
            val c = Config(
                j.getDouble("sampleY").toFloat(), j.getDouble("tapY").toFloat(),
                arr(j.getJSONArray("sampleX")), arr(j.getJSONArray("tapX")),
                j.getInt("threshold"), j.getInt("patchW"), j.getInt("patchH"),
                j.getLong("cooldownMs"), j.getLong("tapMs"), j.getLong("dumpFrameAfterMs"),
            )
            require(c.sampleX.size == LANES && c.tapX.size == LANES) { "config needs $LANES lanes" }
            return c
        }
    }
}
