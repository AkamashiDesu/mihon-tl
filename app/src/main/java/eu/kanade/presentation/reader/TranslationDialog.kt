package eu.kanade.presentation.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.mlkit.nl.translate.TranslateLanguage
import eu.kanade.tachiyomi.ui.novel.novelProfile
import eu.kanade.tachiyomi.ui.reader.translation.ComicFont
import eu.kanade.tachiyomi.ui.reader.translation.ComicLayout
import eu.kanade.tachiyomi.ui.reader.translation.LocalStyle
import eu.kanade.tachiyomi.ui.reader.translation.OcrEngine
import eu.kanade.tachiyomi.ui.reader.translation.Provider
import eu.kanade.tachiyomi.ui.reader.translation.TranslationMode
import eu.kanade.tachiyomi.ui.reader.translation.TranslationOptions
import eu.kanade.tachiyomi.ui.reader.translation.TranslationServer
import eu.kanade.tachiyomi.ui.reader.translation.profile
import eu.kanade.tachiyomi.ui.reader.viewer.typeface
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import java.util.Locale

internal val Provider.engineLabel get() = when (this) {
    Provider.ML_KIT -> MR.strings.translation_mlkit
    Provider.LOCAL -> MR.strings.translation_local
    Provider.GOOGLE -> MR.strings.translation_google
    Provider.MY_MEMORY -> MR.strings.translation_memory
    Provider.DEEPL -> MR.strings.translation_deepl
    Provider.LIBRE -> MR.strings.translation_libre
    Provider.GEMINI -> MR.strings.translation_gemini
    Provider.AZURE -> MR.strings.translation_azure
    Provider.OPEN_AI -> MR.strings.translation_server
}

private val Provider.description get() = when (this) {
    Provider.ML_KIT -> MR.strings.translation_mlkit_note
    Provider.LOCAL -> MR.strings.translation_local_note
    Provider.GOOGLE -> MR.strings.translation_google_note
    Provider.MY_MEMORY -> MR.strings.translation_memory_note
    Provider.DEEPL -> MR.strings.translation_deepl_note
    Provider.LIBRE -> MR.strings.translation_libre_note
    Provider.GEMINI -> MR.strings.translation_gemini_note
    Provider.AZURE -> MR.strings.translation_azure_note
    Provider.OPEN_AI -> MR.strings.translation_server_note
}

@Composable
internal fun TranslationDialog(
    onStart: (TranslationOptions) -> Unit,
    onDismiss: () -> Unit,
    batchSize: Int? = null,
    novel: Boolean = false,
    onSelectSections: (() -> Unit)? = null,
    bridgeBook: tachiyomi.domain.manga.model.Manga? = null,
    bridgeSelection: List<tachiyomi.domain.chapter.model.Chapter> = emptyList(),
    bridgePage: eu.kanade.tachiyomi.ui.reader.model.ReaderPage? = null,
    onBridgeSwitch: () -> Unit = {},
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.imePadding().padding(12.dp).widthIn(max = 560.dp).fillMaxHeight(0.91f),
        ) {
            TranslationEditor(
                onDismiss = onDismiss,
                onStart = onStart,
                batchSize = batchSize,
                novel = novel,
                onSelectSections = onSelectSections,
                bridgeBook = bridgeBook,
                bridgeSelection = bridgeSelection,
                bridgePage = bridgePage,
                onBridgeSwitch = onBridgeSwitch,
            )
        }
    }
}

