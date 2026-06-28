package com.example.morsereader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.morsereader.audio.WaveShape
import com.example.morsereader.data.Token
import com.example.morsereader.morse.MorseMap
import com.example.morsereader.playback.MorseViewState
import com.example.morsereader.playback.PlaybackRepository
import com.example.morsereader.playback.ViewMode

// ── Paragraph model ───────────────────────────────────────────────────────────

private data class ParagraphSpan(
    val tokenIdx: Int,
    val text: String,
    val prefix: String
)

private data class Paragraph(
    val firstTokenIdx: Int,
    val lastTokenIdx: Int,
    val spans: List<ParagraphSpan>
)

private fun buildParagraphs(
    tokens: List<com.example.morsereader.data.Token>,
    fullText: String
): List<Paragraph> {
    if (tokens.isEmpty()) return emptyList()
    val result = mutableListOf<Paragraph>()
    val spans  = mutableListOf<ParagraphSpan>()
    var prevEnd = 0

    fun flush(lastIdx: Int) {
        if (spans.isNotEmpty()) {
            result.add(Paragraph(spans.first().tokenIdx, lastIdx, spans.toList()))
            spans.clear()
        }
    }

    for ((idx, token) in tokens.withIndex()) {
        val gap = if (prevEnd < token.start) fullText.substring(prevEnd, token.start) else ""
        if (spans.isNotEmpty() && '\n' in gap) flush(idx - 1)
        val prefix = if (spans.isEmpty()) "" else gap.replace('\n', ' ')
        spans.add(ParagraphSpan(idx, token.text, prefix))
        prevEnd = token.end
    }
    flush(tokens.lastIndex)
    return result
}

