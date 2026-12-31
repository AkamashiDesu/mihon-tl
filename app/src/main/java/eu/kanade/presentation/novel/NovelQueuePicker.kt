package eu.kanade.presentation.novel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.reader.TranslationDialog
import eu.kanade.tachiyomi.ui.novel.Novel
import eu.kanade.tachiyomi.ui.novel.NovelReader
import eu.kanade.tachiyomi.ui.novel.NovelSection
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun NovelQueuePicker(reader: NovelReader, book: Novel? = null, onDismiss: () -> Unit) {
    val labels = remember(reader.books, book) { book?.sections ?: reader.books.map { it.title } }
    var selection by remember { mutableStateOf(emptySet<Int>()) }
    var items by remember { mutableStateOf(emptyList<NovelSection>()) }
    if (items.isNotEmpty()) {
        TranslationDialog(
            onStart = {
                reader.enqueue(items, it)
                onDismiss()
            },
            onDismiss = { items = emptyList() },
            batchSize = items.size,
            novel = true,
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (book == null) MR.strings.novel_queue_books else MR.strings.novel_queue_sections))
        },
        text = {
            Column {
                val all = selection.size == labels.size
                TextButton(onClick = { selection = if (all) emptySet() else labels.indices.toSet() }) {
                    Text(stringResource(if (all) MR.strings.action_reset else MR.strings.action_select_all))
                }
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    itemsIndexed(labels) { index, label ->
                        val checked = index in selection
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                selection = if (checked) selection - index else selection + index
                            }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Text("${index + 1}   $label", Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = selection.isNotEmpty(),
                onClick = {
                    items = if (book == null) {
                        selection.map(reader.books::get).flatMap { title ->
                            title.sections.indices.map { NovelSection(title.id, it) }
                        }
                    } else {
                        selection.sorted().map { NovelSection(book.id, it) }
                    }
                },
            ) { Text(stringResource(MR.strings.action_translate)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}
