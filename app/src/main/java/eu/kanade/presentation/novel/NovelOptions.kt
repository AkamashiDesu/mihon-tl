package eu.kanade.presentation.novel

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.edit
import eu.kanade.presentation.reader.Choice
import eu.kanade.presentation.reader.FeedbackChoice
import eu.kanade.presentation.reader.InkFold
import eu.kanade.presentation.reader.Note
import eu.kanade.presentation.reader.inkTap
import eu.kanade.tachiyomi.ui.novel.NeuralVoice
import eu.kanade.tachiyomi.ui.novel.NovelReader
import eu.kanade.tachiyomi.ui.novel.NovelSpeechService
import eu.kanade.tachiyomi.ui.novel.ReadingMode
import eu.kanade.tachiyomi.ui.novel.SpeechOptions
import eu.kanade.tachiyomi.util.system.openInBrowser
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.SkipNext
import mihon.icons.materialsymbols.rounded.SkipPrevious
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import java.util.Locale
import kotlin.math.roundToInt

@Serializable
internal data class ReadingStyle(
    val size: Int = 19,
    val spacing: Float = 1.6f,
    val paper: Int = 0,
    val serif: Boolean = true,
    val embedded: Boolean = false,
) {
    fun save(prefs: SharedPreferences) {
        prefs.edit { putString("style", Json.encodeToString(this@ReadingStyle)) }
    }

    companion object {
        fun load(prefs: SharedPreferences) = Json.decodeFromString<ReadingStyle>(prefs.getString("style", null) ?: "{}")
    }
}

@Composable
private fun OptionsDialog(
    title: String,
    close: () -> Unit,
    confirm: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(14.dp).widthIn(max = 540.dp).fillMaxWidth().fillMaxHeight(0.9f),
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = close) { Text(stringResource(MR.strings.action_cancel)) }
                    confirm()
                }
            }
        }
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        val tap = inkTap()
        Switch(checked = checked, onCheckedChange = {
            tap()
            change(it)
        })
    }
}

@Composable
private fun OptionSlider(
    value: Float,
    change: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
) {
    val state = rememberSliderState(value = value, trackRange = valueRange, steps = steps)
    state.value = value
    Slider(state = state, onValueChange = change, onValueChangeFinished = {})
}

private fun Float.display() = String.format(Locale.getDefault(), "%.1f", this)

@Composable
internal fun ReadingStyleDialog(initial: ReadingStyle, close: () -> Unit, save: (ReadingStyle) -> Unit) {
    var draft by remember { mutableStateOf(initial) }
    OptionsDialog(
        stringResource(MR.strings.novel_style),
        close,
        confirm = {
            Button(onClick = {
                save(draft)
                close()
            }) { Text(stringResource(MR.strings.action_save)) }
        },
    ) {
        Choice(
            stringResource(MR.strings.novel_paper),
            mapOf(
                0 to stringResource(MR.strings.label_default),
                1 to stringResource(MR.strings.novel_sepia),
                2 to stringResource(MR.strings.novel_night),
            ),
            draft.paper,
        ) { draft = draft.copy(paper = it) }
        Toggle(stringResource(MR.strings.book_typeface), draft.embedded) { draft = draft.copy(embedded = it) }
        Toggle(stringResource(MR.strings.novel_serif), draft.serif) {
            draft = draft.copy(serif = it, embedded = false)
        }
        Text(stringResource(MR.strings.novel_text_size, draft.size))
        OptionSlider(draft.size.toFloat(), { draft = draft.copy(size = it.roundToInt()) }, valueRange = 14f..36f)
        Text(stringResource(MR.strings.novel_spacing, draft.spacing.display()))
        OptionSlider(draft.spacing, { draft = draft.copy(spacing = it) }, valueRange = 1.2f..2.2f, steps = 9)
    }
}

