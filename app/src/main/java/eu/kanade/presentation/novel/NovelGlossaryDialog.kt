package eu.kanade.presentation.novel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import eu.kanade.presentation.reader.Note
import eu.kanade.tachiyomi.ui.novel.NovelReader
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import java.util.Locale

@Composable
internal fun NovelGlossaryDialog(reader: NovelReader, close: () -> Unit) {
    val glossary = reader.glossary
    var search by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) }
    val entries = remember(glossary, search) {
        glossary.terms.entries.filter { (name, term) ->
            name.contains(search, ignoreCase = true) || term.translation.contains(search, ignoreCase = true)
        }.sortedBy { it.key.lowercase() }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.imePadding().padding(14.dp).widthIn(max = 540.dp).fillMaxWidth().fillMaxHeight(0.9f),
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(MR.strings.novel_glossary), style = MaterialTheme.typography.titleLarge)
                        Note(Locale.forLanguageTag(reader.target).displayLanguage)
                    }
                    Button(onClick = { editing = "" }, enabled = !reader.loading) {
                        Text(stringResource(MR.strings.action_add))
                    }
                }
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text(stringResource(MR.strings.action_search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(MR.strings.novel_learn), Modifier.weight(1f))
                            Switch(
                                checked = glossary.automatic,
                                enabled = !reader.loading,
                                onCheckedChange = { reader.updateGlossary(glossary.copy(automatic = it)) },
                            )
                        }
                        Note(stringResource(MR.strings.novel_glossary_hint))
                    }
                    if (entries.isEmpty()) {
                        item {
                            Text(
                                stringResource(MR.strings.novel_no_terms),
                                modifier = Modifier.padding(vertical = 22.dp),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    items(entries, key = { it.key }) { (name, term) ->
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .clickable(enabled = !reader.loading) { editing = name }.padding(vertical = 12.dp),
                        ) {
                            Text(name, style = MaterialTheme.typography.titleMedium)
                            Text(term.translation, color = MaterialTheme.colorScheme.primary)
                            if (term.learned) Note(stringResource(MR.strings.novel_learned))
                        }
                        HorizontalDivider()
                    }
                }
                TextButton(onClick = close, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(MR.strings.action_close))
                }
            }
        }
    }
    editing?.let { existing ->
        var name by remember { mutableStateOf(existing) }
        var value by remember { mutableStateOf(glossary.terms[existing]?.translation.orEmpty()) }
        val duplicate = existing != name.trim() && name.trim() in glossary.terms
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(MR.strings.novel_glossary)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(80) },
                        label = { Text(stringResource(MR.strings.translation_original)) },
                        singleLine = true,
                        isError = duplicate,
                    )
                    if (duplicate) Note(stringResource(MR.strings.novel_duplicate_term))
                    OutlinedTextField(
                        value = value,
                        onValueChange = { value = it.take(80) },
                        label = { Text(stringResource(MR.strings.translation_result)) },
                        singleLine = true,
                    )
                    Note(stringResource(MR.strings.novel_edit_hint))
                    if (existing.isNotEmpty()) {
                        TextButton(onClick = {
                            reader.updateGlossary(glossary.remove(existing))
                            editing = null
                        }) { Text(stringResource(MR.strings.action_remove), color = MaterialTheme.colorScheme.error) }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !duplicate && name.isNotBlank() && value.isNotBlank() && !reader.loading,
                    onClick = {
                        val updated = if (existing.isNotEmpty() && existing != name.trim()) {
                            glossary.remove(existing)
                        } else {
                            glossary
                        }
                        reader.updateGlossary(updated.put(name, value))
                        editing = null
                    },
                ) { Text(stringResource(MR.strings.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
}
