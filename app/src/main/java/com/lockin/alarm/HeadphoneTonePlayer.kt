package com.lockin.alarm

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Synthesizes clean alarm tones and outputs strictly via USAGE_MEDIA (STREAM_MUSIC),
 * which Android routes exclusively to connected headphones and NEVER to the phone speaker.
 */
class HeadphoneTonePlayer {
    private val sampleRate = 44100
    @Volatile
    private var playing = false
    private var playThread: Thread? = null
    @Volatile
    private var activeTrack: AudioTrack? = null

    fun start(tone: String, fadeIn: Boolean, loop: Boolean = true) {
        stop()
        playing = true
        val pcm = synthesizePattern(tone)

        playThread = Thread {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            activeTrack = track
            try {
                track.setVolume(if (fadeIn) 0.08f else 1.0f)
                track.play()

                val startTime = System.currentTimeMillis()
                val fadeDurationMs = 6000f
                val chunkSize = 2048

                do {
                    var offset = 0
                    while (playing && offset < pcm.size) {
                        if (fadeIn) {
                            val elapsed = (System.currentTimeMillis() - startTime).toFloat()
                            val gain = (0.08f + 0.92f * (elapsed / fadeDurationMs).coerceIn(0f, 1f))
                            track.setVolume(gain)
                        }
                        val count = minOf(chunkSize, pcm.size - offset)
                        val written = track.write(pcm, offset, count)
                        if (written < 0) break
                        offset += count
                    }
                } while (playing && loop)
            } catch (_: Exception) {
                // Ignore audio interruption
            } finally {
                try {
                    track.pause()
                    track.flush()
                    track.release()
                } catch (_: Exception) {
                }
                if (activeTrack === track) {
                    activeTrack = null
                }
            }
        }.apply {
            name = "HeadphoneTonePlayer"
            start()
        }
    }

    fun stop() {
        playing = false
        activeTrack?.let { track ->
            try {
                track.pause()
                track.flush()
            } catch (_: Exception) {
            }
        }
        playThread?.interrupt()
        playThread = null
    }

    private fun synthesizePattern(tone: String): ShortArray {
        val durationSec = when (tone) {
            AlarmItem.TONE_DIGITAL -> 1.8
            AlarmItem.TONE_BELL -> 2.4
            else -> 2.6
        }
        val totalSamples = (sampleRate * durationSec).toInt()
        val buf = ShortArray(totalSamples)

        when (tone) {
            AlarmItem.TONE_BELL -> {
                // Clear resonant double bell chime (E5 -> B5)
                addToneNote(buf, 0.0, 1.0, 659.25, 0.42, harmonic2 = 1318.5, decay = 3.4)
                addToneNote(buf, 0.36, 1.2, 987.77, 0.36, harmonic2 = 1975.5, decay = 3.0)
            }
            AlarmItem.TONE_DIGITAL -> {
                // Crisp modern triple pulse beep
                addBeep(buf, 0.00, 0.12, 880.0, 0.40)
                addBeep(buf, 0.18, 0.12, 880.0, 0.40)
                addBeep(buf, 0.36, 0.14, 1174.66, 0.42)
                addBeep(buf, 0.72, 0.12, 880.0, 0.40)
                addBeep(buf, 0.90, 0.14, 1174.66, 0.42)
            }
            else -> {
                // Soft Chime: warm rising triad (C5 - E5 - G5 - C6)
                addToneNote(buf, 0.00, 1.1, 523.25, 0.32, harmonic2 = 1046.5, decay = 3.2)
                addToneNote(buf, 0.22, 1.1, 659.25, 0.30, harmonic2 = 1318.5, decay = 3.2)
                addToneNote(buf, 0.44, 1.2, 783.99, 0.30, harmonic2 = 1567.98, decay = 2.8)
                addToneNote(buf, 0.68, 1.5, 1046.50, 0.26, harmonic2 = 2093.0, decay = 2.4)
            }
        }
        return buf
    }

    private fun addToneNote(
        buf: ShortArray,
        startSec: Double,
        durSec: Double,
        freq: Double,
        amp: Double,
        harmonic2: Double,
        decay: Double
    ) {
        val startIdx = (startSec * sampleRate).toInt()
        val count = (durSec * sampleRate).toInt()
        for (i in 0 until count) {
            val idx = startIdx + i
            if (idx >= buf.size) break
            val t = i.toDouble() / sampleRate
            val attack = (t / 0.015).coerceAtMost(1.0)
            val env = attack * exp(-decay * t)
            val wave = sin(2.0 * PI * freq * t) * 0.8 + sin(2.0 * PI * harmonic2 * t) * 0.2
            val sample = (buf[idx] + (wave * env * amp * Short.MAX_VALUE).toInt())
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            buf[idx] = sample.toShort()
        }
    }

    private fun addBeep(
        buf: ShortArray,
        startSec: Double,
        durSec: Double,
        freq: Double,
        amp: Double
    ) {
        val startIdx = (startSec * sampleRate).toInt()
        val count = (durSec * sampleRate).toInt()
        for (i in 0 until count) {
            val idx = startIdx + i
            if (idx >= buf.size) break
            val t = i.toDouble() / sampleRate
            val attack = (t / 0.008).coerceAtMost(1.0)
            val release = ((durSec - t) / 0.012).coerceIn(0.0, 1.0)
            val env = attack * release
            val wave = sin(2.0 * PI * freq * t) * 0.85 + sin(2.0 * PI * freq * 2.0 * t) * 0.15
            val sample = (buf[idx] + (wave * env * amp * Short.MAX_VALUE).toInt())
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            buf[idx] = sample.toShort()
        }
    }
}