@Composable
internal fun SpeechDialog(reader: NovelReader, speech: NovelSpeechService, close: () -> Unit) {
    val prefs = reader.preferences
    var draft by remember {
        val saved = Json.decodeFromString<SpeechOptions>(prefs.getString("speech", null) ?: "{}")
        mutableStateOf(saved.copy(translated = reader.mode != ReadingMode.ORIGINAL && reader.translated.isNotEmpty()))
    }
    val state by reader.voices.state.collectAsState()
    var browser by remember { mutableStateOf(false) }
    val installed = state.installed.associate { it.name to it.title }
    val selected = state.installed.find { it.name == draft.neural }
    LaunchedEffect(draft.engine) {
        if (speech.previewing) speech.stop()
        speech.discover(draft.engine)
    }
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { if (speech.previewing) speech.stop() }
    }
    OptionsDialog(
        stringResource(MR.strings.novel_listen),
        close,
        confirm = {
            Button(
                enabled = state.active == null && (draft.neural.isEmpty() || selected != null),
                onClick = {
                    prefs.edit { putString("speech", Json.encodeToString(draft)) }
                    val language = if (draft.translated) reader.target else reader.language
                    speech.start(
                        reader.lines,
                        reader.current,
                        language,
                        draft,
                        selected,
                        advance = reader::nextForSpeech,
                    ) {
                        reader.translated[it]
                    }
                    close()
                },
            ) { Text(stringResource(MR.strings.novel_start)) }
        },
    ) {
        val sample = stringResource(MR.strings.narrator_sample)
        TextButton(enabled = state.active == null && (draft.neural.isEmpty() || selected != null), onClick = {
            speech.start(listOf(sample), 0, "en", draft.copy(translated = false), selected, preview = true) { null }
        }) { Text(stringResource(MR.strings.narrator_try)) }
        if (reader.translated.isNotEmpty()) {
            Toggle(stringResource(MR.strings.novel_speak_translation), draft.translated) {
                draft = draft.copy(translated = it)
            }
        }
        val sources = mapOf("" to stringResource(MR.strings.novel_android)) + installed
        Choice(
            stringResource(MR.strings.novel_speech_engine),
            sources,
            draft.neural.takeIf { it in sources }.orEmpty(),
        ) { draft = draft.copy(neural = it) }
        if (selected != null) {
            Toggle(stringResource(MR.strings.audio_prepare), draft.saveAudio) {
                draft = draft.copy(saveAudio = it)
            }
            if (draft.saveAudio) {
                val chars = if (draft.translated) {
                    reader.translated.values.sumOf { it.length }
                } else {
                    reader.lines.sumOf { it.length }
                }
                Note(stringResource(MR.strings.audio_estimate, 1 + chars / 300))
            }
        }
        TextButton(onClick = speech::clearAudio) {
            Text(stringResource(if (speech.cleared) MR.strings.audio_cleared else MR.strings.audio_clear))
        }
        if (selected?.multiple == true) {
            Text(stringResource(MR.strings.narrator_id, draft.speaker))
            OptionSlider(draft.speaker.toFloat(), {
                draft = draft.copy(speaker = it.roundToInt())
            }, valueRange = 0f..903f)
            Row {
                for (delta in listOf(-1, 1)) {
                    TextButton(onClick = { draft = draft.copy(speaker = (draft.speaker + delta).coerceIn(0, 903)) }) {
                        Text(if (delta < 0) "−1" else "+1")
                    }
                }
            }
        }
        if (selected == null) {
            val engines = mapOf("" to stringResource(MR.strings.novel_speech_default)) + speech.engines
            Choice(
                stringResource(MR.strings.novel_android),
                engines,
                draft.engine.takeIf { it in engines }.orEmpty(),
            ) { draft = draft.copy(engine = it, voice = "") }
            val voices = mapOf("" to stringResource(MR.strings.novel_voice_default)) +
                speech.voices.associate { it.name to "${it.locale.displayName} · ${it.name}" }
            Choice(
                stringResource(MR.strings.novel_voice),
                voices,
                draft.voice.takeIf { it in voices }.orEmpty(),
            ) { draft = draft.copy(voice = it) }
            Note(stringResource(MR.strings.novel_local_hint))
            Note(stringResource(MR.strings.narrator_help))
            TextButton(onClick = {
                uri.openUri("https://k2-fsa.github.io/sherpa/onnx/tts/apk-engine.html")
            }) { Text(stringResource(MR.strings.narrator_setup)) }
        }
        TextButton(onClick = { browser = !browser }) { Text(stringResource(MR.strings.novel_ai_voices)) }
        if (browser) {
            Voices(reader) {
                if (speech.previewing) speech.stop()
                draft = draft.copy(neural = it)
            }
        }
        HorizontalDivider()
        Text(stringResource(MR.strings.novel_rate, draft.speed.display()))
        OptionSlider(draft.speed, { draft = draft.copy(speed = it) }, valueRange = 0.5f..2f, steps = 14)
        InkFold(stringResource(MR.strings.ink_audio)) {
            FeedbackChoice()
            Text(stringResource(MR.strings.novel_pitch, draft.pitch.display()))
            OptionSlider(draft.pitch, { draft = draft.copy(pitch = it) }, valueRange = 0.6f..1.5f, steps = 8)
            Choice(
                stringResource(MR.strings.novel_sleep),
                mapOf(0 to stringResource(MR.strings.disabled)) +
                    listOf(5, 10, 15, 30, 45, 60).associateWith { stringResource(MR.strings.novel_minutes, it) },
                draft.minutes,
            ) { draft = draft.copy(minutes = it) }
            Note(stringResource(MR.strings.novel_audio_hint))
        }
    }
}

