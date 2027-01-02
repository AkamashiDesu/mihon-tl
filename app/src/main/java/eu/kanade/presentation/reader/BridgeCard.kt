package eu.kanade.presentation.reader

import android.content.Intent
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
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
import androidx.core.net.toUri
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.translation.BridgeJob
import eu.kanade.tachiyomi.ui.reader.translation.portableId
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun BridgeCard(book: Manga?, selection: List<Chapter>, page: ReaderPage?, refresh: () -> Unit) {
    val context = LocalContext.current
    val queue = context.appGraph.translationQueue
    val bridge = queue.bridge
    val state by bridge.state.collectAsState()
    val failed by bridge.failed.collectAsState()
    val tap = inkTap()
    val active = page?.displayedImage?.collectAsState()?.value != null
    val key = if (book != null && page != null) page.chapter.chapter.portableId(book) else null
    val current = state.jobs.find { it.key == key }
    var problem by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<BridgeJob?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            problem = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
                bridge.perform { bridge.configure(uri.toString(), false) }
            }.isFailure
        }
    }
    val detail = when {
        failed || current?.issue == true -> stringResource(MR.strings.ink_bridge_review)
        current?.complete == true && page?.chapter?.renderedPages == null -> stringResource(MR.strings.ink_unverified)
        current?.complete == true -> stringResource(MR.strings.ink_ready, current.pages.size)
        current?.paused == true -> stringResource(MR.strings.bridge_paused)
        current?.ready == true -> stringResource(MR.strings.ink_bridge_wait, current.found, current.pages.size)
        current != null -> stringResource(MR.strings.ink_bridge_staging, current.exported, current.pages.size)
        state.jobs.any { !it.complete } -> stringResource(MR.strings.ink_pending, state.jobs.count { !it.complete })
        else -> null
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        bridge.scan()
    }
    InkFold(stringResource(MR.strings.ink_bridge), detail) {
        var chapters by remember(book?.id) { mutableStateOf(emptyList<Chapter>()) }
        var available by remember(book?.id) { mutableStateOf(emptyList<Chapter>()) }
        LaunchedEffect(book?.id, selection) {
            if (book != null) {
                chapters = queue.bridgeChapters(book)
                available = queue.bridgeDownloads(book, selection.ifEmpty { chapters })
            }
        }
        if (book != null && chapters.isNotEmpty()) {
            val done = state.jobs.filter { it.complete }.map { it.key }.toSet()
            val keys = remember(chapters) { chapters.map { it.portableId(book) } }
            val count = keys.count { it in done }
            Text(stringResource(MR.strings.bridge_count, count, chapters.size))
        }
        if (!active && page?.chapter?.renderedPages != null) {
            EditionSwitch(active, change = refresh)
        }
        InkFold(stringResource(MR.strings.ink_bridge_help)) {
            Note(stringResource(MR.strings.bridge_steps))
            Text(stringResource(MR.strings.bridge_info), style = MaterialTheme.typography.bodySmall)
        }
        Note(stringResource(MR.strings.ink_bridge_warning))
        InkFold(stringResource(MR.strings.ink_bridge_setup), initial = state.tree.isBlank()) {
            TextButton(onClick = {
                tap()
                picker.launch(null)
            }) { Text(stringResource(MR.strings.bridge_pick)) }
            if (state.tree.isNotBlank()) {
                Text(DocumentsContract.getTreeDocumentId(state.tree.toUri()))
                Row {
                    Checkbox(checked = state.automatic, onCheckedChange = {
                        tap()
                        bridge.perform { bridge.configure(state.tree, it) }
                    })
                    Text(stringResource(MR.strings.bridge_auto))
                }
            }
        }
        if (state.tree.isNotBlank() && book != null) {
            val existing = state.jobs.map { it.key }.toSet()
            val unstaged = available.filterNot { it.portableId(book) in existing }
            if (unstaged.isNotEmpty()) {
                TextButton(onClick = {
                    tap()
                    bridge.perform { bridge.enqueueAll(book, unstaged) }
                }) { Text(stringResource(MR.strings.bridge_add, unstaged.size)) }
            }
        }
        if (state.jobs.any { it.ready && !it.complete }) {
            Note(stringResource(MR.strings.ink_folders))
        }
        if (state.jobs.any { !it.complete }) {
            Row {
                TextButton(onClick = {
                    problem = runCatching {
                        val intent =
                            checkNotNull(context.packageManager.getLaunchIntentForPackage("com.gaminik.i18n"))
                        check(intent.component?.packageName == "com.gaminik.i18n")
                        context.startActivity(intent)
                    }.isFailure
                }) { Text(stringResource(MR.strings.bridge_open)) }
                TextButton(onClick = { bridge.scan() }) { Text(stringResource(MR.strings.bridge_scan)) }
            }
        }
        if (problem || failed) {
            Text(
                stringResource(MR.strings.bridge_error),
                color = MaterialTheme.colorScheme.error,
            )
        }
        for (job in state.jobs.sortedByDescending { it.key == key }) {
            InkFold(job.title, initial = job.issue || job.paused || (job.key == key && !job.complete)) {
                Text(
                    DocumentsContract.getTreeDocumentId(job.root.toUri()) + "/" + job.folder,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    stringResource(
                        when {
                            job.complete -> MR.strings.bridge_complete
                            job.paused -> MR.strings.bridge_paused
                            job.issue -> MR.strings.bridge_check
                            job.ready -> MR.strings.bridge_ready
                            else -> MR.strings.bridge_export
                        },
                    ),
                )
                Text(
                    stringResource(
                        MR.strings.bridge_progress,
                        job.exported,
                        job.pages.size,
                        job.found,
                        (job.pages.sumOf { it.bytes } + 1048575) / 1048576,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row {
                    if (!job.complete) {
                        TextButton(onClick = { bridge.perform { bridge.pause(job) } }) {
                            Text(stringResource(if (job.paused) MR.strings.bridge_resume else MR.strings.bridge_pause))
                        }
                    }
                    TextButton(enabled = !(active && job.key == key), onClick = {
                        removing = job
                    }) { Text(stringResource(MR.strings.bridge_remove)) }
                }
            }
        }
    }
    removing?.let { job ->
        AlertDialog(
            onDismissRequest = {
                removing = null
            },
            title = { Text(job.title) },
            text = { Text(stringResource(MR.strings.bridge_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    bridge.perform { bridge.remove(job) }
                    removing = null
                }) { Text(stringResource(MR.strings.bridge_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { removing = null }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
}
