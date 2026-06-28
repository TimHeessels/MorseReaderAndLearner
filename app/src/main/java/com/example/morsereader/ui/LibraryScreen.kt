package com.example.morsereader.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.morsereader.data.Chapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

@Composable
fun LibraryScreen(
    vm: LibraryViewModel,
    onOpen: (chapterId: String) -> Unit
) {
    val chapters by vm.chapters.collectAsState()
    var editTarget by remember { mutableStateOf<Chapter?>(null) }  // null = add new
    var showEditor by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<Chapter?>(null) }

    Scaffold(
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(title = { Text("Morse Reader") })
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { editTarget = null; showEditor = true }) {
                Icon(Icons.Default.Add, contentDescription = "Add chapter")
            }
        }
    ) { padding ->
        if (chapters.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No chapters yet", style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.height(8.dp))
                    Text("Tap + to add your first chapter",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(items = chapters, key = { it.id }) { chapter ->
                    ChapterCard(
                        chapter  = chapter,
                        onClick  = { onOpen(chapter.id) },
                        onEdit   = { editTarget = chapter; showEditor = true },
                        onDelete = { deleteTarget = chapter }
                    )
                }
            }
        }
    }

    // ── Chapter editor sheet ───────────────────────────────────────────────────
    if (showEditor) {
        ChapterEditorSheet(
            initial  = editTarget,
            onSave   = { title, text ->
                val target = editTarget
                if (target == null) vm.addChapter(title, text)
                else               vm.updateChapter(target.id, title, text)
                showEditor = false
            },
            onDismiss = { showEditor = false }
        )
    }

    // ── Delete confirmation dialog ────────────────────────────────────────────
    deleteTarget?.let { ch ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete chapter?") },
            text  = { Text("\"${ch.title}\" will be permanently removed.") },
            confirmButton = {
                TextButton(onClick = { vm.deleteChapter(ch.id); deleteTarget = null }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }
}

// ── Chapter card ──────────────────────────────────────────────────────────────

@Composable
private fun ChapterCard(
    chapter: Chapter,
    onClick:  () -> Unit,
    onEdit:   () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {

            // Title row + action buttons
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text     = chapter.title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onEdit,   modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Edit,   contentDescription = "Edit",
                        tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete",
                        tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                }
            }

            Spacer(Modifier.height(10.dp))

            // Progress bar
            LinearProgressIndicator(
                progress    = { chapter.progress },
                modifier    = Modifier.fillMaxWidth().height(6.dp),
                trackColor  = MaterialTheme.colorScheme.surfaceVariant,
                color       = when {
                    chapter.isComplete -> MaterialTheme.colorScheme.tertiary
                    chapter.isStarted  -> MaterialTheme.colorScheme.primary
                    else               -> MaterialTheme.colorScheme.surfaceVariant
                }
            )

            Spacer(Modifier.height(6.dp))

            // Progress label
            val label = when {
                chapter.totalWords == 0  -> "Empty"
                chapter.isComplete       -> "Complete"
                chapter.isStarted        -> {
                    val pct = (chapter.progress * 100).toInt()
                    "Word ${chapter.wordCursor + 1} of ${chapter.totalWords} · $pct%"
                }
                else -> "Not started · ${chapter.totalWords} words"
            }
            Text(label, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline)
        }
    }
}

// ── Chapter editor bottom sheet ───────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChapterEditorSheet(
    initial:   Chapter?,
    onSave:    (title: String, text: String) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx     = LocalContext.current
    val scope   = rememberCoroutineScope()
    var title   by remember { mutableStateOf(initial?.title ?: "") }
    var text    by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(initial != null) }

    // Load existing text in the background when editing
    LaunchedEffect(initial?.id) {
        if (initial != null) {
            val loaded = withContext(Dispatchers.IO) {
                com.example.morsereader.data.ChapterStore.loadText(ctx, initial.id)
            }
            text    = loaded
            loading = false
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                ctx.contentResolver.openInputStream(uri)
                    ?.let { BufferedReader(InputStreamReader(it)).readText() } ?: ""
            }
            if (title.isBlank()) {
                // Use filename as title
                val name = uri.lastPathSegment?.substringAfterLast('/')?.removeSuffix(".txt") ?: ""
                if (name.isNotBlank()) title = name
            }
            text = loaded
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
        ) {
            Text(
                text  = if (initial == null) "Add chapter" else "Edit chapter",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(Modifier.height(16.dp))

            OutlinedTextField(
                value         = title,
                onValueChange = { title = it },
                label         = { Text("Title") },
                singleLine    = true,
                modifier      = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(12.dp))

            if (loading) {
                Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                OutlinedTextField(
                    value         = text,
                    onValueChange = { text = it },
                    label         = { Text("Text") },
                    placeholder   = { Text("Paste text here, or load a file…") },
                    modifier      = Modifier.fillMaxWidth().height(180.dp)
                )
            }

            Spacer(Modifier.height(8.dp))

            OutlinedButton(
                onClick  = { filePicker.launch(arrayOf("text/plain")) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Load from .txt file") }

            Spacer(Modifier.height(16.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text("Cancel")
                }
                Button(
                    onClick  = { if (text.isNotBlank()) onSave(title, text) },
                    enabled  = text.isNotBlank() && !loading,
                    modifier = Modifier.weight(1f)
                ) { Text("Save") }
            }
        }
    }
}