@Composable
internal fun TranslationEditor(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onStart: ((TranslationOptions) -> Unit)? = null,
    batchSize: Int? = null,
    novel: Boolean = false,
    onSelectSections: (() -> Unit)? = null,
    bridgeBook: tachiyomi.domain.manga.model.Manga? = null,
    bridgeSelection: List<tachiyomi.domain.chapter.model.Chapter> = emptyList(),
    bridgePage: eu.kanade.tachiyomi.ui.reader.model.ReaderPage? = null,
    onBridgeSwitch: () -> Unit = {},
) {
    val rendered = bridgePage?.displayedImage?.collectAsState()?.value != null
    val tap = inkTap()
    val settings = LocalContext.current.appGraph.translationSettings
    val saved by settings.options.collectAsState()
    val queues = LocalContext.current.appGraph.translationQueue
    val jobs = if (novel) queues.novels.jobs else queues.chapters
    val batch by jobs.batch.collectAsState()
    val bookOptions by settings.novel.collectAsState()
    val initial = if (novel) bookOptions ?: saved?.copy(mode = TranslationMode.READING, ahead = 0) else saved
    if (initial == null) {
        CircularProgressIndicator()
        return
    }
    var draft by remember { mutableStateOf(initial) }
    val models by settings.models.storage.collectAsState()
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val engines = listOfNotNull(draft.primary, draft.fallback)
    val usesLocal = Provider.LOCAL in engines
    var manage by remember { mutableStateOf(false) }
    val selected = models.installed.find { it.name == draft.localModel }
    val missing = engines.firstOrNull { !draft.configured(it) }
    val profile = remember(draft, novel) { if (novel) draft.novelProfile() else draft.profile() }
    val error = when {
        batch.pending.isNotEmpty() && batch.profile != profile ->
            stringResource(MR.strings.translation_queue_settings)
        draft.source == draft.target -> stringResource(MR.strings.translation_same)
        !novel && draft.ocr == OcrEngine.CLOUD_VISION && !draft.hasVisionKey ->
            stringResource(MR.strings.translation_required, stringResource(MR.strings.translation_vision))
        !novel && draft.ocr == OcrEngine.OCR_SPACE &&
            (draft.spaceKey.isBlank() || draft.spaceKey.any { it.code !in 33..126 }) ->
            stringResource(MR.strings.translation_required, stringResource(MR.strings.space_name))
        !novel && draft.ocr in listOf(OcrEngine.TESSERACT, OcrEngine.HYBRID) && draft.tesseractModel == null ->
            stringResource(MR.strings.translation_tess_language)
        usesLocal && (selected == null || !models.compatible(selected)) ->
            stringResource(MR.strings.translation_model_required)
        missing != null -> stringResource(MR.strings.translation_required, stringResource(missing.engineLabel))
        else -> null
    }

    Column(modifier.fillMaxWidth()) {
        if (onStart != null) {
            Text(
                if (batchSize == null) {
                    stringResource(MR.strings.action_translate)
                } else {
                    stringResource(
                        if (novel) MR.strings.novel_queue_title else MR.strings.translation_queue_title,
                        batchSize,
                    )
                },
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(start = 20.dp, top = 16.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (onSelectSections != null) {
                FilledTonalButton(onClick = onSelectSections, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(MR.strings.novel_queue_sections))
                }
            }
            if (!novel) {
                BridgeCard(bridgeBook, bridgeSelection, bridgePage, onBridgeSwitch)
            }
            if (rendered) {
                Text(stringResource(MR.strings.ink_translated), style = MaterialTheme.typography.titleMedium)
                Note(stringResource(MR.strings.ink_translated_hint))
                EditionSwitch(true, change = onBridgeSwitch)
                return@Column
            }
            TranslationQueueCard(showStorage = onStart == null, novel = novel)
            SelectionCard {
                if (batchSize != null) {
                    Note(stringResource(if (novel) MR.strings.novel_queue_info else MR.strings.translation_queue_info))
                }
                if (batchSize != null || draft.ahead > 0) {
                    val editable = batch.pending.isEmpty()
                    val count = batchSize ?: draft.ahead
                    Note(stringResource(MR.strings.queue_estimate, count * if (novel) 50L else 200L))
                    Text(stringResource(MR.strings.queue_wifi))
                    Switch(
                        checked = if (editable) draft.wifiOnly else batch.wifiOnly,
                        enabled = editable,
                        onCheckedChange = { draft = draft.copy(wifiOnly = it) },
                    )
                    Text(stringResource(MR.strings.queue_charging))
                    Switch(
                        checked = if (editable) draft.chargingOnly else batch.chargingOnly,
                        enabled = editable,
                        onCheckedChange = { draft = draft.copy(chargingOnly = it) },
                    )
                }
                LanguageOptions(draft, batchSize == null && !novel) { draft = it }
                if (novel) {
                    if (batchSize == null) {
                        Choice(
                            stringResource(MR.strings.translation_mode),
                            mapOf(
                                TranslationMode.READING to stringResource(MR.strings.novel_ahead),
                                TranslationMode.CHAPTER to stringResource(MR.strings.novel_section),
                            ),
                            draft.mode,
                        ) { draft = draft.copy(mode = it) }
                        if (draft.mode == TranslationMode.READING) {
                            val choices = mapOf(0 to stringResource(MR.strings.disabled)) +
                                listOf(1, 3, 5, 10, 20, 50).associateWith { it.toString() }
                            Choice(stringResource(MR.strings.novel_queue_ahead), choices, draft.ahead) {
                                draft = draft.copy(ahead = it)
                            }
                            if (draft.ahead > 0) Note(stringResource(MR.strings.novel_queue_info))
                        }
                    }
                    Choice(
                        stringResource(MR.strings.novel_batch_size),
                        listOf(1, 2, 3, 4, 6, 8).associateWith { it.toString() },
                        draft.paragraphs,
                    ) { draft = draft.copy(paragraphs = it) }
                    Note(stringResource(MR.strings.novel_translation_hint))
                } else {
                    InkFold(stringResource(MR.strings.ink_layout)) {
                        Note(stringResource(MR.strings.translation_overlay_note))
                        Choice(
                            stringResource(MR.strings.comic_font),
                            mapOf(
                                ComicFont.AUTO to stringResource(MR.strings.comic_font_auto),
                                ComicFont.REGULAR to stringResource(MR.strings.comic_font_regular),
                                ComicFont.BOLD to stringResource(MR.strings.comic_font_bold),
                                ComicFont.CONDENSED to stringResource(MR.strings.comic_font_condensed),
                                ComicFont.SERIF to stringResource(MR.strings.comic_font_serif),
                                ComicFont.CASUAL to stringResource(MR.strings.comic_font_casual),
                                ComicFont.MONO to stringResource(MR.strings.comic_font_mono),
                            ),
                            draft.comicFont,
                        ) { draft = draft.copy(comicFont = it) }
                        if (draft.comicFont == ComicFont.AUTO) {
                            Note(stringResource(MR.strings.comic_font_hint))
                        } else {
                            Text(
                                stringResource(MR.strings.comic_font_sample),
                                fontFamily = FontFamily(draft.comicFont.typeface()),
                            )
                        }
                    }
                }
            }
            if (!novel) {
                InkFold(stringResource(MR.strings.translation_ocr), initial = error != null) {
                    RecognitionOptions(draft) { draft = it }
                }
            }
            InkFold(
                stringResource(MR.strings.translation_primary),
                stringResource(draft.primary.engineLabel),
                initial =
                error != null,
            ) {
                EngineOptions(draft, compact = onStart != null, update = { draft = it }) { engine ->
                    key(engine) {
                        if (engine == Provider.LOCAL) {
                            Choice(
                                stringResource(MR.strings.translation_style),
                                mapOf(
                                    LocalStyle.DEFAULT to stringResource(MR.strings.label_default),
                                    LocalStyle.PRECISE to stringResource(MR.strings.translation_precise),
                                    LocalStyle.EXPRESSIVE to stringResource(MR.strings.translation_expressive),
                                ),
                                draft.localStyle,
                            ) { draft = draft.copy(localStyle = it) }
                            ModelManager(settings.models, draft.localModel) { name ->
                                draft = draft.copy(localModel = name)
                            }
                        } else if (engine.configurable) {
                            ProviderFields(engine, draft.config(engine)) {
                                draft = draft.copy(servers = draft.servers + (engine to it))
                            }
                        }
                    }
                }

                if (!usesLocal) {
                    if (manage) {
                        SelectionCard {
                            ModelManager(settings.models, draft.localModel) { name ->
                                draft = draft.copy(localModel = name)
                            }
                        }
                    } else {
                        TextButton(onClick = { manage = true }) { Text(stringResource(MR.strings.translation_manage)) }
                    }
                }
                if (engines.any { it.hasModel || it == Provider.LOCAL }) {
                    OutlinedTextField(
                        value = draft.prompt,
                        onValueChange = { draft = draft.copy(prompt = it.take(180)) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(MR.strings.translation_instructions)) },
                        placeholder = { Text(stringResource(MR.strings.translation_instructions_hint)) },
                    )
                }
            }
            if (engines.any { it.online }) Note(stringResource(MR.strings.translation_privacy))
            FeedbackChoice()
        }
        HorizontalDivider()
        if (!rendered && (error != null || saveFailed)) {
            Text(
                error ?: stringResource(MR.strings.translation_save_failed),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            TextButton(onClick = onDismiss) {
                Text(stringResource(if (rendered) MR.strings.action_close else MR.strings.action_cancel))
            }
            if (!rendered) {
                Button(
                    enabled = !saving && error == null,
                    onClick = {
                        val options = draft
                        saving = true
                        scope.launch {
                            saveFailed = !settings.save(options, forNovel = novel)
                            saving = false
                            if (!saveFailed) {
                                tap()
                                if (onStart == null ||
                                    bridgePage?.renderedFile != null
                                ) {
                                    onDismiss()
                                } else {
                                    onStart(options)
                                }
                            }
                        }
                    },
                ) {
                    val label = when {
                        saving -> MR.strings.translation_saving
                        batchSize != null -> MR.strings.translation_queue_add
                        onStart == null -> MR.strings.action_save
                        else -> MR.strings.action_translate
                    }
                    Text(stringResource(label))
                }
            }
        }
    }
}

@Composable
internal fun SelectionCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
internal fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun RecognitionOptions(options: TranslationOptions, update: (TranslationOptions) -> Unit) {
    Choice(
        stringResource(MR.strings.translation_layout),
        mapOf(
            ComicLayout.AUTO to stringResource(MR.strings.translation_auto),
            ComicLayout.VERTICAL to stringResource(MR.strings.translation_vertical),
            ComicLayout.MANHUA to stringResource(MR.strings.translation_manhua),
            ComicLayout.MANHWA to stringResource(MR.strings.translation_manhwa),
            ComicLayout.HORIZONTAL to stringResource(MR.strings.translation_horizontal),
        ),
        options.layout,
    ) { update(options.copy(layout = it)) }
    Choice(
        stringResource(MR.strings.translation_ocr),
        mapOf(
            OcrEngine.ML_KIT to stringResource(MR.strings.translation_mlkit),
            OcrEngine.HYBRID to stringResource(MR.strings.hybrid_name),
            OcrEngine.OCR_SPACE to stringResource(MR.strings.space_name),
            OcrEngine.TESSERACT to stringResource(MR.strings.translation_tess),
            OcrEngine.CLOUD_VISION to stringResource(MR.strings.translation_vision),
        ),
        options.ocr,
    ) { update(options.copy(ocr = it)) }
    when (options.ocr) {
        OcrEngine.HYBRID -> {
            Note(stringResource(MR.strings.hybrid_note))
            if (options.primary == Provider.LOCAL) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(MR.strings.hybrid_vote), modifier = Modifier.weight(1f))
                    Switch(checked = options.checkOcr, onCheckedChange = { update(options.copy(checkOcr = it)) })
                }
            }
            Note(stringResource(MR.strings.translation_tess_note))
        }
        OcrEngine.CLOUD_VISION, OcrEngine.OCR_SPACE -> {
            val space = options.ocr == OcrEngine.OCR_SPACE
            Note(stringResource(if (space) MR.strings.space_note else MR.strings.translation_vision_note))
            val credential = if (space) options.spaceKey else options.visionKey
            val key = remember(options.ocr) { TextFieldState(credential) }
            LaunchedEffect(key, options) {
                snapshotFlow { key.text.toString().trim() }.collect {
                    if (it !=
                        credential
                    ) {
                        update(if (space) options.copy(spaceKey = it) else options.copy(visionKey = it))
                    }
                }
            }
            OutlinedSecureTextField(
                state = key,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(MR.strings.translation_required_key)) },
            )
        }
        OcrEngine.TESSERACT -> Note(stringResource(MR.strings.translation_tess_note))
        OcrEngine.ML_KIT -> Note(stringResource(MR.strings.translation_ocr_note))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(stringResource(MR.strings.translation_detail))
            Note(stringResource(MR.strings.translation_detail_note))
        }
        Switch(checked = options.highDetail, onCheckedChange = { update(options.copy(highDetail = it)) })
    }
}

