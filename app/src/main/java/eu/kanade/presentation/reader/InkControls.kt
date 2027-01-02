package eu.kanade.presentation.reader

import android.content.Context
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

internal enum class InkPulse {
    OFF,
    SUBTLE,
    EXPRESSIVE,
    ;

    fun effect(api: Int): Int? = when {
        this == OFF -> null
        this == SUBTLE -> HapticFeedbackConstants.KEYBOARD_TAP
        api >= 30 -> androidx.core.view.HapticFeedbackConstantsCompat.CONFIRM
        else -> HapticFeedbackConstants.CONTEXT_CLICK
    }
}

private var pulse by mutableStateOf<InkPulse?>(null)

@Composable
internal fun inkTap(): () -> Unit {
    val view = LocalView.current
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context) {
        if (pulse == null) {
            val saved = withContext(Dispatchers.IO) {
                context.getSharedPreferences("ink-feedback", Context.MODE_PRIVATE).getString("style", null)
            }
            if (pulse == null) pulse = InkPulse.entries.find { it.name == saved } ?: InkPulse.SUBTLE
        }
    }
    return {
        val effect = pulse?.effect(Build.VERSION.SDK_INT)
        if (effect != null) view.performHapticFeedback(effect)
    }
}

@Composable
internal fun FeedbackChoice() {
    val context = LocalContext.current
    val tap = inkTap()
    Choice(
        stringResource(MR.strings.ink_feedback),
        mapOf(
            InkPulse.OFF to stringResource(MR.strings.disabled),
            InkPulse.SUBTLE to stringResource(MR.strings.ink_subtle),
            InkPulse.EXPRESSIVE to stringResource(MR.strings.ink_expressive),
        ),
        pulse ?: InkPulse.SUBTLE,
        feedback = false,
    ) {
        pulse = it
        context.getSharedPreferences("ink-feedback", Context.MODE_PRIVATE).edit { putString("style", it.name) }
        tap()
    }
}

@Composable
internal fun InkFold(
    title: String,
    detail: String? = null,
    icon: ImageVector? = null,
    initial: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by remember { mutableStateOf(initial) }
    val tap = inkTap()
    val angle by animateFloatAsState(if (expanded) 180f else 0f, spring(dampingRatio = 0.68f, stiffness = 480f))
    val description = stringResource(if (expanded) MR.strings.ink_expanded else MR.strings.ink_collapsed)
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            Surface(
                onClick = {
                    expanded = !expanded
                    tap()
                },
                modifier = Modifier.fillMaxWidth().semantics { stateDescription = description },
                color = if (expanded) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
                shape = RoundedCornerShape(22.dp),
            ) {
                Row(
                    Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (icon != null) Icon(icon, null)
                    Column(Modifier.weight(1f)) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (detail !=
                            null
                        ) {
                            Text(
                                detail,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Icon(MaterialSymbols.Rounded.KeyboardArrowDown, null, Modifier.rotate(angle))
                }
            }
            AnimatedVisibility(
                expanded,
                enter = expandVertically(spring(dampingRatio = 0.82f, stiffness = 460f)),
                exit = shrinkVertically(spring(stiffness = 650f)),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun EditionSwitch(translated: Boolean, modifier: Modifier = Modifier, change: () -> Unit) {
    val tap = inkTap()
    Surface(
        modifier = modifier.padding(12.dp).widthIn(max = 350.dp),
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 5.dp,
    ) {
        Row(Modifier.selectableGroup().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(false, true).forEach { mode ->
                val selected = mode == translated
                val radius by animateFloatAsState(
                    if (selected) 26f else 12f,
                    spring(dampingRatio = 0.65f, stiffness = 480f),
                )
                Surface(
                    shape = RoundedCornerShape(radius.coerceAtLeast(0f).dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        Modifier.selectable(selected, role = Role.RadioButton) {
                            if (!selected) {
                                tap()
                                change()
                            }
                        }.heightIn(min = 48.dp).padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        if (selected) Icon(MaterialSymbols.Rounded.Check, null)
                        Text(
                            stringResource(
                                if (mode) MR.strings.translation_result else MR.strings.translation_original,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
