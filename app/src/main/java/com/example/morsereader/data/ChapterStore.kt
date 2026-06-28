package com.example.morsereader.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistence for the chapter library.
 *
 * - chapters.json  — index: id, title, totalWords (rarely changes)
 * - chapter_{id}.txt — raw text per chapter
 * - SharedPreferences "chapter_progress" — wordCursor per id (updated every ~1 s during playback)
 *
 * Keeping progress in SharedPreferences avoids parsing the entire JSON index on every auto-save.
 */
object ChapterStore {

    private const val INDEX_FILE     = "chapters.json"
    private const val PREFS_PROGRESS = "chapter_progress"

    // ── Index ─────────────────────────────────────────────────────────────────

    fun loadIndex(ctx: Context): List<Chapter> {
        return try {
            val json = ctx.openFileInput(INDEX_FILE).bufferedReader().readText()
            val arr = JSONArray(json)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                Chapter(
                    id         = o.getString("id"),
                    title      = o.getString("title"),
                    totalWords = o.optInt("totalWords", 0)
                )
            }
        } catch (_: Exception) { emptyList() }
    }

    fun saveIndex(ctx: Context, chapters: List<Chapter>) {
        val arr = JSONArray()
        for (ch in chapters) {
            arr.put(JSONObject().apply {
                put("id", ch.id)
                put("title", ch.title)
                put("totalWords", ch.totalWords)
            })
        }
        ctx.openFileOutput(INDEX_FILE, Context.MODE_PRIVATE)
            .bufferedWriter().use { it.write(arr.toString()) }
    }

    // ── Progress ──────────────────────────────────────────────────────────────

    fun loadProgress(ctx: Context, id: String): Int =
        ctx.getSharedPreferences(PREFS_PROGRESS, Context.MODE_PRIVATE).getInt(id, 0)

    fun saveProgress(ctx: Context, id: String, cursor: Int, commit: Boolean = false) {
        val editor = ctx.getSharedPreferences(PREFS_PROGRESS, Context.MODE_PRIVATE)
            .edit().putInt(id, cursor)
        if (commit) editor.commit() else editor.apply()
    }

    fun deleteProgress(ctx: Context, id: String) {
        ctx.getSharedPreferences(PREFS_PROGRESS, Context.MODE_PRIVATE)
            .edit().remove(id).apply()
    }

    // ── Chapters (index + progress merged) ───────────────────────────────────

    fun loadChapters(ctx: Context): List<Chapter> {
        val index = loadIndex(ctx)
        val prefs = ctx.getSharedPreferences(PREFS_PROGRESS, Context.MODE_PRIVATE)
        return index.map { ch -> ch.copy(wordCursor = prefs.getInt(ch.id, 0)) }
    }

    // ── Text files ────────────────────────────────────────────────────────────

    fun loadText(ctx: Context, id: String): String = try {
        ctx.openFileInput("chapter_$id.txt").bufferedReader().readText()
    } catch (_: Exception) { "" }

    fun saveText(ctx: Context, id: String, text: String) {
        ctx.openFileOutput("chapter_$id.txt", Context.MODE_PRIVATE)
            .bufferedWriter().use { it.write(text) }
    }

    fun deleteText(ctx: Context, id: String) {
        ctx.deleteFile("chapter_$id.txt")
    }
}
