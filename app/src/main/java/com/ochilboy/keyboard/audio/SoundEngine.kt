package com.ochilboy.keyboard.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.ochilboy.keyboard.model.SoundPreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class SoundEngine(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sampleRate = 22050

    private val androidClick: ShortArray = synthesizeClick(freq = 1200.0, decay = 0.008, noiseAmt = 0.25)
    private val mechanicalClicks: List<ShortArray> = listOf(
        synthesizeClick(freq = 750.0, decay = 0.015, noiseAmt = 0.45),
        synthesizeClick(freq = 820.0, decay = 0.014, noiseAmt = 0.40),
        synthesizeClick(freq = 690.0, decay = 0.016, noiseAmt = 0.50)
    )
    private val penScratches: List<ShortArray> = listOf(
        synthesizeScratch(durationMs = 28, baseFreq = 2600.0),
        synthesizeScratch(durationMs = 34, baseFreq = 2200.0),
        synthesizeScratch(durationMs = 24, baseFreq = 3000.0)
    )
    private val typewriterClicks: List<ShortArray> = listOf(
        synthesizeClick(freq = 1650.0, decay = 0.018, noiseAmt = 0.65),
        synthesizeClick(freq = 1520.0, decay = 0.020, noiseAmt = 0.60)
    )

    fun playKeyFeedback(preset: SoundPreset, volume: Float, haptic: Boolean) {
        if (haptic) triggerHaptic()
        if (preset == SoundPreset.NONE || volume <= 0.01f) return

        val samples = when (preset) {
            SoundPreset.NONE -> return
            SoundPreset.ANDROID -> androidClick
            SoundPreset.MECHANICAL -> mechanicalClicks.random()
            SoundPreset.PEN_PAPER -> penScratches.random()
            SoundPreset.TYPEWRITER -> typewriterClicks.random()
            SoundPreset.MIXED -> (mechanicalClicks + penScratches + typewriterClicks + listOf(androidClick)).random()
        }

        scope.launch {
            playPcm(samples, volume.coerceIn(0f, 1f))
        }
    }

    private fun playPcm(samples: ShortArray, volume: Float) {
        try {
            val scaled = ShortArray(samples.size) { i ->
                (samples[i] * volume).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(scaled.size * 2)
                .build()

            track.write(scaled, 0, scaled.size)
            track.play()
            Thread.sleep((scaled.size * 1000L / sampleRate) + 15L)
            track.release()
        } catch (_: Exception) {
        }
    }

    private fun synthesizeClick(freq: Double, decay: Double, noiseAmt: Double): ShortArray {
        val count = (sampleRate * 0.035).toInt()
        return ShortArray(count) { i ->
            val t = i.toDouble() / sampleRate
            val env = exp(-t / decay)
            val tone = sin(2.0 * PI * freq * t)
            val noise = (Random.nextDouble() * 2.0 - 1.0) * noiseAmt
            val v = (tone * (1.0 - noiseAmt) + noise) * env * 22000.0
            v.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun synthesizeScratch(durationMs: Int, baseFreq: Double): ShortArray {
        val count = (sampleRate * durationMs) / 1000
        return ShortArray(count) { i ->
            val t = i.toDouble() / sampleRate
            val env = sin(PI * i / count)
            val grit = (Random.nextDouble() * 2.0 - 1.0) * 0.75 + sin(2.0 * PI * baseFreq * t) * 0.25
            val v = grit * env * 14000.0
            v.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun triggerHaptic() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(18L)
            }
        } catch (_: Exception) {
        }
    }
}
