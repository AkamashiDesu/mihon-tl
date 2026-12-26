package eu.kanade.presentation.more.settings.screen

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.reader.TranslationEditor
import eu.kanade.presentation.reader.engineLabel
import eu.kanade.tachiyomi.ui.reader.translation.Provider
import kotlinx.serialization.Serializable
import mihon.core.navigation.LocalBackButtonVisibility
import mihon.core.navigation.LocalNavigator
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource

@Serializable
data object SettingsTranslationScreen : SearchableSettings {
    @Composable
    @ReadOnlyComposable
    override fun getTitleRes() = MR.strings.translation_settings

    @Composable
    override fun getPreferences() = listOf(
        Preference.PreferenceItem.TextPreference(
            title = stringResource(getTitleRes()),
            subtitle = stringResource(MR.strings.translation_summary),
        ),
        Preference.PreferenceItem.TextPreference(
            title = stringResource(MR.strings.translation_engine),
            subtitle = Provider.entries.map { stringResource(it.engineLabel) }.joinToString(),
        ),
    )

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.current
        val showBack = LocalBackButtonVisibility.current
        val back: () -> Unit = { navigator.pop() }
        Scaffold(
            topBar = {
                AppBar(
                    title = stringResource(getTitleRes()),
                    navigateUp = back.takeIf { showBack },
                    scrollBehavior = it,
                )
            },
        ) { padding ->
            TranslationEditor(onDismiss = back, modifier = Modifier.padding(padding))
        }
    }
}
