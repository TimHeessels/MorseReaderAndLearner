package com.example.morsereader.playback

import com.example.morsereader.audio.ToneGate
import com.example.morsereader.data.Token
import com.example.morsereader.morse.MorseMap
import kotlinx.coroutines.*
import java.util.concurrent.Executors

/**
 * Sample-accurate Morse sequencer.
 *
 * Timing is based on sample counts, not OS timers:
 *   unitSamples = sampleRate * 1200 / (wpm * 1000)   (PARIS standard)
 *
 * This means accuracy is ≤1 sample (0.02 ms), independent of OS scheduler jitter.
 * playToken() is a plain blocking function — no delay(), no suspension points — running on
 * a single MAX_PRIORITY thread so the audio thread is never preempted mid-element.
 *
 * Cancellation: stop() sets running=false in ToneGate (checked between 512-sample chunks)
 * and releases the AudioTrack so any in-progress write() returns immediately.
 */
class MorsePlayer(private val tone: ToneGate) {

    @Volatile private var generation = 0
    private var job: Job? = null

    // Single high-priority thread — audio must not be preempted for correct timing
    private val audioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r).also { it.name = "MorseAudio"; it.priority = Thread.MAX_PRIORITY; it.isDaemon = true }
    }
    private val audioDispatcher = audioExecutor.asCoroutineDispatcher()

    fun play(
        scope: CoroutineScope,
        tokens: List<Token>,
        startTokenIndex: Int,
        wpmProvider: () -> Int,
        freqHz: Int,
        preSilenceMs: Int = 0,
        stopAfterWords: Int = Int.MAX_VALUE,
        onActiveToken: (Int) -> Unit,
        onProgress: (charIdx: Int, elemIdx: Int, toneOn: Boolean) -> Unit = { _, _, _ -> },
        onStopped: () -> Unit
    ) {
        val gen = ++generation   // increment BEFORE stop() so the old job's finally skips side-effects
        stop()
        tone.setFrequencyHz(freqHz)
        tone.start()

        job = scope.launch(audioDispatcher) {
            try {
                // Silence before first token — gives listener a moment to prepare.
                // writeSamples() returns false if stopped; remaining loop also exits immediately.
                if (preSilenceMs > 0) {
                    tone.writeSamples(tone.sampleRate * preSilenceMs / 1000, false)
                }

                var i = startTokenIndex.coerceIn(0, tokens.lastIndex)
                var wordsPlayed = 0
                while (i in tokens.indices) {
                    if (!isActive) break
                    onActiveToken(i)
                    // Compute sample count per unit using integer arithmetic — avoids floating-point
                    // drift across tokens.  At 5 WPM: 10584 samples; at 60 WPM: 882 samples.
                    val wpm         = wpmProvider().coerceIn(1, 500)
                    val unitSamples = tone.sampleRate * 1200 / (wpm * 1000)
                    val isWord      = tokens[i].isWord
                    if (!playToken(tokens[i], unitSamples, onProgress)) break
                    if (isWord && ++wordsPlayed >= stopAfterWords) break
                    i++
                }
            } finally {
                withContext(NonCancellable) {
                    if (generation == gen) {
                        onProgress(-1, -1, false)
                        onStopped()
                    }
                }
            }
        }
    }

    /** Call this instead of stop() when the player is permanently done (e.g. onDestroy). */
    fun close() {
        stop()
        audioDispatcher.close()
        audioExecutor.shutdown()
    }

    fun stop() {
        job?.cancel()
        job = null
        tone.stop()   // unblocks any in-progress writeSamples()
    }

    // ── Per-token rendering ───────────────────────────────────────────────────

    private fun playToken(
        token: Token,
        unitSamples: Int,
        onProgress: (Int, Int, Boolean) -> Unit
    ): Boolean {
        val chars = token.text.uppercase()

        for ((cIdx, ch) in chars.withIndex()) {
            val pattern = MorseMap.MAP[ch] ?: continue

            for (si in pattern.indices) {
                onProgress(cIdx, si, true)
                val toneSamples = if (pattern[si] == '.') unitSamples else 3 * unitSamples
                if (!tone.writeSamples(toneSamples, true)) return false

                onProgress(cIdx, si, false)
                // Intra-element gap (1 unit) — omit after the last element
                if (si != pattern.lastIndex) {
                    if (!tone.writeSamples(unitSamples, false)) return false
                }
            }

            // Inter-letter gap (3 units) — omit after the last character so the
            // word gap isn't doubled (standard Morse: word gap replaces letter gap).
            if (cIdx != chars.lastIndex) {
                onProgress(cIdx, -1, false)
                if (!tone.writeSamples(3 * unitSamples, false)) return false
            }
        }

        onProgress(-1, -1, false)
        val gapSamples = if (token.isWord) 7 * unitSamples else 3 * unitSamples
        return tone.writeSamples(gapSamples, false)
    }
}
