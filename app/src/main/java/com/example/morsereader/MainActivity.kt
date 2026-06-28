package com.example.morsereader

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.morsereader.ui.LibraryScreen
import com.example.morsereader.ui.LibraryViewModel
import com.example.morsereader.ui.MorseScreen
import com.example.morsereader.ui.MorseViewModel
import com.example.morsereader.ui.theme.MorseReaderTheme

private sealed class AppScreen {
    object Library : AppScreen()
    data class Player(val chapterId: String, val chapterTitle: String) : AppScreen()
}

class MainActivity : ComponentActivity() {

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* ignore result */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            MorseReaderTheme {
                val libraryVm: LibraryViewModel = viewModel()
                val morseVm:   MorseViewModel   = viewModel()

                var screen by remember { mutableStateOf<AppScreen>(AppScreen.Library) }

                when (val s = screen) {
                    is AppScreen.Library -> {
                        LibraryScreen(
                            vm     = libraryVm,
                            onOpen = { id ->
                                val title = libraryVm.chapters.value
                                    .find { it.id == id }?.title ?: ""
                                morseVm.loadChapter(id)
                                screen = AppScreen.Player(id, title)
                            }
                        )
                    }
                    is AppScreen.Player -> {
                        MorseScreen(
                            vm           = morseVm,
                            chapterTitle = s.chapterTitle,
                            onBack       = {
                                libraryVm.refresh()   // picks up updated cursor from SharedPreferences
                                screen = AppScreen.Library
                            }
                        )
                    }
                }
            }
        }
    }
}
