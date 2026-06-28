package com.example.morsereader.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.morsereader.audio.WaveShape
import com.example.morsereader.data.ChapterStore
import com.example.morsereader.data.Tokenizer
import com.example.morsereader.playback.PlaybackRepository
import com.example.morsereader.playback.ViewMode
import com.example.morsereader.service.MorsePlaybackService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LearnPhase { IDLE, PLAYING, AWAITING_INPUT, CORRECT, WRONG, REVEALED, COMPLETE }

class MorseViewModel(app: Application) : AndroidViewModel(app) {

    private var currentChapterId: String? = null

    private val _learnPhase = MutableStateFlow(LearnPhase.IDLE)
    val learnPhase: StateFlow<LearnPhase> = _learnPhase

    // Set true just before triggering learn playback; cleared when isPlaying → false.
    // Prevents the isPlaying observer from mistakenly entering AWAITING_INPUT on an
    // unrelated stop event (e.g. switching modes).
    @Volatile private var learnWordActive = false

    init {
        loadGlobalPrefs()
        launchAutoSave()
        observePlayingForLearn()
    }

    // ── Global prefs (WPM, WaveShape) ────────────────────────────────────────

    private fun loadGlobalPrefs() {
        val prefs = getApplication<Application>()
            .getSharedPreferences(PREFS_GLOBAL, Context.MODE_PRIVATE)
        PlaybackRepository.setWpm(prefs.getInt(KEY_WPM, 20))
        PlaybackRepository.setWaveShape(
            prefs.getString(KEY_WAVE_SHAPE, WaveShape.SINE.name)
                ?.let { runCatching { WaveShape.valueOf(it) }.getOrNull() } ?: WaveShape.SINE
        )
    }

    private fun saveGlobalPrefs() {
        val prefs = getApplication<Application>()
            .getSharedPreferences(PREFS_GLOBAL, Context.MODE_PRIVATE)
        val s = PlaybackRepository.state.value
        prefs.edit().putInt(KEY_WPM, s.wpm).putString(KEY_WAVE_SHAPE, s.waveShape.name).apply()
    }

    // ── Auto-save cursor (debounced, via SharedPreferences — fast) ────────────

    @OptIn(FlowPreview::class)
    private fun launchAutoSave() {
        viewModelScope.launch {
            PlaybackRepository.wordCursor
                .debounce(1_000L)
                .collect { cursor ->
                    val id = currentChapterId ?: return@collect
                    withContext(Dispatchers.IO) {
                        ChapterStore.saveProgress(getApplication(), id, cursor)
                    }
                }
        }
    }

    // ── Learn mode observer ───────────────────────────────────────────────────

    // When the audio stops naturally (word finished), transition to AWAITING_INPUT.
    // The learnWordActive flag prevents false triggers from unrelated stops.
    private fun observePlayingForLearn() {
        viewModelScope.launch {
            PlaybackRepository.state
                .map { it.isPlaying }
                .distinctUntilChanged()
                .collect { playing ->
                    if (!playing && learnWordActive) {
                        learnWordActive = false
                        _learnPhase.value = LearnPhase.AWAITING_INPUT
                    }
                }
        }
    }

    // ── Chapter loading ───────────────────────────────────────────────────────

    fun loadChapter(id: String) {
        currentChapterId = id
        // Reset learn state for the new chapter
        learnWordActive = false
        _learnPhase.value = LearnPhase.IDLE
        viewModelScope.launch(Dispatchers.IO) {
            val text   = ChapterStore.loadText(getApplication(), id)
            val cursor = ChapterStore.loadProgress(getApplication(), id)

            val tokens  = Tokenizer.tokenize(text)
            val wordIdx = Tokenizer.wordIndices(tokens)
            val clampedCursor = cursor.coerceIn(0, maxOf(wordIdx.lastIndex, 0))

            withContext(Dispatchers.Main) {
                PlaybackRepository.text.value        = text
                PlaybackRepository.tokens.value      = tokens
                PlaybackRepository.wordIndices.value = wordIdx
                PlaybackRepository.setWordCursor(clampedCursor)
                if (wordIdx.isNotEmpty()) {
                    PlaybackRepository.setActiveTokenIndex(wordIdx[clampedCursor])
                }
            }
        }
    }

    // ── Settings ──────────────────────────────────────────────────────────────

    fun setWpm(wpm: Int) {
        PlaybackRepository.setWpm(wpm)
        saveGlobalPrefs()
    }

    fun setWaveShape(shape: WaveShape) {
        PlaybackRepository.setWaveShape(shape)
        saveGlobalPrefs()
    }

