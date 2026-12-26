package com.shiftandchangemedia.soundmi.player

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer

data class EqPreset(
    val name: String,
    val bandOffsetsDb: FloatArray, // 5 bands relative gain in dB (-10..+10)
    val bassStrength: Short        // 0..1000
)

class AudioEqualizerManager {
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var currentSessionId: Int = 0
    var activePresetIndex: Int = 0
        private set

    val presets: List<EqPreset> = listOf(
        EqPreset("Flat", floatArrayOf(0f, 0f, 0f, 0f, 0f), 0),
        EqPreset("Warm TV", floatArrayOf(3f, 2f, 0f, 1f, 2f), 250),
        EqPreset("Bass Boost", floatArrayOf(6f, 4f, 0f, 1f, 2f), 650),
        EqPreset("Vocal Clear", floatArrayOf(-2f, 1f, 4f, 3f, 0f), 100),
        EqPreset("Acoustic", floatArrayOf(2f, 1f, 1f, 3f, 3f), 150),
        EqPreset("Late Night", floatArrayOf(-3f, 1f, 3f, 1f, -2f), 0)
    )

    fun attachToSession(audioSessionId: Int, presetIndex: Int = activePresetIndex) {
        if (audioSessionId == 0) return
        if (audioSessionId == currentSessionId && equalizer != null) {
            applyPreset(presetIndex)
            return
        }
        release()
        currentSessionId = audioSessionId
        runCatching {
            equalizer = Equalizer(0, audioSessionId).apply { enabled = true }
            bassBoost = BassBoost(0, audioSessionId).apply { enabled = true }
            applyPreset(presetIndex)
        }
    }

    fun applyPreset(index: Int) {
        val safeIdx = index.coerceIn(0, presets.lastIndex)
        activePresetIndex = safeIdx
        val preset = presets[safeIdx]

        runCatching {
            val eq = equalizer ?: return@runCatching
            val bands = eq.numberOfBands.toInt()
            val range = eq.bandLevelRange // millibels e.g. [-1500, 1500]
            val minMb = range[0].toInt()
            val maxMb = range[1].toInt()

            for (b in 0 until bands) {
                val mappedIdx = ((b.toFloat() / bands.coerceAtLeast(1)) * preset.bandOffsetsDb.size)
                    .toInt()
                    .coerceIn(0, preset.bandOffsetsDb.lastIndex)
                val targetMb = (preset.bandOffsetsDb[mappedIdx] * 100f).toInt().coerceIn(minMb, maxMb)
                eq.setBandLevel(b.toShort(), targetMb.toShort())
            }
            eq.enabled = safeIdx != 0
        }

        runCatching {
            val bb = bassBoost ?: return@runCatching
            if (bb.strengthSupported) {
                bb.setStrength(preset.bassStrength)
                bb.enabled = preset.bassStrength > 0
            }
        }
    }

    fun release() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        equalizer = null
        bassBoost = null
        currentSessionId = 0
    }
}
