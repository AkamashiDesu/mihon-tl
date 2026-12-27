package eu.kanade.presentation.reader

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.reader.translation.LocalModel
import eu.kanade.tachiyomi.ui.reader.translation.LocalModels
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun ModelManager(models: LocalModels, selected: String, choose: (String) -> Unit) {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    val state by models.storage.collectAsState()
    var browsing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<LocalModel?>(null) }
    LaunchedEffect(models) { models.refresh() }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(MR.strings.translation_manage), style = MaterialTheme.typography.titleMedium)
        Note(stringResource(MR.strings.translation_hardware, size(state.ram), size(state.available)))
        if (!state.supported) {
            Note(stringResource(MR.strings.translation_unsupported))
            return@Column
        }
        Note(stringResource(MR.strings.translation_model_tip))
        FilledTonalButton(onClick = { browsing = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(MR.strings.translation_browse))
        }
        val choices = state.installed + state.partial.keys + listOfNotNull(state.active, state.failed) +
            LocalModel.featured
        for (model in choices.distinctBy { it.sha256 }) {
            HorizontalDivider()
            val installed = model in state.installed
            val active = model == state.active
            val compatible = state.compatible(model)
            val downloaded = state.partial.getOrDefault(model, 0L)
            val checked = installed && model.name == selected
            Row(
                modifier = Modifier.fillMaxWidth()
                    .selectable(checked, installed && compatible, Role.RadioButton) { choose(model.name) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (installed) RadioButton(selected = checked, onClick = null)
                Column(Modifier.weight(1f)) {
                    Text(model.label, style = MaterialTheme.typography.titleSmall)
                    Note(model.repo.substringBefore('/'))
                    Note(stringResource(MR.strings.translation_model_specs, size(model.bytes), model.ramGb))
                    val hint = when {
                        !compatible -> MR.strings.translation_ram
                        !state.fits(model) -> MR.strings.translation_space
                        model == state.recommended -> MR.strings.translation_recommend
                        installed -> MR.strings.translation_installed
                        else -> null
                    }
                    if (hint != null) {
                        Text(
                            stringResource(hint),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                when {
                    active -> TextButton(onClick = models::cancel) { Text(stringResource(MR.strings.action_pause)) }
                    installed -> TextButton(onClick = { removing = model }) {
                        Text(stringResource(MR.strings.action_delete))
                    }
                    else -> Button(
                        onClick = {
                            choose(model.name)
                            models.fetch(model)
                        },
                        enabled = state.active == null && compatible && state.fits(model),
                    ) {
                        Text(stringResource(MR.strings.translation_fetch))
                    }
                }
            }
            if (!installed && (active || downloaded > 0)) {
                LinearProgressIndicator(
                    progress = { downloaded.toFloat() / model.bytes },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Note(
                        if (active && downloaded == model.bytes) {
                            stringResource(MR.strings.translation_verifying)
                        } else {
                            "${size(downloaded)} / ${size(model.bytes)}"
                        },
                    )
                    if (!active) {
                        TextButton(onClick = { removing = model }) { Text(stringResource(MR.strings.action_delete)) }
                    }
                }
            }
            if (state.failed == model) Note(stringResource(MR.strings.translation_model_failure))
        }
    }
    if (browsing) {
        ModelBrowser(
            storage = state,
            onDismiss = { browsing = false },
            onSelect = { model ->
                browsing = false
                choose(model.name)
                if (model !in state.installed) models.fetch(model)
            },
        )
    }
    removing?.let { model ->
        AlertDialog(
            onDismissRequest = { removing = null },
            text = { Text(stringResource(MR.strings.translation_model_delete, model.label)) },
            confirmButton = {
                TextButton(
                    enabled = state.active == null,
                    onClick = {
                        if (selected == model.name) choose("")
                        models.remove(model)
                        removing = null
                    },
                ) { Text(stringResource(MR.strings.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { removing = null }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
}