// ── Screen ────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MorseScreen(
    vm: MorseViewModel,
    chapterTitle: String,
    onBack: () -> Unit
) {
    val text        by PlaybackRepository.text.collectAsState()
    val tokens      by PlaybackRepository.tokens.collectAsState()
    val state       by PlaybackRepository.state.collectAsState()
    val morseState  by PlaybackRepository.morseViewState.collectAsState()
    val wordCursor  by PlaybackRepository.wordCursor.collectAsState()
    val wordIndices by PlaybackRepository.wordIndices.collectAsState()
    val activeIdx    = state.activeTokenIndex
    val viewMode     = state.viewMode
    val learnPhase  by vm.learnPhase.collectAsState()
    val totalWords   = wordIndices.size

    var waveMenuExpanded by remember { mutableStateOf(false) }

    val paragraphs = remember(tokens, text) { buildParagraphs(tokens, text) }

    val activeParagraphIdx = remember(activeIdx, paragraphs) {
        if (activeIdx == null) -1
        else paragraphs.indexOfFirst { activeIdx in it.firstTokenIdx..it.lastTokenIdx }
    }

    val listState = rememberLazyListState()

    LaunchedEffect(activeParagraphIdx) {
        if (activeParagraphIdx < 0 || viewMode != ViewMode.TEXT) return@LaunchedEffect
        val visible = listState.layoutInfo.visibleItemsInfo.map { it.index }
        if (activeParagraphIdx !in visible) listState.animateScrollToItem(activeParagraphIdx)
    }

    val highlightColor = MaterialTheme.colorScheme.secondaryContainer

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text     = chapterTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {

            // ── Playback controls ──────────────────────────────────────────────
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {

                // Standard prev/play/next — hidden in learn mode
                if (viewMode != ViewMode.LEARN) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(onClick = { vm.prevWord() }, modifier = Modifier.weight(1f)) {
                            Text("⏮")
                        }
                        Button(
                            onClick  = { vm.playPause() },
                            modifier = Modifier.weight(2f),
                            colors   = ButtonDefaults.buttonColors(
                                containerColor = if (state.isPlaying) MaterialTheme.colorScheme.error
                                                 else MaterialTheme.colorScheme.primary
                            )
                        ) { Text(if (state.isPlaying) "⏸  Pause" else "▶  Play") }
                        OutlinedButton(onClick = { vm.nextWord() }, modifier = Modifier.weight(1f)) {
                            Text("⏭")
                        }
                    }
                }

                // Chapter progress
                if (totalWords > 0) {
                    val progress = (wordCursor + 1).toFloat() / totalWords
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "Word ${wordCursor + 1} of $totalWords",
                            style    = MaterialTheme.typography.labelSmall,
                            color    = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.width(96.dp)
                        )
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // WPM slider
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("WPM: ${state.wpm}", style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.width(68.dp))
                    Slider(
                        value         = state.wpm.toFloat(),
                        onValueChange = { vm.setWpm(it.toInt().coerceIn(5, 60)) },
                        valueRange    = 5f..60f,
                        modifier      = Modifier.weight(1f)
                    )
                }

                // Wave shape + view mode on one row
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Wave shape dropdown
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Tone:", style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.width(44.dp))
                        Box {
                            OutlinedButton(
                                onClick        = { waveMenuExpanded = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text(state.waveShape.label) }
                            DropdownMenu(
                                expanded         = waveMenuExpanded,
                                onDismissRequest = { waveMenuExpanded = false }
                            ) {
                                WaveShape.entries.forEach { shape ->
                                    DropdownMenuItem(
                                        text    = { Text(shape.label) },
                                        onClick = { vm.setWaveShape(shape); waveMenuExpanded = false }
                                    )
                                }
                            }
                        }
                    }

                    // View mode segmented buttons
                    SingleChoiceSegmentedButtonRow {
                        SegmentedButton(
                            shape    = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                            onClick  = { vm.setViewMode(ViewMode.TEXT) },
                            selected = viewMode == ViewMode.TEXT
                        ) { Text("Text") }
                        SegmentedButton(
                            shape    = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                            onClick  = { vm.setViewMode(ViewMode.MORSE) },
                            selected = viewMode == ViewMode.MORSE
                        ) { Text("Morse") }
                        SegmentedButton(
                            shape    = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                            onClick  = { vm.setViewMode(ViewMode.LEARN) },
                            selected = viewMode == ViewMode.LEARN
                        ) { Text("Learn") }
                    }
                }
            }

            HorizontalDivider()

            // ── Content ────────────────────────────────────────────────────────
            when (viewMode) {
                ViewMode.TEXT -> {
                    LazyColumn(
                        state           = listState,
                        modifier        = Modifier.fillMaxSize(),
                        contentPadding  = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        items(count = paragraphs.size, key = { it }) { pIdx ->
                            ParagraphItem(
                                paragraph      = paragraphs[pIdx],
                                activeIdx      = activeIdx,
                                highlightColor = highlightColor,
                                onTokenClick   = { vm.jumpToToken(it) }
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                }
                ViewMode.MORSE -> {
                    MorseView(
                        tokens     = tokens,
                        activeIdx  = activeIdx,
                        morseState = morseState,
                        modifier   = Modifier.fillMaxSize()
                    )
                }
                ViewMode.LEARN -> {
                    LearnView(
                        tokens               = tokens,
                        activeIdx            = activeIdx,
                        morseState           = morseState,
                        learnPhase           = learnPhase,
                        wordCursor           = wordCursor,
                        totalWords           = totalWords,
                        wordIndices          = wordIndices,
                        onStart              = { vm.startLearnWord() },
                        onStartFromBeginning = { vm.startLearnFromBeginning() },
                        onReplay             = { vm.startLearnWord() },
                        onCheck              = { vm.checkLearnAnswer(it) },
                        onReveal             = { vm.revealLearnAnswer() },
                        onNext               = { vm.nextLearnWord() },
                        modifier             = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

// ── Learn view ────────────────────────────────────────────────────────────────

@Composable
private fun LearnContextText(
    tokens: List<Token>,
    wordIndices: IntArray,
    wordCursor: Int,
    modifier: Modifier = Modifier
) {
    if (wordIndices.isEmpty() || wordCursor !in wordIndices.indices) return
    val primaryColor   = MaterialTheme.colorScheme.primary
    val outlineColor   = MaterialTheme.colorScheme.outline
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface

    val windowSize = 12
    val start      = maxOf(0, wordCursor - windowSize)
    val hasMore    = start > 0

    val annotated = buildAnnotatedString {
        if (hasMore) {
            pushStyle(SpanStyle(color = outlineColor)); append("…"); pop()
        }
        for (i in start until wordCursor) {
            if (i > start || hasMore) append(" ")
            append(tokens.getOrNull(wordIndices[i])?.text ?: "")
        }
        if (wordCursor > start || hasMore) append(" ")
        pushStyle(SpanStyle(color = primaryColor, fontWeight = FontWeight.Bold))
        append("____")
        pop()
    }
    Text(text = annotated, style = MaterialTheme.typography.bodyLarge.copy(color = onSurfaceColor),
        modifier = modifier)
}

@Composable
private fun LearnView(
    tokens: List<Token>,
    activeIdx: Int?,
    morseState: MorseViewState,
    learnPhase: LearnPhase,
    wordCursor: Int,
    totalWords: Int,
    wordIndices: IntArray,
    onStart: () -> Unit,
    onStartFromBeginning: () -> Unit,
    onReplay: () -> Unit,
    onCheck: (String) -> Unit,
    onReveal: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Derive the current word's Morse pattern for the active character (element row only)
    val activeToken = if (activeIdx != null && activeIdx in tokens.indices) tokens[activeIdx] else null
    val word = activeToken?.text?.uppercase() ?: ""
    val activeCharPattern: String? = remember(word, morseState.charIdx) {
        if (morseState.charIdx in word.indices) MorseMap.MAP[word[morseState.charIdx]] else null
    }
    val elementListState = rememberLazyListState()
    LaunchedEffect(morseState.elemIdx) {
        if (morseState.elemIdx >= 0) elementListState.animateScrollToItem(morseState.elemIdx)
    }

    var inputText by remember(learnPhase) { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(learnPhase) {
        if (learnPhase == LearnPhase.AWAITING_INPUT) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    Column(
        modifier = modifier.padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top
    ) {
        if (learnPhase != LearnPhase.IDLE && learnPhase != LearnPhase.COMPLETE) {
            LearnContextText(tokens, wordIndices, wordCursor, Modifier.fillMaxWidth())
            Spacer(Modifier.height(24.dp))
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
        when (learnPhase) {

            LearnPhase.IDLE -> {
                Text(
                    "Listen to the Morse code and type the word you hear.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline
                )
                Spacer(Modifier.height(28.dp))
                Button(
                    onClick  = onStart,
                    modifier = Modifier.fillMaxWidth(0.78f)
                ) {
                    Text("▶  Start from word ${wordCursor + 1}")
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick  = onStartFromBeginning,
                    modifier = Modifier.fillMaxWidth(0.78f)
                ) {
                    Text("Start from the beginning")
                }
            }

            LearnPhase.PLAYING -> {
                Text(
                    "Listening…",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.outline
                )
                Spacer(Modifier.height(24.dp))
                // Element row — shows which dit/dah is active without revealing letters
                if (activeCharPattern != null) {
                    LazyRow(
                        state = elementListState,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        items(count = activeCharPattern.length, key = { it }) { si ->
                            val isDit    = activeCharPattern[si] == '.'
                            val isActive = si == morseState.elemIdx
                            val color    = if (isActive) MaterialTheme.colorScheme.tertiary
                                           else MaterialTheme.colorScheme.outline
                            if (isDit) {
                                Box(Modifier.size(if (isActive) 28.dp else 20.dp)
                                    .background(color, CircleShape))
                            } else {
                                Box(Modifier
                                    .height(if (isActive) 20.dp else 14.dp)
                                    .width(if (isActive) 64.dp else 52.dp)
                                    .background(color, RoundedCornerShape(50)))
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.height(28.dp))
                }
                Spacer(Modifier.height(24.dp))
                OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth(0.6f)) {
                    Text("⟳  Replay")
                }
            }

            LearnPhase.AWAITING_INPUT -> {
                OutlinedButton(onClick = onReplay, modifier = Modifier.fillMaxWidth(0.6f)) {
                    Text("⟳  Replay")
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    "What word did you hear?",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value          = inputText,
                        onValueChange  = { inputText = it },
                        singleLine     = true,
                        placeholder    = { Text("Type your answer…") },
                        keyboardOptions   = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions   = KeyboardActions(onDone = { onCheck(inputText) }),
                        modifier       = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester)
                    )
                    Button(onClick = { onCheck(inputText) }) {
                        Text("Check")
                    }
                }
            }

            LearnPhase.CORRECT -> {
                Text(
                    "✓  Correct!",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(24.dp))
                Button(onClick = onNext, modifier = Modifier.fillMaxWidth(0.6f)) {
                    Text("Next Word  →")
                }
            }

            LearnPhase.WRONG -> {
                Text(
                    "✗  Incorrect",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(24.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                ) {
                    OutlinedButton(onClick = onReplay) { Text("⟳  Try again") }
                    Button(onClick = onReveal)         { Text("Show answer") }
                }
            }

            LearnPhase.REVEALED -> {
                val words  = PlaybackRepository.wordIndices.value
                val cursor = PlaybackRepository.wordCursor.value
                val tkns   = PlaybackRepository.tokens.value
                val target = if (words.isNotEmpty() && cursor in words.indices)
                    tkns.getOrNull(words[cursor])?.text ?: "" else ""
                Text(
                    "\"${target.uppercase()}\"",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(24.dp))
                Button(onClick = onNext, modifier = Modifier.fillMaxWidth(0.6f)) {
                    Text("Continue  →")
                }
            }

            LearnPhase.COMPLETE -> {
                Text(
                    "Chapter complete!",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        } // Column
        } // Box
    }
}

// ── Lookahead helpers ─────────────────────────────────────────────────────────

private data class LookaheadChar(val letter: Char, val pattern: String)

private fun computeLookahead(
    tokens: List<Token>,
    activeIdx: Int?,
    charIdx: Int,
    count: Int = 4
): List<LookaheadChar> {
    if (activeIdx == null || activeIdx !in tokens.indices) return emptyList()
    val result = mutableListOf<LookaheadChar>()
    var ti = if (charIdx < 0) activeIdx + 1 else activeIdx
    var ci = if (charIdx < 0) 0 else charIdx + 1
    while (result.size < count && ti in tokens.indices) {
        val word = tokens[ti].text.uppercase()
        while (ci < word.length && result.size < count) {
            MorseMap.MAP[word[ci]]?.let { pat -> result.add(LookaheadChar(word[ci], pat)) }
            ci++
        }
        ti++; ci = 0
    }
    return result
}

// ── Morse view ────────────────────────────────────────────────────────────────

@Composable
private fun MorseView(
    tokens: List<com.example.morsereader.data.Token>,
    activeIdx: Int?,
    morseState: MorseViewState,
    modifier: Modifier = Modifier
) {
    val activeToken = if (activeIdx != null && activeIdx in tokens.indices) tokens[activeIdx] else null
    val word = activeToken?.text?.uppercase() ?: ""

    val activeCharPattern: String? = remember(word, morseState.charIdx) {
        if (morseState.charIdx in word.indices) MorseMap.MAP[word[morseState.charIdx]] else null
    }

    val letterListState  = rememberLazyListState()
    val elementListState = rememberLazyListState()

    LaunchedEffect(morseState.charIdx) {
        if (morseState.charIdx >= 0) letterListState.animateScrollToItem(morseState.charIdx)
    }
    LaunchedEffect(morseState.elemIdx) {
        if (morseState.elemIdx >= 0) elementListState.animateScrollToItem(morseState.elemIdx)
    }

    val lookahead = remember(tokens, activeIdx, morseState.charIdx) {
        computeLookahead(tokens, activeIdx, morseState.charIdx)
    }

    Column(
        modifier = modifier.padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {

        if (word.isNotEmpty()) {

            // Letter row
            LazyRow(
                state                = letterListState,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding       = PaddingValues(horizontal = 8.dp)
            ) {
                items(count = word.length, key = { it }) { idx ->
                    val isActive = idx == morseState.charIdx
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .background(
                                color = if (isActive) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(8.dp)
                            )
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text       = word[idx].toString(),
                            fontSize   = 30.sp,
                            fontWeight = FontWeight.Bold,
                            color      = if (isActive) MaterialTheme.colorScheme.onPrimary
                                         else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(Modifier.height(28.dp))

            // Element row
            val pattern = activeCharPattern
            if (pattern != null) {
                LazyRow(
                    state                = elementListState,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding       = PaddingValues(horizontal = 8.dp)
                ) {
                    items(count = pattern.length, key = { it }) { si ->
                        val isDit     = pattern[si] == '.'
                        val isActive  = si == morseState.elemIdx
                        val elemColor = if (isActive) MaterialTheme.colorScheme.tertiary
                                        else MaterialTheme.colorScheme.outline
                        if (isDit) {
                            Box(Modifier.size(if (isActive) 28.dp else 20.dp)
                                .background(elemColor, CircleShape))
                        } else {
                            Box(Modifier
                                .height(if (isActive) 20.dp else 14.dp)
                                .width(if (isActive) 64.dp else 52.dp)
                                .background(elemColor, RoundedCornerShape(50)))
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(28.dp))
            }

            if (lookahead.isNotEmpty()) {
                Spacer(Modifier.height(28.dp))
                LookaheadRow(lookahead)
            }

        } else {
            Text(
                text  = "No text loaded",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

// ── Lookahead row ─────────────────────────────────────────────────────────────

@Composable
private fun LookaheadRow(items: List<LookaheadChar>) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("upcoming", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline, letterSpacing = 1.sp)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Top) {
            items.forEachIndexed { idx, item ->
                val opacity = (1f - idx * 0.22f).coerceAtLeast(0.15f)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.alpha(opacity)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(item.letter.toString(), fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        for (sym in item.pattern) {
                            if (sym == '.') {
                                Box(Modifier.size(10.dp)
                                    .background(MaterialTheme.colorScheme.secondary, CircleShape))
                            } else {
                                Box(Modifier.height(8.dp).width(26.dp)
                                    .background(MaterialTheme.colorScheme.secondary, RoundedCornerShape(50)))
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── Text paragraph item ───────────────────────────────────────────────────────

@Composable
private fun ParagraphItem(
    paragraph: Paragraph,
    activeIdx: Int?,
    highlightColor: Color,
    onTokenClick: (Int) -> Unit
) {
    val isThisActive = activeIdx != null && activeIdx in paragraph.firstTokenIdx..paragraph.lastTokenIdx
    val annotated = remember(paragraph, if (isThisActive) activeIdx else null) {
        buildAnnotatedString {
            for (span in paragraph.spans) {
                if (span.prefix.isNotEmpty()) append(span.prefix)
                pushStringAnnotation(tag = "T", annotation = span.tokenIdx.toString())
                if (span.tokenIdx == activeIdx) {
                    pushStyle(SpanStyle(background = highlightColor, fontWeight = FontWeight.Bold))
                    append(span.text)
                    pop()
                } else {
                    append(span.text)
                }
                pop()
            }
        }
    }

    ClickableText(
        text  = annotated,
        style = MaterialTheme.typography.bodyLarge.copy(
            color      = MaterialTheme.colorScheme.onBackground,
            fontSize   = 17.sp,
            lineHeight = 26.sp
        ),
        onClick = { offset ->
            annotated.getStringAnnotations("T", offset, offset)
                .firstOrNull()?.let { onTokenClick(it.item.toInt()) }
        }
    )
}
