package com.example.morsereader.data

data class Token(
    val text: String,
    val start: Int, // start char index in original text
    val end: Int,   // end char index (exclusive)
    val isWord: Boolean
)