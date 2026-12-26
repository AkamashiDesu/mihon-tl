package eu.kanade.presentation.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.reader.translation.PageTranslation
import eu.kanade.tachiyomi.ui.reader.translation.TranslationState
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.KeyboardArrowUp
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
internal fun TranslationPanel(
    state: TranslationState,
    onRetry: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(true) }
    Surface(
        modifier = modifier.padding(8.dp).widthIn(max = 560.dp),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 6.dp,
        shadowElevation = 4.dp,
    ) {
        Column {
            Row(
                modifier = Modifier.padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(MR.strings.translation_heading, state.page),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (state.total > 0) {
                        Text(
                            stringResource(MR.strings.translation_progress, state.completed, state.total),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                if (state.failed > 0) {
                    TextButton(onClick = onRetry) { Text(stringResource(MR.strings.action_retry)) }
                }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        if (expanded) {
                            MaterialSymbols.Rounded.KeyboardArrowDown
                        } else {
                            MaterialSymbols.Rounded.KeyboardArrowUp
                        },
                        stringResource(
                            if (expanded) MR.strings.translation_collapse else MR.strings.translation_expand,
                        ),
                    )
                }
                IconButton(onClick = onStop) {
                    Icon(MaterialSymbols.Rounded.Close, stringResource(MR.strings.translation_stop))
                }
            }
            if (state.total > 0 && state.completed < state.total) {
                LinearProgressIndicator(
                    progress = { state.completed.toFloat() / state.total },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (expanded) {
                key(state.page) {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 180.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp, top = 4.dp),
                    ) {
                        if (state.paused && state.result != PageTranslation.TranslationError) {
                            Text(
                                stringResource(MR.strings.translation_engine_error),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        } else if (state.total > 0 && state.failed > 0) {
                            Text(
                                stringResource(MR.strings.translation_failed, state.failed),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        Text(
                            when (val result = state.result) {
                                null -> stringResource(MR.strings.translation_working)
                                PageTranslation.LoadError -> stringResource(MR.strings.translation_load_error)
                                PageTranslation.RecognitionError ->
                                    stringResource(MR.strings.translation_recognition_error)
                                PageTranslation.TranslationError -> stringResource(MR.strings.translation_engine_error)
                                is PageTranslation.Success -> result.text.ifEmpty {
                                    stringResource(MR.strings.translation_empty)
                                }
                            },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
    }
}
