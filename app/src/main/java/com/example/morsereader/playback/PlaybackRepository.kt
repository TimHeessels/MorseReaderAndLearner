package com.example.morsereader.playback

import com.example.morsereader.audio.WaveShape
import com.example.morsereader.data.Token
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class MorseViewState(
    val toneOn: Boolean = false,
    val charIdx: Int = -1,   // which character within the active token (-1 = between tokens)
    val elemIdx: Int = -1    // which dit/dah within that character (-1 = inter-letter gap)
)

object PlaybackRepository {
    val text          = MutableStateFlow("")
    val tokens        = MutableStateFlow<List<Token>>(emptyList())
    val wordIndices   = MutableStateFlow(IntArray(0))
    val wordCursor    = MutableStateFlow(0)
    val morseViewState = MutableStateFlow(MorseViewState())

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state

    fun setPlaying(playing: Boolean)     = _state.update { it.copy(isPlaying = playing) }
    fun setWpm(wpm: Int)                 = _state.update { it.copy(wpm = wpm) }
    fun setFreq(hz: Int)                 = _state.update { it.copy(frequencyHz = hz) }
    fun setWaveShape(shape: WaveShape)   = _state.update { it.copy(waveShape = shape) }
    fun setViewMode(mode: ViewMode)      = _state.update { it.copy(viewMode = mode) }
    fun setActiveTokenIndex(i: Int?)     = _state.update { it.copy(activeTokenIndex = i) }
    fun setWordCursor(i: Int)            { wordCursor.value = i }
    fun setMorseViewState(toneOn: Boolean, charIdx: Int, elemIdx: Int) {
        morseViewState.value = MorseViewState(toneOn, charIdx, elemIdx)
    }
    fun resetMorseViewState()            { morseViewState.value = MorseViewState() }
}
