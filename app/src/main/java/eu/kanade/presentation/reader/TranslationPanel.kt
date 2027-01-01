package eu.kanade.presentation.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.reader.translation.PageTranslation
import eu.kanade.tachiyomi.ui.reader.translation.TranslationProblem
import eu.kanade.tachiyomi.ui.reader.translation.TranslationState
import kotlinx.coroutines.launch
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.KeyboardArrowUp
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import java.util.Locale

@Composable
internal fun TranslationProgress(state: TranslationState, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.padding(8.dp).widthIn(max = 320.dp),
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 6.dp,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(MR.strings.translation_working), style = MaterialTheme.typography.labelMedium)
                Text(
                    if (state.total > 0) {
                        stringResource(MR.strings.translation_progress, state.completed, state.total)
                    } else {
                        stringResource(MR.strings.translation_heading, state.page)
                    },
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            ProgressBar(state)
        }
    }
}

@Composable
private fun ProgressBar(state: TranslationState) {
    if (state.total > 0) {
        LinearProgressIndicator(progress = {
            state.completed.toFloat() / state.total
        }, modifier = Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
internal fun TranslationPanel(
    state: TranslationState,
    onRetryBubble: suspend (PageTranslation.Success, Int) -> String?,
    onCorrect: suspend (PageTranslation.Success, Int, String) -> Boolean,
    onRetry: () -> Unit,
    onToggleOriginal: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val success = state.result as? PageTranslation.Success
    var expanded by remember(state.page, success, state.paused) {
        val overlay = success?.overlay
        val crowded = overlay?.regions?.any { block ->
            val area = block.lettering ?: block.box
            val scale = 360f / overlay.width
            val columns = (area.width * scale / 7).toInt()
            val rows = (area.height * scale / 16).toInt()
            columns < 3 || rows < 1 || block.text.lines().sumOf { maxOf(1, (it.length + columns - 1) / columns) } > rows
        }
        mutableStateOf(overlay == null || crowded == true || state.paused)
    }
    val failure = state.problem.failureLabel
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
                    if (success?.engine != null) {
                        val label = stringResource(success.engine.engineLabel)
                        if (success.fallback) {
                            Note(stringResource(MR.strings.translation_fallback_used, label))
                        } else {
                            Note(label)
                        }
                    }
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
                if (success?.overlay != null || state.showOriginal) {
                    val label = if (state.showOriginal) {
                        MR.strings.translation_result
                    } else {
                        MR.strings.translation_original
                    }
                    TextButton(onClick = onToggleOriginal) { Text(stringResource(label)) }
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
            if (state.working) ProgressBar(state)
            if (expanded) {
                key(state.page) {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 248.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp, top = 4.dp),
                    ) {
                        if (state.paused && state.result != PageTranslation.TranslationError) {
                            Text(
                                stringResource(failure),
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
                        if (success != null && success.original.isNotEmpty()) {
                            if (success.engine != null) {
                                Note(Locale.forLanguageTag(success.source).displayLanguage)
                            } else {
                                Note(stringResource(MR.strings.translation_detected_target))
                            }
                        }
                        val text = when (val result = state.result) {
                            null -> stringResource(MR.strings.translation_working)
                            PageTranslation.LoadError -> stringResource(MR.strings.translation_load_error)
                            PageTranslation.RecognitionError -> stringResource(MR.strings.translation_recognition_error)
                            PageTranslation.TranslationError -> stringResource(failure)
                            is PageTranslation.Success -> if (state.showOriginal) {
                                result.original
                            } else {
                                result.text.ifEmpty { stringResource(MR.strings.translation_empty) }
                            }
                        }
                        SelectionContainer { Text(text, style = MaterialTheme.typography.bodyLarge) }
                        if (state.editable && !state.showOriginal && success?.overlay != null) {
                            key(success) { BubbleEditor(success, onRetryBubble, onCorrect) }
                        }
                    }
                }
            }
        }
    }
}

internal val TranslationProblem?.failureLabel get() = when (this) {
    TranslationProblem.OCR_MODEL -> MR.strings.translation_error_ocr_model
    TranslationProblem.OCR_SERVICE -> MR.strings.translation_error_ocr_service
    TranslationProblem.KEY -> MR.strings.translation_error_key
    TranslationProblem.LIMIT -> MR.strings.translation_error_limit
    TranslationProblem.NETWORK -> MR.strings.translation_error_network
    TranslationProblem.MODEL -> MR.strings.translation_error_model
    TranslationProblem.RESPONSE -> MR.strings.novel_bad_reply
    TranslationProblem.LANGUAGE -> MR.strings.translation_error_language
    else -> MR.strings.translation_engine_error
}

@Composable
private fun BubbleEditor(
    page: PageTranslation.Success,
    retry: suspend (PageTranslation.Success, Int) -> String?,
    save: suspend (PageTranslation.Success, Int, String) -> Boolean,
) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    TextButton(onClick = { editing = !editing }) { Text(stringResource(MR.strings.action_edit)) }
    if (!editing) return
    if (failed) Note(stringResource(MR.strings.bubble_save_failed))
    page.overlay?.regions?.forEachIndexed { index, block ->
        var draft by remember { mutableStateOf(block.text) }
        var retryFailed by remember { mutableStateOf(false) }
        OutlinedTextField(value = draft, onValueChange = { draft = it }, enabled = !busy)
        if (page.original.isNotBlank()) {
            TextButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        val suggestion = retry(page, index)
                        retryFailed = suggestion == null
                        if (suggestion != null) draft = suggestion
                        busy = false
                    }
                },
            ) { Text(stringResource(MR.strings.bubble_retry)) }
            if (retryFailed) Note(stringResource(MR.strings.bubble_retry_failed))
        }
        TextButton(
            enabled = !busy && draft.isNotBlank() && draft.length <= 8192 && draft != block.text,
            onClick = {
                busy = true
                scope.launch {
                    failed = !save(page, index, draft)
                    busy = false
                }
            },
        ) { Text(stringResource(MR.strings.action_save)) }
    }
}
