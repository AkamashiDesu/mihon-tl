package eu.kanade.presentation.novel

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import eu.kanade.presentation.reader.FeedbackChoice
import eu.kanade.presentation.reader.InkFold
import eu.kanade.presentation.reader.Note
import eu.kanade.presentation.reader.TranslationDialog
import eu.kanade.presentation.reader.TranslationQueueCard
import eu.kanade.presentation.reader.engineLabel
import eu.kanade.presentation.reader.failureLabel
import eu.kanade.presentation.reader.inkTap
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.novel.Novel
import eu.kanade.tachiyomi.ui.novel.NovelReader
import eu.kanade.tachiyomi.ui.novel.NovelSpeechService
import eu.kanade.tachiyomi.ui.novel.ReadingMode
import eu.kanade.tachiyomi.ui.novel.SpeechOptions
import kotlinx.serialization.json.Json
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.KeyboardArrowLeft
import mihon.icons.materialsymbols.rounded.KeyboardArrowRight
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import androidx.compose.ui.res.stringResource as androidString

@Composable
internal fun NovelScreen(reader: NovelReader, speech: NovelSpeechService?, finish: () -> Unit) {
    val book = reader.book
    fun back() {
        if (reader.loading) return
        if (book == null) {
            finish()
        } else {
            speech?.stop()
            reader.close()
        }
    }
    BackHandler(enabled = book != null) { back() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            if (reader.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (book == null) {
                Books(reader, ::back)
            } else {
                key(book.id, reader.section) {
                    Chapter(reader, book, speech, ::back)
                }
            }
        }
    }
    val speechError = speech?.problem
    if (reader.fileError || speechError != null) {
        fun dismiss() {
            reader.fileError = false
            speech?.problem = null
        }
        AlertDialog(
            onDismissRequest = ::dismiss,
            text = {
                val msg = speechError?.let { androidString(it) } ?: stringResource(MR.strings.novel_import_error)
                Text(msg)
            },
            confirmButton = {
                TextButton(onClick = ::dismiss) { Text(stringResource(MR.strings.action_close)) }
            },
        )
    }
}

