package com.example.morsereader.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.morsereader.data.Chapter
import com.example.morsereader.data.ChapterStore
import com.example.morsereader.data.Tokenizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LibraryViewModel(app: Application) : AndroidViewModel(app) {

    private val _chapters = MutableStateFlow<List<Chapter>>(emptyList())
    val chapters: StateFlow<List<Chapter>> = _chapters

    init { refresh() }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = ChapterStore.loadChapters(getApplication())
            withContext(Dispatchers.Main) { _chapters.value = list }
        }
    }

    fun addChapter(title: String, text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val totalWords = Tokenizer.wordIndices(Tokenizer.tokenize(text)).size
            val ch = Chapter(
                title      = title.ifBlank { "Chapter ${_chapters.value.size + 1}" },
                totalWords = totalWords
            )
            ChapterStore.saveText(getApplication(), ch.id, text)
            val updated = _chapters.value + ch
            ChapterStore.saveIndex(getApplication(), updated)
            withContext(Dispatchers.Main) { _chapters.value = updated }
        }
    }

    fun updateChapter(id: String, title: String, text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val totalWords = Tokenizer.wordIndices(Tokenizer.tokenize(text)).size
            ChapterStore.saveText(getApplication(), id, text)
            // Reset cursor when text is changed
            ChapterStore.saveProgress(getApplication(), id, 0)
            val updated = _chapters.value.map { ch ->
                if (ch.id == id) ch.copy(
                    title      = title.ifBlank { ch.title },
                    totalWords = totalWords,
                    wordCursor = 0
                ) else ch
            }
            ChapterStore.saveIndex(getApplication(), updated)
            withContext(Dispatchers.Main) { _chapters.value = updated }
        }
    }

    fun deleteChapter(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            ChapterStore.deleteText(getApplication(), id)
            ChapterStore.deleteProgress(getApplication(), id)
            val updated = _chapters.value.filter { it.id != id }
            ChapterStore.saveIndex(getApplication(), updated)
            withContext(Dispatchers.Main) { _chapters.value = updated }
        }
    }
}
