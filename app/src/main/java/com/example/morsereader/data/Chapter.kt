package com.example.morsereader.data

import java.util.UUID

data class Chapter(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val wordCursor: Int = 0,
    val totalWords: Int = 0
) {
    val progress: Float get() = if (totalWords > 0) wordCursor.toFloat() / totalWords else 0f
    val isStarted: Boolean get() = wordCursor > 0
    val isComplete: Boolean get() = totalWords > 0 && wordCursor >= totalWords - 1
}
