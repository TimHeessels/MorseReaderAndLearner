package com.example.morsereader.audio

interface ToneGate {
    val sampleRate: Int
    fun setFrequencyHz(hz: Int)
    fun setWaveShape(shape: WaveShape)
    fun start()
    fun stop()
    // Blocking: writes exactly `samples` PCM samples (tone or silence).
    // Returns false if the underlying AudioTrack was stopped before completion.
    fun writeSamples(samples: Int, toneOn: Boolean): Boolean
}