@Composable
private fun LanguageOptions(
    options: TranslationOptions,
    showMode: Boolean,
    update: (TranslationOptions) -> Unit,
) {
    val targets = remember {
        TranslateLanguage.getAllLanguages().associateWith {
            val locale = Locale.forLanguageTag(it)
            val native = locale.getDisplayLanguage(locale)
            if (locale.displayLanguage.equals(native, true)) native else "${locale.displayLanguage} · $native"
        }.toList().sortedBy { it.second }.toMap()
    }
    val codes = listOf(
        "ja", "ko", "zh", "en", "fr", "es", "pt", "de", "it", "id", "ms", "vi", "tr",
        "af", "ca", "cs", "cy", "da", "eo", "et", "fi", "ga", "gl", "hr", "ht", "hu",
        "is", "lt", "lv", "mt", "nl", "no", "pl", "ro", "sk", "sl", "sq", "sv", "sw",
    )
    val sources = mapOf("auto" to stringResource(MR.strings.translation_auto)) +
        codes.filter { it in targets }.associateWith { targets.getValue(it) }
    Choice(stringResource(MR.strings.translation_source), sources, options.source) {
        update(options.copy(source = it))
    }
    Choice(stringResource(MR.strings.translation_target), targets, options.target) {
        update(options.copy(target = it))
    }
    if (!showMode) return
    HorizontalDivider()
    Choice(
        stringResource(MR.strings.translation_mode),
        mapOf(
            TranslationMode.PAGE to stringResource(MR.strings.translation_page),
            TranslationMode.READING to stringResource(MR.strings.translation_reading),
            TranslationMode.CHAPTER to stringResource(MR.strings.translation_chapter),
        ),
        options.mode,
    ) { update(options.copy(mode = it)) }
    when (options.mode) {
        TranslationMode.CHAPTER -> Note(stringResource(MR.strings.translation_chapter_note))
        TranslationMode.READING -> {
            Note(stringResource(MR.strings.translation_reading_note))
            val choices =
                mapOf(0 to stringResource(MR.strings.disabled), 1 to stringResource(MR.strings.translation_next)) +
                    listOf(3, 5, 10, 20, 50).associateWith { stringResource(MR.strings.translation_ahead_count, it) }
            Choice(stringResource(MR.strings.translation_ahead), choices, options.ahead) {
                update(options.copy(ahead = it))
            }
            if (options.ahead > 0) Note(stringResource(MR.strings.translation_ahead_hint))
        }
        else -> Unit
    }
}

