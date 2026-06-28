package com.example.morsereader.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/**
 * Sample-accurate tone gate.
 *
 * writeSamples() runs on the caller's thread (the dedicated MorseAudio thread in MorsePlayer)
 * and writes exactly the requested number of PCM samples to the AudioTrack.  Timing is
 * determined by sample count, not OS timers, so accuracy is ≤1 sample (0.02 ms) regardless
 * of WPM.
 *
 * stop() sets `running = false` (checked between 512-sample chunks) and releases the AudioTrack
 * so any in-progress write() returns immediately with an error code.
 */
class AudioTrackToneGate(override val sampleRate: Int = 44100) : ToneGate {

    private val freqHz    = AtomicInteger(600)
    private val waveShape = AtomicReference(WaveShape.SINE)

    @Volatile private var track: AudioTrack? = null
    @Volatile private var running = false

    // Amplitude envelope state — persists across writeSamples() calls for smooth transitions
    private var phase = 0.0
    private var amp   = 0.0

    private val attackPerSample = 1.0 / (sampleRate * 0.002)   // 2 ms linear attack
    private val decayFactor     = exp(-1.0 / (sampleRate * 0.008))  // 8 ms exponential decay
    private val peakAmp         = 0.28

    override fun setFrequencyHz(hz: Int)       { freqHz.set(hz.coerceIn(100, 2000)) }
    override fun setWaveShape(s: WaveShape)    { waveShape.set(s) }

    override fun start() {
        if (track != null) return
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        track = AudioTrack.Builder()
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
            .setBufferSizeInBytes(minBuf)   // minimum system buffer — no extra latency
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        phase   = 0.0
        amp     = 0.0
        running = true
        track?.play()
    }

    override fun stop() {
        running = false          // tell writeSamples() to exit its loop
        val t = track ?: return
        track = null             // null before release so writeSamples() detects immediately
        runCatching { t.pause(); t.flush(); t.release() }
    }

    override fun writeSamples(samples: Int, toneOn: Boolean): Boolean {
        if (!running) return false
        val t = track ?: return false

        val buf = ShortArray(minOf(samples, 512))
        var remaining = samples
        val phaseInc  = 2.0 * PI * freqHz.get() / sampleRate
        val shape     = waveShape.get()   // read once per call; changes take effect next element

        while (remaining > 0) {
            if (!running) return false      // stop() was called between chunks
            val count = minOf(remaining, buf.size)

            for (i in 0 until count) {
                amp = if (toneOn) {
                    min(amp + attackPerSample, peakAmp)
                } else {
                    val d = amp * decayFactor
                    if (d < 1e-6) 0.0 else d
                }
                phase += phaseInc
                if (phase > 2.0 * PI) phase -= 2.0 * PI

                val s = when (shape) {
                    WaveShape.SINE     -> sin(phase)
                    WaveShape.SQUARE   -> sign(sin(phase)).toDouble()
                    WaveShape.TRIANGLE -> if (phase < PI) phase / PI * 2.0 - 1.0
                                         else             3.0 - phase / PI * 2.0
                    WaveShape.SAWTOOTH -> phase / PI - 1.0
                }
                buf[i] = (s * Short.MAX_VALUE * amp).toInt().toShort()
            }

            if (t.write(buf, 0, count) < 0) return false   // track released externally
            remaining -= count
        }
        return true
    }
}
