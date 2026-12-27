package eu.kanade.presentation.reader

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import eu.kanade.tachiyomi.ui.reader.translation.LocalModel
import eu.kanade.tachiyomi.ui.reader.translation.ModelCatalog
import eu.kanade.tachiyomi.ui.reader.translation.ModelStorage
import eu.kanade.tachiyomi.util.system.openInBrowser
import kotlinx.coroutines.CancellationException
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun ModelBrowser(storage: ModelStorage, onDismiss: () -> Unit, onSelect: (LocalModel) -> Unit) {
    var input by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var repository by remember { mutableStateOf<String?>(null) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BackHandler(repository != null) { repository = null }
        val focus = LocalFocusManager.current
        val context = LocalContext.current
        fun search() {
            focus.clearFocus()
            query = input.trim()
        }
        Surface(
            modifier = Modifier.imePadding().padding(12.dp).widthIn(max = 560.dp).fillMaxWidth().fillMaxHeight(0.92f),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val repo = repository
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(MR.strings.translation_browse),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_close)) }
                }
                if (repo == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it.take(128) },
                            modifier = Modifier.weight(1f),
                            label = { Text(stringResource(MR.strings.translation_model_search)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { search() }),
                        )
                        TextButton(onClick = { search() }) { Text(stringResource(MR.strings.action_search)) }
                    }
                } else {
                    TextButton(onClick = { repository = null }) {
                        Text(stringResource(MR.strings.translation_model_results))
                    }
                    Text(repo, style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = { context.openInBrowser("https://huggingface.co/$repo") }) {
                        Text(stringResource(MR.strings.translation_model_card))
                    }
                }
                Note(stringResource(MR.strings.translation_catalog_note))
                key(query) {
                    var repos by remember { mutableStateOf<List<String>?>(null) }
                    key(repo) {
                        var files by remember { mutableStateOf<List<LocalModel>?>(null) }
                        var attempt by remember { mutableIntStateOf(0) }
                        var failed by remember { mutableStateOf(false) }
                        LaunchedEffect(attempt) {
                            failed = false
                            try {
                                if (repo != null) {
                                    files = ModelCatalog.files(repo)
                                } else if (repos == null) {
                                    repos = ModelCatalog.search(query)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed = true
                            }
                        }
                        val size = if (repo == null) repos?.size else files?.size
                        when {
                            failed -> {
                                Note(stringResource(MR.strings.translation_catalog_error))
                                TextButton(onClick = { attempt++ }) { Text(stringResource(MR.strings.action_retry)) }
                            }
                            size == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                            size == 0 -> Note(stringResource(MR.strings.translation_catalog_empty))
                            else -> LazyColumn {
                                if (repo == null) {
                                    items(repos.orEmpty(), key = { it }) { id ->
                                        HorizontalDivider()
                                        Text(
                                            id,
                                            modifier = Modifier.fillMaxWidth()
                                                .clickable { repository = id }
                                                .padding(vertical = 16.dp),
                                            style = MaterialTheme.typography.bodyLarge,
                                        )
                                    }
                                } else {
                                    items(files.orEmpty(), key = { it.sha256 }) { model ->
                                        ModelFileRow(model, storage) { onSelect(model) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelFileRow(model: LocalModel, storage: ModelStorage, onClick: () -> Unit) {
    val installed = storage.installed.any { it.sha256 == model.sha256 }
    val size = Formatter.formatShortFileSize(LocalContext.current, model.bytes)
    HorizontalDivider()
    Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(model.filename, style = MaterialTheme.typography.titleSmall)
        Note(stringResource(MR.strings.translation_model_specs, size, model.ramGb))
        when {
            !storage.compatible(model) -> Note(stringResource(MR.strings.translation_ram))
            !installed && !storage.fits(model) -> Note(stringResource(MR.strings.translation_space))
            else -> Button(onClick = onClick, enabled = storage.active == null) {
                Text(stringResource(if (installed) MR.strings.translation_model_use else MR.strings.translation_fetch))
            }
        }
    }
}
