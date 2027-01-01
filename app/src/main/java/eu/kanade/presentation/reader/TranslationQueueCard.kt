package eu.kanade.presentation.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import eu.kanade.tachiyomi.ui.reader.translation.BatchChapter
import eu.kanade.tachiyomi.ui.reader.translation.BatchPause
import eu.kanade.tachiyomi.ui.reader.translation.chaptersForBatch
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun BulkTranslationDialog(
    manga: List<Manga>,
    selection: List<Chapter> = emptyList(),
    onDismiss: () -> Unit,
    onQueued: () -> Unit,
) {
    val context = LocalContext.current
    val queue = context.appGraph.translationQueue
    var chapters by remember { mutableStateOf<List<BatchChapter>?>(null) }
    LaunchedEffect(Unit) {
        val items = if (selection.isEmpty()) {
            queue.collectChapters(manga)
        } else {
            chaptersForBatch(manga.single(), selection)
        }
        if (items.isEmpty()) {
            context.toast(MR.strings.translation_queue_empty)
            onDismiss()
        } else {
            chapters = items
        }
    }
    val items = chapters
    if (items == null) {
        Dialog(onDismissRequest = onDismiss) { CircularProgressIndicator() }
    } else {
        TranslationDialog(
            bridgeBook = manga.singleOrNull(),
            bridgeSelection = selection,
            batchSize = items.size,
            onStart = {
                queue.enqueue(items, it)
                context.toast(MR.strings.translation_queue_location)
                onQueued()
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun TranslationQueueBanner(onClick: () -> Unit) {
    val queue = LocalContext.current.appGraph.translationQueue
    val batch by queue.batch.collectAsState()
    if (batch.pending.isEmpty()) return
    val progress by queue.progress.collectAsState()
    val percent = batch.percent(progress)
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                val label = if (batch.paused != null) {
                    MR.strings.translation_queue_attention
                } else {
                    MR.strings.translation_queue
                }
                Text(
                    stringResource(MR.strings.translation_queue_status, stringResource(label), percent),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    stringResource(MR.strings.translation_queue_count, batch.completed, batch.pending.size),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun TranslationQueueCard(showStorage: Boolean, novel: Boolean = false) {
    val context = LocalContext.current
    val queues = context.appGraph.translationQueue
    val queue = if (novel) queues.novels.jobs else queues.chapters
    val batch by queue.batch.collectAsState()
    val progress by queue.progress.collectAsState()
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    if (batch.pending.isEmpty() && !showStorage) return
    SelectionCard {
        val title = if (novel) MR.strings.novel_queue else MR.strings.translation_queue
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Note(stringResource(MR.strings.translation_queue_count, batch.completed, batch.pending.size))
        if (batch.pending.isNotEmpty()) {
            LinearProgressIndicator(
                progress = { batch.percent(progress) / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
            if (batch.wifiOnly) Note(stringResource(MR.strings.queue_wifi))
            if (batch.chargingOnly) Note(stringResource(MR.strings.queue_charging))
            progress?.let { item ->
                Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                if (item.total > 0) {
                    LinearProgressIndicator(
                        progress = { item.page.toFloat() / item.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val label = if (novel) MR.strings.novel_translated else MR.strings.translation_queue_pages
                    Note(stringResource(label, item.page, item.total))
                } else {
                    Note(stringResource(MR.strings.translation_queue_download))
                }
            }
            val reason = when (batch.paused) {
                BatchPause.INTERRUPTED -> MR.strings.queue_interrupted
                BatchPause.USER -> MR.strings.translation_queue_paused
                BatchPause.SETTINGS -> MR.strings.translation_queue_settings
                BatchPause.DOWNLOAD -> MR.strings.translation_queue_download_failed
                BatchPause.ENGINE -> batch.problem.failureLabel
                BatchPause.CHAPTER -> if (novel) MR.strings.novel_queue_failed else MR.strings.translation_queue_failed
                BatchPause.STORAGE -> MR.strings.translation_queue_storage
                null -> null
            }
            if (reason != null) Note(stringResource(reason))
            FlowRow {
                if (reason == null) {
                    TextButton(onClick = queue::pause) { Text(stringResource(MR.strings.action_pause)) }
                } else {
                    TextButton(onClick = queue::resume) { Text(stringResource(MR.strings.action_resume)) }
                    val skip = if (novel) MR.strings.novel_queue_skip else MR.strings.translation_queue_skip
                    TextButton(onClick = queue::skip) { Text(stringResource(skip)) }
                }
                TextButton(onClick = queue::cancel) { Text(stringResource(MR.strings.action_cancel_all)) }
            }
        } else if (showStorage) {
            TextButton(onClick = { confirm = true }) { Text(stringResource(MR.strings.translation_queue_clear)) }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            text = { Text(stringResource(MR.strings.translation_queue_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    scope.launch {
                        if (queues.store.clear()) {
                            context.toast(MR.strings.translation_queue_cleared)
                        } else {
                            context.toast(MR.strings.translation_save_failed)
                        }
                    }
                }) { Text(stringResource(MR.strings.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
}
