package com.example.morsereader.playback

import com.example.morsereader.audio.WaveShape

enum class ViewMode { TEXT, MORSE, LEARN }

data class PlaybackState(
    val isPlaying: Boolean = false,
    val wpm: Int = 20,
    val frequencyHz: Int = 600,
    val activeTokenIndex: Int? = null,
    val waveShape: WaveShape = WaveShape.SINE,
    val viewMode: ViewMode = ViewMode.TEXT
)