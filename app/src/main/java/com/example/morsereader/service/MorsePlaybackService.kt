package com.example.morsereader.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.morsereader.audio.AudioTrackToneGate
import com.example.morsereader.audio.TickPlayer
import com.example.morsereader.playback.PlaybackRepository
import com.example.morsereader.playback.MorsePlayer
import com.example.morsereader.playback.ViewMode
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class MorsePlaybackService : Service() {

    companion object {
        const val ACTION_PLAY_PAUSE        = "morse.PLAY_PAUSE"
        const val ACTION_PLAY              = "morse.PLAY"
        const val ACTION_PAUSE             = "morse.PAUSE"
        const val ACTION_STOP              = "morse.STOP"
        const val ACTION_NEXT_WORD         = "morse.NEXT_WORD"
        const val ACTION_PREV_WORD         = "morse.PREV_WORD"
        const val ACTION_JUMP_TO_TOKEN     = "morse.JUMP_TO_TOKEN"
        const val ACTION_PLAY_LEARN_WORD   = "morse.PLAY_LEARN_WORD"
        const val ACTION_NEXT_LEARN_WORD   = "morse.NEXT_LEARN_WORD"
        const val EXTRA_TOKEN_INDEX        = "tokenIndex"

        const val CHANNEL_ID = "morse_playback"

        fun intent(ctx: Context, action: String): Intent =
            Intent(ctx, MorsePlaybackService::class.java).setAction(action)
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val toneGate   = AudioTrackToneGate()
    private val player     = MorsePlayer(toneGate)
    private val tickPlayer = TickPlayer()

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        startForeground(1, buildNotification(isPlaying = false))
        // Propagate wave-shape changes to the audio thread immediately (atomic read per buffer)
        serviceScope.launch {
            PlaybackRepository.state
                .map { it.waveShape }
                .distinctUntilChanged()
                .collect { shape -> toneGate.setWaveShape(shape) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY              -> play()
            ACTION_PAUSE             -> pause()
            ACTION_PLAY_PAUSE        -> togglePlayPause()
            ACTION_NEXT_WORD         -> skip(+1)
            ACTION_PREV_WORD         -> skip(-1)
            ACTION_JUMP_TO_TOKEN     -> {
                val idx = intent.getIntExtra(EXTRA_TOKEN_INDEX, -1)
                if (idx >= 0) jumpToToken(idx)
            }
            ACTION_PLAY_LEARN_WORD   -> playLearnWord()
            ACTION_NEXT_LEARN_WORD   -> skipLearn(+1)
            ACTION_STOP              -> stopSelfSafely()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        player.close()     // cancels job, shuts down audio executor
        tickPlayer.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ── Playback control ─────────────────────────────────────────────────────

    private fun togglePlayPause() {
        if (PlaybackRepository.state.value.isPlaying) pause() else play()
    }

    // Always call play() rather than player.stop() + play() in skip/jump — player.play()
    // increments the generation counter as its very first action, which prevents the old
    // job's onStopped callback from firing and clobbering the isPlaying state.
    private fun play(preSilenceMs: Int = 0) {
        val tokens = PlaybackRepository.tokens.value
        val words  = PlaybackRepository.wordIndices.value
        if (tokens.isEmpty() || words.isEmpty()) return

        val cursor = PlaybackRepository.wordCursor.value.coerceIn(0, words.lastIndex)
        PlaybackRepository.setWordCursor(cursor)

        PlaybackRepository.setPlaying(true)
        updateNotification(true)

        val stopAfterWords = if (PlaybackRepository.state.value.viewMode == ViewMode.LEARN) 1
                             else Int.MAX_VALUE

        player.play(
            scope            = serviceScope,
            tokens           = tokens,
            startTokenIndex  = words[cursor],
            wpmProvider      = { PlaybackRepository.state.value.wpm },
            freqHz           = PlaybackRepository.state.value.frequencyHz,
            preSilenceMs     = preSilenceMs,
            stopAfterWords   = stopAfterWords,
            onActiveToken    = { active ->
                PlaybackRepository.setActiveTokenIndex(active)
                advanceWordCursor(active, words)
            },
            onProgress = { charIdx, elemIdx, toneOn ->
                PlaybackRepository.setMorseViewState(toneOn, charIdx, elemIdx)
            },
            onStopped = {
                PlaybackRepository.setPlaying(false)
                updateNotification(false)
            }
        )
    }

    // Plays the current word in learn mode with a short lead-in silence (no tick).
    private fun playLearnWord() {
        PlaybackRepository.resetMorseViewState()
        play(preSilenceMs = 300)
    }

    // Advances to the next word in learn mode (with tick + longer lead-in), always plays.
    private fun skipLearn(delta: Int) {
        val words = PlaybackRepository.wordIndices.value
        if (words.isEmpty()) return

        val newCursor = (PlaybackRepository.wordCursor.value + delta).coerceIn(0, words.lastIndex)
        PlaybackRepository.setWordCursor(newCursor)
        PlaybackRepository.setActiveTokenIndex(words[newCursor])
        PlaybackRepository.resetMorseViewState()

        tickPlayer.play()
        play(preSilenceMs = 500)
    }

    private fun pause() {
        player.stop()
        PlaybackRepository.resetMorseViewState()
        PlaybackRepository.setPlaying(false)
        updateNotification(false)
    }

    private fun skip(delta: Int) {
        val words = PlaybackRepository.wordIndices.value
        if (words.isEmpty()) return

        val newCursor = (PlaybackRepository.wordCursor.value + delta).coerceIn(0, words.lastIndex)
        PlaybackRepository.setWordCursor(newCursor)
        PlaybackRepository.setActiveTokenIndex(words[newCursor])
        PlaybackRepository.resetMorseViewState()

        tickPlayer.play()

        if (PlaybackRepository.state.value.isPlaying) {
            // play() calls player.play() which increments generation BEFORE stopping the
            // old job — the old onStopped is therefore always suppressed. No separate
            // player.stop() needed.
            play(preSilenceMs = 500)
        }
    }

    private fun jumpToToken(tokenIdx: Int) {
        val words = PlaybackRepository.wordIndices.value
        if (words.isEmpty()) return

        // Binary-search for the last word token at or before tokenIdx
        var lo = 0; var hi = words.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (words[mid] <= tokenIdx) lo = mid else hi = mid - 1
        }
        val cursor = lo.coerceIn(0, words.lastIndex)
        PlaybackRepository.setWordCursor(cursor)
        PlaybackRepository.setActiveTokenIndex(words[cursor])
        PlaybackRepository.resetMorseViewState()

        tickPlayer.play()

        if (PlaybackRepository.state.value.isPlaying) {
            play(preSilenceMs = 500)
        }
    }

    // Advance wordCursor forward as the player crosses word boundaries
    private fun advanceWordCursor(activeTokenIdx: Int, words: IntArray) {
        var c = PlaybackRepository.wordCursor.value
        while (c < words.lastIndex && words[c + 1] <= activeTokenIdx) c++
        if (c != PlaybackRepository.wordCursor.value) PlaybackRepository.setWordCursor(c)
    }

    // ── Notification ─────────────────────────────────────────────────────────

    private fun stopSelfSafely() {
        pause()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val mgr = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(CHANNEL_ID, "Morse Playback", NotificationManager.IMPORTANCE_LOW)
            mgr.createNotificationChannel(ch)
        }
    }

    private fun updateNotification(isPlaying: Boolean) {
        getSystemService(NotificationManager::class.java).notify(1, buildNotification(isPlaying))
    }

    private fun buildNotification(isPlaying: Boolean): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val piPlayPause = PendingIntent.getService(this, 1, intent(this, ACTION_PLAY_PAUSE), flags)
        val piNext      = PendingIntent.getService(this, 2, intent(this, ACTION_NEXT_WORD), flags)
        val piPrev      = PendingIntent.getService(this, 3, intent(this, ACTION_PREV_WORD), flags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Morse Reader")
            .setContentText(if (isPlaying) "Playing…" else "Paused")
            .setOngoing(isPlaying)
            .addAction(android.R.drawable.ic_media_previous, "Prev", piPrev)
            .addAction(
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                "Play/Pause", piPlayPause
            )
            .addAction(android.R.drawable.ic_media_next, "Next", piNext)
            .build()
    }
}