@Composable
private fun Voices(reader: NovelReader, choose: (String) -> Unit) {
    val context = LocalContext.current
    val downloads = reader.voices
    val state by downloads.state.collectAsState()
    var remove by remember { mutableStateOf<NeuralVoice?>(null) }
    Note(stringResource(MR.strings.piper_hint))
    Note(stringResource(MR.strings.novel_voice_hint))
    if (state.failed) Note(stringResource(MR.strings.translation_model_failure))
    for (voice in state.catalog) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(voice.title, style = MaterialTheme.typography.titleSmall)
                val modelUrl = voice.card
                TextButton(onClick = { context.openInBrowser(modelUrl) }) {
                    Text(stringResource(MR.strings.novel_voice_license))
                }
            }
            when {
                state.active == voice -> TextButton(onClick = downloads::cancel) {
                    Text(stringResource(MR.strings.action_cancel))
                }
                voice in state.installed -> Column {
                    TextButton(onClick = { choose(voice.name) }) {
                        Text(stringResource(MR.strings.translation_model_use))
                    }
                    TextButton(onClick = { remove = voice }, enabled = state.active == null) {
                        Text(stringResource(MR.strings.action_delete))
                    }
                }
                else -> Button(onClick = { downloads.update(voice) }, enabled = state.active == null) {
                    Text(stringResource(MR.strings.action_download))
                }
            }
        }
        if (state.active == voice) {
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
        }
    }
    remove?.let { voice ->
        AlertDialog(
            onDismissRequest = { remove = null },
            text = { Text(stringResource(MR.strings.novel_voice_remove)) },
            confirmButton = {
                TextButton(onClick = {
                    choose("")
                    downloads.update(voice, remove = true)
                    remove = null
                }) { Text(stringResource(MR.strings.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { remove = null }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
}

@Composable
internal fun PlaybackBar(speech: NovelSpeechService, reader: NovelReader) {
    val line = speech.line ?: return
    val tap = inkTap()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        var speed by remember(speech.rate) { mutableFloatStateOf(speech.rate) }
        var showSpeed by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Note(stringResource(MR.strings.novel_position, line + 1, speech.length))
            androidx.compose.material3.FilledTonalButton(onClick = {
                tap()
                showSpeed = !showSpeed
            }) {
                Text(stringResource(MR.strings.novel_rate, speed.display()))
            }
        }
        speech.preparation?.let { (ready, total) ->
            Note(
                if (speech.full) {
                    stringResource(MR.strings.audio_full)
                } else {
                    stringResource(MR.strings.audio_ready, ready, total)
                },
            )
        }
        androidx.compose.animation.AnimatedVisibility(showSpeed) {
            val slider = rememberSliderState(value = speed, trackRange = 0.5f..2f, steps = 14)
            slider.value = speed
            Slider(state = slider, onValueChange = { speed = it }, onValueChangeFinished = {
                speech.changeRate(speed)
                val prefs = reader.preferences
                val saved = Json.decodeFromString<SpeechOptions>(prefs.getString("speech", null) ?: "{}")
                prefs.edit { putString("speech", Json.encodeToString(saved.copy(speed = speed))) }
            })
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                tap()
                speech.skip(-1)
            }, enabled = line > 0) {
                Icon(MaterialSymbols.Rounded.SkipPrevious, stringResource(MR.strings.novel_previous))
            }
            Button(onClick = {
                tap()
                if (speech.playing) speech.pause() else speech.resume()
            }) {
                Text(stringResource(if (speech.playing) MR.strings.action_pause else MR.strings.action_resume))
            }
            IconButton(onClick = {
                tap()
                speech.skip(1)
            }, enabled = line + 1 < speech.length) {
                Icon(MaterialSymbols.Rounded.SkipNext, stringResource(MR.strings.novel_next))
            }
            TextButton(onClick = {
                tap()
                speech.stop()
            }) { Text(stringResource(MR.strings.novel_stop)) }
        }
    }
}