    fun setViewMode(mode: ViewMode) {
        if (mode == ViewMode.LEARN) {
            enterLearnMode()
        } else {
            learnWordActive = false
            _learnPhase.value = LearnPhase.IDLE
            PlaybackRepository.setViewMode(mode)
            // Stop any in-progress learn playback
            if (PlaybackRepository.state.value.isPlaying) action(MorsePlaybackService.ACTION_PAUSE)
        }
    }

    // ── Playback ──────────────────────────────────────────────────────────────

    fun playPause() = action(MorsePlaybackService.ACTION_PLAY_PAUSE)
    fun nextWord()  = action(MorsePlaybackService.ACTION_NEXT_WORD)
    fun prevWord()  = action(MorsePlaybackService.ACTION_PREV_WORD)

    fun jumpToToken(tokenIdx: Int) {
        val ctx = getApplication<Application>()
        ctx.startForegroundService(
            Intent(ctx, MorsePlaybackService::class.java)
                .setAction(MorsePlaybackService.ACTION_JUMP_TO_TOKEN)
                .putExtra(MorsePlaybackService.EXTRA_TOKEN_INDEX, tokenIdx)
        )
    }

    // ── Learn mode ────────────────────────────────────────────────────────────

    private fun enterLearnMode() {
        if (PlaybackRepository.state.value.isPlaying) action(MorsePlaybackService.ACTION_PAUSE)
        learnWordActive = false
        PlaybackRepository.setViewMode(ViewMode.LEARN)
        _learnPhase.value = LearnPhase.IDLE
    }

    // Resets cursor to word 0 and starts learn playback from there.
    fun startLearnFromBeginning() {
        val words = PlaybackRepository.wordIndices.value
        if (words.isEmpty()) return
        PlaybackRepository.setWordCursor(0)
        PlaybackRepository.setActiveTokenIndex(words[0])
        PlaybackRepository.resetMorseViewState()
        startLearnWord()
    }

    // Plays the current word (initial start or replay after wrong answer).
    fun startLearnWord() {
        learnWordActive = true
        _learnPhase.value = LearnPhase.PLAYING
        action(MorsePlaybackService.ACTION_PLAY_LEARN_WORD)
    }

    // Checks the user's typed answer against the current word.
    fun checkLearnAnswer(input: String) {
        val words  = PlaybackRepository.wordIndices.value
        val cursor = PlaybackRepository.wordCursor.value
        val tokens = PlaybackRepository.tokens.value
        if (words.isEmpty() || cursor !in words.indices) return

        val target = tokens[words[cursor]].text.trim()
        _learnPhase.value = if (input.trim().equals(target, ignoreCase = true)) {
            LearnPhase.CORRECT
        } else {
            LearnPhase.WRONG
        }
    }

    // Reveals the correct answer without advancing — user can then choose to continue.
    fun revealLearnAnswer() {
        _learnPhase.value = LearnPhase.REVEALED
    }

    // Advances to the next word after a correct answer.
    fun nextLearnWord() {
        val words = PlaybackRepository.wordIndices.value
        val cursor = PlaybackRepository.wordCursor.value
        if (words.isEmpty()) return

        if (cursor >= words.lastIndex) {
            _learnPhase.value = LearnPhase.COMPLETE
            return
        }

        learnWordActive = true
        _learnPhase.value = LearnPhase.PLAYING
        action(MorsePlaybackService.ACTION_NEXT_LEARN_WORD)
    }

    private fun action(a: String) {
        val ctx = getApplication<Application>()
        ctx.startForegroundService(Intent(ctx, MorsePlaybackService::class.java).setAction(a))
    }

    // ── Clean exit ────────────────────────────────────────────────────────────

    override fun onCleared() {
        val id = currentChapterId
        if (id != null) {
            ChapterStore.saveProgress(
                getApplication(), id, PlaybackRepository.wordCursor.value, commit = true
            )
        }
        val prefs = getApplication<Application>()
            .getSharedPreferences(PREFS_GLOBAL, Context.MODE_PRIVATE)
        val s = PlaybackRepository.state.value
        prefs.edit().putInt(KEY_WPM, s.wpm).putString(KEY_WAVE_SHAPE, s.waveShape.name).commit()
        super.onCleared()
    }

    companion object {
        private const val PREFS_GLOBAL    = "morse_prefs"
        private const val KEY_WPM         = "wpm"
        private const val KEY_WAVE_SHAPE  = "wave_shape"
    }
}