@Composable
private fun EngineOptions(
    options: TranslationOptions,
    compact: Boolean,
    update: (TranslationOptions) -> Unit,
    configure: @Composable (Provider) -> Unit,
) {
    val names = Provider.entries.associateWith { stringResource(it.engineLabel) }
    val label = stringResource(MR.strings.translation_primary)
    fun select(engine: Provider) {
        update(options.copy(primary = engine, fallback = options.fallback?.takeUnless { it == engine }))
    }
    if (compact) {
        Choice(label, names, options.primary, onSelect = ::select)
        Note(stringResource(options.primary.description))
        configure(options.primary)
    } else {
        Text(label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        for (engine in Provider.entries) {
            val selected = engine == options.primary
            Row(
                modifier = Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) { select(engine) }
                    .padding(vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null)
                Column {
                    Text(names.getValue(engine), style = MaterialTheme.typography.titleSmall)
                    Note(stringResource(engine.description))
                }
            }
            if (selected) configure(engine)
        }
    }
    HorizontalDivider()
    val choices = mapOf<Provider?, String>(null to stringResource(MR.strings.none)) + names.filterKeys {
        it != options.primary
    }
    Choice(stringResource(MR.strings.translation_fallback), choices, options.fallback) {
        update(options.copy(fallback = it))
    }
    options.fallback?.let { configure(it) }
}

