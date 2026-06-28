package com.example.morsereader.data

object Tokenizer {
    // Words or single punctuation symbols (no whitespace tokens).
    private val tokenRegex = Regex("""\p{L}+[\p{L}\p{Mn}\p{Nd}_']*|\p{Nd}+|[^\s]""")

    fun tokenize(fullText: String): List<Token> {
        val out = ArrayList<Token>(fullText.length / 5)
        for (m in tokenRegex.findAll(fullText)) {
            val t = m.value
            val isWord = t.any { it.isLetterOrDigit() } // simple heuristic
            out.add(Token(t, m.range.first, m.range.last + 1, isWord))
        }
        return out
    }

    fun wordIndices(tokens: List<Token>): IntArray =
        tokens.withIndex().filter { it.value.isWord }.map { it.index }.toIntArray()
}