@Composable
private fun Header(title: String, back: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = back) {
            Icon(MaterialSymbols.AutoMirroredRounded.ArrowBack, stringResource(MR.strings.action_bar_up_description))
        }
        Text(
            title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

@Composable
private fun Books(reader: NovelReader, back: () -> Unit) {
    var selecting by remember { mutableStateOf(false) }
    val batch by reader.queue.jobs.batch.collectAsState()
    if (selecting) NovelQueuePicker(reader) { selecting = false }
    var remove by remember { mutableStateOf<Novel?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) reader.importBook(it)
    }
    fun choose() {
        picker.launch(arrayOf("application/epub+zip", "text/plain", "application/octet-stream"))
    }
    Header(stringResource(MR.strings.novels), back) {
        if (reader.books.isNotEmpty()) {
            TextButton(onClick = { selecting = true }, enabled = !reader.loading) {
                Text(stringResource(MR.strings.action_translate))
            }
            FilledTonalButton(onClick = ::choose, enabled = !reader.loading) {
                Text(stringResource(MR.strings.novel_import))
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        if (it != null) reader.transfer(it, export = true)
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) reader.transfer(it, export = false)
    }
    InkFold(stringResource(MR.strings.ink_archive)) {
        Row {
            TextButton(onClick = { export.launch("InkLingo.ink") }, enabled = !reader.loading) {
                Text(stringResource(MR.strings.archive_export))
            }
            TextButton(onClick = { restore.launch(arrayOf("*/*")) }, enabled = !reader.loading) {
                Text(stringResource(MR.strings.archive_restore))
            }
        }
        Text(stringResource(MR.strings.archive_hint), style = MaterialTheme.typography.bodySmall)
    }
    if (reader.archiveCount >= 0) {
        Text(stringResource(MR.strings.archive_count, reader.archiveCount, reader.archiveSkipped))
    }
    if (reader.books.isEmpty() && !reader.loading) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            Icon(painterResource(R.drawable.ic_mihon), null, Modifier.size(72.dp), MaterialTheme.colorScheme.primary)
            Text(stringResource(MR.strings.novel_empty), style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(MR.strings.novel_import_hint),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Button(onClick = ::choose) { Text(stringResource(MR.strings.novel_import)) }
        }
    }
    LazyColumn {
        if (batch.pending.isNotEmpty()) {
            item { TranslationQueueCard(showStorage = false, novel = true) }
        }
        items(reader.books, key = { it.id }) { book ->
            Row(
                modifier = Modifier.fillMaxWidth().clickable(enabled = !reader.loading) { reader.open(book) }
                    .padding(vertical = 16.dp, horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(
                        book.title.take(1).uppercase(),
                        Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
                        style = MaterialTheme.typography.headlineMedium,
                        fontFamily = FontFamily.Serif,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 3)
                    if (book.author.isNotBlank()) Note(book.author)
                    val current = reader.location(book)
                    Note(stringResource(MR.strings.novel_section_count, current + 1, book.sections.size))
                }
                IconButton(
                    onClick = { remove = book },
                    enabled = !reader.loading && batch.pending.none { it.bookId == book.id },
                ) {
                    Icon(MaterialSymbols.Rounded.Delete, stringResource(MR.strings.action_remove))
                }
            }
            HorizontalDivider()
        }
    }
    remove?.let { book ->
        AlertDialog(
            onDismissRequest = { remove = null },
            text = { Text(stringResource(MR.strings.novel_remove, book.title)) },
            confirmButton = {
                TextButton(onClick = {
                    reader.remove(book)
                    remove = null
                }) { Text(stringResource(MR.strings.action_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { remove = null }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
}

private enum class Tool { CONTENTS, STYLE, GLOSSARY, TRANSLATE, SECTIONS, SPEECH }

@Composable
private fun Chapter(reader: NovelReader, book: Novel, speech: NovelSpeechService?, back: () -> Unit) {
    val tap = inkTap()
    var tool by remember { mutableStateOf<Tool?>(null) }
    val list = rememberLazyListState(reader.current)
    val prefs = reader.preferences
    var style by remember { mutableStateOf(ReadingStyle.load(prefs)) }
    val paper = when (style.paper) {
        1 -> Color(0xFFF7EBCF)
        2 -> Color(0xFF14171E)
        else -> MaterialTheme.colorScheme.surface
    }
    val ink = when (style.paper) {
        1 -> Color(0xFF412E20)
        2 -> Color(0xFFE4E3E0)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val speaking = speech?.line?.takeUnless { speech.previewing }
    LaunchedEffect(list) { snapshotFlow { list.firstVisibleItemIndex }.collect(reader::move) }
    LaunchedEffect(speaking) {
        if (speaking != null && speaking in reader.lines.indices) list.animateScrollToItem(speaking)
    }
    fun navigate(index: Int) {
        speech?.stop()
        reader.go(index)
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Header(book.title, back) {
            TextButton(
                onClick = { tool = Tool.GLOSSARY },
                enabled = !reader.loading && speaking == null,
            ) { Text(stringResource(MR.strings.novel_glossary)) }
            TextButton(onClick = { tool = Tool.STYLE }) { Text(stringResource(MR.strings.novel_style)) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { navigate(reader.section - 1) }, enabled = reader.section > 0 && !reader.loading) {
                Icon(MaterialSymbols.Rounded.KeyboardArrowLeft, stringResource(MR.strings.action_previous_chapter))
            }
            Column(
                Modifier.weight(1f).clickable { tool = Tool.CONTENTS }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(MR.strings.novel_section_count, reader.section + 1, book.sections.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(book.sections[reader.section], maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(
                onClick = { navigate(reader.section + 1) },
                enabled = reader.section < book.sections.lastIndex && !reader.loading,
            ) {
                Icon(MaterialSymbols.Rounded.KeyboardArrowRight, stringResource(MR.strings.action_next_chapter))
            }
        }
        val jobs = reader.queue.jobs
        val batch by jobs.batch.collectAsState()
        if (batch.pending.isNotEmpty()) {
            val progress by jobs.progress.collectAsState()
            val label = if (batch.paused == null) MR.strings.novel_queue else MR.strings.translation_queue_attention
            Text(
                stringResource(MR.strings.translation_queue_status, stringResource(label), batch.percent(progress)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { tool = Tool.TRANSLATE }.padding(6.dp),
            )
        }
        if (reader.translated.isNotEmpty() || reader.active || reader.problem != null) {
            TranslationControls(reader)
        }
        Surface(modifier = Modifier.fillMaxWidth().weight(1f), color = paper, contentColor = ink) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LazyColumn(
                    state = list,
                    modifier = Modifier.widthIn(max = 740.dp).fillMaxWidth(),
                ) {
                    itemsIndexed(reader.lines) { index, original ->
                        val translation = reader.translated[index]
                        val highlight = if (index == speaking) ink.copy(alpha = 0.13f) else Color.Transparent
                        fun listen(translated: Boolean, offset: Int) {
                            if (speech == null || reader.loading) return
                            val saved = Json.decodeFromString<SpeechOptions>(prefs.getString("speech", null) ?: "{}")
                            val voice = reader.voices.state.value.installed.find { it.name == saved.neural }
                            val locale = if (translated) reader.target else reader.language
                            speech.start(
                                reader.lines,
                                index,
                                locale,
                                saved.copy(translated = translated),
                                voice,
                                offset,
                                reader::nextForSpeech,
                            ) { reader.translated[it] }
                        }
                        SelectionContainer {
                            Column(
                                Modifier.fillMaxWidth().background(highlight)
                                    .padding(horizontal = 22.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val font = remember(style, reader.embedded) {
                                    reader.embedded?.takeIf { style.embedded }?.let { FontFamily(it) }
                                        ?: if (style.serif) FontFamily.Serif else FontFamily.SansSerif
                                }
                                if (reader.mode != ReadingMode.TRANSLATED || translation == null) {
                                    val dim = reader.mode == ReadingMode.PARALLEL && translation != null
                                    val layout = remember(original) { mutableStateOf<TextLayoutResult?>(null) }
                                    Text(
                                        original,
                                        onTextLayout = { layout.value = it },
                                        modifier = Modifier.wordTap(layout) { listen(false, it) },
                                        color = if (dim) ink.copy(alpha = 0.68f) else ink,
                                        fontFamily = font,
                                        fontSize = style.size.sp,
                                        lineHeight = (style.size * style.spacing).sp,
                                    )
                                }
                                if (reader.mode != ReadingMode.ORIGINAL && translation != null) {
                                    val layout = remember(translation) { mutableStateOf<TextLayoutResult?>(null) }
                                    Text(
                                        translation,
                                        onTextLayout = { layout.value = it },
                                        modifier = Modifier.wordTap(layout) { listen(true, it) },
                                        color = ink,
                                        fontFamily = font,
                                        fontSize = style.size.sp,
                                        lineHeight = (style.size * style.spacing).sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (speech != null && speaking != null) {
            PlaybackBar(speech, reader)
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = { tool = Tool.TRANSLATE },
                    modifier = Modifier.weight(1f),
                    enabled = !reader.loading,
                ) { Text(stringResource(MR.strings.action_translate)) }
                Button(
                    onClick = {
                        tap()
                        tool = Tool.SPEECH
                    },
                    modifier = Modifier.weight(1f),
                    enabled = speech != null && !reader.loading,
                ) { Text(stringResource(MR.strings.novel_listen)) }
            }
        }
    }
    when (tool) {
        Tool.CONTENTS -> Dialog(onDismissRequest = { tool = null }) {
            Surface(shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(MR.strings.novel_contents), style = MaterialTheme.typography.titleLarge)
                    LazyColumn(Modifier.heightIn(max = 460.dp), state = rememberLazyListState(reader.section)) {
                        itemsIndexed(book.sections) { index, title ->
                            Text(
                                "${index + 1}   $title",
                                modifier = Modifier.fillMaxWidth().clickable {
                                    tool = null
                                    if (index != reader.section) navigate(index)
                                }.padding(vertical = 14.dp),
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (index == reader.section) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
        Tool.GLOSSARY -> NovelGlossaryDialog(reader) { tool = null }
        Tool.STYLE -> ReadingStyleDialog(style, { tool = null }) {
            style = it
            it.save(prefs)
        }
        Tool.TRANSLATE -> TranslationDialog(
            onStart = {
                tool = null
                reader.translate(it)
            },
            onDismiss = { tool = null },
            novel = true,
            onSelectSections = { tool = Tool.SECTIONS },
        )
        Tool.SECTIONS -> NovelQueuePicker(reader, book) { tool = null }
        Tool.SPEECH -> if (speech != null) SpeechDialog(reader, speech) { tool = null }
        null -> Unit
    }
}

@Composable
private fun TranslationControls(reader: NovelReader) {
    val done = reader.translated.size
    val total = reader.lines.size
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
        Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
            val labels = listOf(MR.strings.translation_original, MR.strings.translation_result, MR.strings.novel_both)
            ReadingMode.entries.forEachIndexed { index, mode ->
                TextButton(onClick = { reader.mode = mode }, enabled = reader.mode != mode) {
                    Text(stringResource(labels[index]))
                }
            }
        }
        if (reader.active || reader.problem != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Note(stringResource(MR.strings.novel_translated, done, total))
                    if (reader.problem != null) Note(stringResource(reader.problem.failureLabel))
                    if (reader.busy && done == 0) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(
                            progress = { done.toFloat() / total },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (reader.problem != null) {
                    TextButton(onClick = reader::retry) { Text(stringResource(MR.strings.action_retry)) }
                }
                TextButton(onClick = reader::stop) { Text(stringResource(MR.strings.novel_stop)) }
            }
        }
        reader.fallback?.let {
            Note(stringResource(MR.strings.translation_fallback_used, stringResource(it.engineLabel)))
        }
    }
}