@Composable
private fun ProviderFields(engine: Provider, server: TranslationServer, update: (TranslationServer) -> Unit) {
    Text(
        stringResource(MR.strings.translation_configure, stringResource(engine.engineLabel)),
        style = MaterialTheme.typography.titleMedium,
    )
    val token = remember { TextFieldState(server.token) }
    if (engine.customUrl) {
        val label = if (engine == Provider.LIBRE) MR.strings.translation_url else MR.strings.translation_endpoint
        Field(stringResource(label), server.endpoint) {
            token.edit { replace(0, length, "") }
            update(server.copy(endpoint = it.trim(), token = ""))
        }
    }
    if (engine.hasModel) {
        Field(stringResource(MR.strings.translation_model), server.model) { update(server.copy(model = it.trim())) }
    }
    if (engine == Provider.AZURE) {
        Field(stringResource(MR.strings.translation_region), server.region) { update(server.copy(region = it.trim())) }
    }
    LaunchedEffect(token, server) {
        snapshotFlow { token.text.toString().trim() }.collect {
            if (it !=
                server.token
            ) {
                update(server.copy(token = it))
            }
        }
    }
    val keyLabel = if (engine.needsKey) MR.strings.translation_required_key else MR.strings.translation_key
    OutlinedSecureTextField(
        state = token,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(keyLabel)) },
    )
    Note(stringResource(MR.strings.translation_secure))
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun <T> Choice(
    label: String,
    items: Map<T, String>,
    selected: T,
    feedback: Boolean = true,
    onSelect: (T) -> Unit,
) {
    val tap = inkTap()
    var expanded by remember { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { expanded = true },
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelMedium)
                    Text(items.getValue(selected), style = MaterialTheme.typography.titleSmall)
                }
                Icon(MaterialSymbols.Rounded.KeyboardArrowDown, contentDescription = null)
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 340.dp),
        ) {
            items.forEach { (value, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = {
                    if (feedback && selected != value) tap()
                    onSelect(value)
                    expanded = false
                })
            }
        }
    }
}
