package com.example.morsereader.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Plays a short synthesized navigation click.
 * Uses MODE_STATIC so the sound is pre-baked and plays with minimal latency.
 */
class TickPlayer(sampleRate: Int = 44100) {

    private val track: AudioTrack? = run {
        val durationSamples = sampleRate * 14 / 1000   // 14 ms
        val buf = ShortArray(durationSamples)
        val phaseInc = 2.0 * PI * 1100.0 / sampleRate  // 1100 Hz — distinct from Morse tone
        var phase = 0.0
        for (i in buf.indices) {
            // Fast exponential decay: full amplitude → ~1% in 14 ms
            val env = exp(-i * 5.0 / durationSamples)
            phase += phaseInc
            buf[i] = (sin(phase) * Short.MAX_VALUE * 0.38 * env).toInt().toShort()
        }
        val byteCount = durationSamples * 2
        runCatching {
            AudioTrack.Builder()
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
                .setBufferSizeInBytes(byteCount)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
                .also { it.write(buf, 0, buf.size) }
        }.getOrNull()
    }

    fun play() {
        val t = track ?: return
        if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop()
        t.reloadStaticData()
        t.play()
    }

    fun release() {
        track?.release()
    }
}
