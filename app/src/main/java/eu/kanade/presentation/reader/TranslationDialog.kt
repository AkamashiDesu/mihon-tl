package eu.kanade.presentation.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.mlkit.nl.translate.TranslateLanguage
import eu.kanade.tachiyomi.ui.reader.translation.TranslationMode
import eu.kanade.tachiyomi.ui.reader.translation.TranslationOptions
import eu.kanade.tachiyomi.ui.reader.translation.TranslationServer
import eu.kanade.tachiyomi.ui.reader.translation.isValid
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import java.util.Locale

@Composable
internal fun TranslationDialog(
    initial: TranslationOptions,
    onStart: (TranslationOptions) -> Unit,
    onDismiss: () -> Unit,
) {
    var source by remember { mutableStateOf(initial.source) }
    var target by remember { mutableStateOf(initial.target) }
    var mode by remember { mutableStateOf(initial.mode) }
    var useServer by remember { mutableStateOf(initial.server != null) }
    var endpoint by remember { mutableStateOf(initial.server?.endpoint ?: "http://127.0.0.1:8080/v1/chat/completions") }
    var model by remember { mutableStateOf(initial.server?.model.orEmpty()) }
    val token = remember { TextFieldState(initial.server?.token.orEmpty()) }
    val server = if (useServer) {
        TranslationServer(endpoint.trim(), model.trim(), token.text.toString().trim())
    } else {
        null
    }
    val targets = remember {
        TranslateLanguage.getAllLanguages().associateWith { Locale.forLanguageTag(it).displayLanguage }
            .toList().sortedBy { it.second }.toMap()
    }
    val sources = remember {
        // The bundled recognizers support these scripts, a subset of the translation languages.
        val codes = listOf(
            "ja", "ko", "zh", "en", "fr", "es", "pt", "de", "it", "id", "ms", "vi", "tr",
            "af", "ca", "cs", "cy", "da", "eo", "et", "fi", "ga", "gl", "hr", "ht", "hu",
            "is", "lt", "lv", "mt", "nl", "no", "pl", "ro", "sk", "sl", "sq", "sv", "sw",
        )
        codes.filter { it in targets }.associateWith { targets.getValue(it) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.action_translate)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Choice(stringResource(MR.strings.translation_source), sources, source) { source = it }
                Choice(stringResource(MR.strings.translation_target), targets, target) { target = it }
                Choice(
                    stringResource(MR.strings.translation_mode),
                    mapOf(
                        TranslationMode.PAGE to stringResource(MR.strings.translation_page),
                        TranslationMode.READING to stringResource(MR.strings.translation_reading),
                        TranslationMode.CHAPTER to stringResource(MR.strings.translation_chapter),
                    ),
                    mode,
                ) { mode = it }
                if (mode != TranslationMode.PAGE) {
                    val hint = if (mode == TranslationMode.CHAPTER) {
                        MR.strings.translation_chapter_note
                    } else {
                        MR.strings.translation_reading_note
                    }
                    Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
                }
                Choice(
                    stringResource(MR.strings.translation_engine),
                    mapOf(
                        false to stringResource(MR.strings.translation_mlkit),
                        true to stringResource(MR.strings.translation_server),
                    ),
                    useServer,
                ) { useServer = it }
                if (useServer) {
                    Text(stringResource(MR.strings.translation_server_note), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = endpoint,
                        onValueChange = { endpoint = it },
                        label = { Text(stringResource(MR.strings.translation_endpoint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text(stringResource(MR.strings.translation_model)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedSecureTextField(
                        state = token,
                        label = { Text(stringResource(MR.strings.translation_key)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(stringResource(MR.strings.translation_mlkit_note), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = source != target && server?.isValid() != false,
                onClick = { onStart(TranslationOptions(source, target, mode, server)) },
            ) {
                Text(stringResource(MR.strings.action_translate))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}

@Composable
private fun <T> Choice(label: String, items: Map<T, String>, selected: T, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                Text(label, style = MaterialTheme.typography.labelSmall)
                Text(items.getValue(selected), style = MaterialTheme.typography.bodyMedium)
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 320.dp),
        ) {
            items.forEach { (value, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        onSelect(value)
                        expanded = false
                    },
                )
            }
        }
    }
}
