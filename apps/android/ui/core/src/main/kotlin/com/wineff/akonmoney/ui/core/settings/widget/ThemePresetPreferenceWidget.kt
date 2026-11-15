package com.wineff.akonmoney.ui.core.settings.widget

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.core.theme.ThemePreset
import com.wineff.akonmoney.ui.core.theme.isDynamicColorAvailable

private const val COLUMNS = 3
private val TileShape = RoundedCornerShape(10.dp)
private val SwatchShape = RoundedCornerShape(6.dp)
private val TileBorderSelected = 2.dp
private val TileBorder = 1.dp
private val SwatchHeight = 32.dp
private val TilePadding = 8.dp
private val TileSpacing = 8.dp
private val SwatchSpacing = 2.dp

sealed interface ThemeChoice {
    data object Dynamic : ThemeChoice

    data class Preset(val preset: ThemePreset) : ThemeChoice
}

@Composable
fun ThemePresetPreferenceWidget(
    selected: ThemeChoice,
    themeMode: ThemeMode,
    pureBlack: Boolean,
    onSelect: (ThemeChoice) -> Unit,
    modifier: Modifier = Modifier,
) {
    val choices =
        buildList {
            if (isDynamicColorAvailable) add(ThemeChoice.Dynamic)
            ThemePreset.entries.forEach { add(ThemeChoice.Preset(it)) }
        }
    FlowRow(
        modifier = modifier.fillMaxWidth().padding(horizontal = PrefsHorizontalPadding),
        maxItemsInEachRow = COLUMNS,
        horizontalArrangement = Arrangement.spacedBy(TileSpacing),
        verticalArrangement = Arrangement.spacedBy(TileSpacing),
    ) {
        choices.forEach { choice ->
            Box(modifier = Modifier.weight(1f)) {
                AkonTheme(
                    themeMode = themeMode,
                    preset = (choice as? ThemeChoice.Preset)?.preset ?: ThemePreset.Default,
                    pureBlack = pureBlack,
                    dynamicColor = choice == ThemeChoice.Dynamic,
                ) {
                    ThemeTile(
                        label = choiceLabel(choice),
                        selected = choice == selected,
                        onClick = { onSelect(choice) },
                    )
                }
            }
        }
        repeat((COLUMNS - choices.size % COLUMNS) % COLUMNS) {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun choiceLabel(choice: ThemeChoice): String = when (choice) {
    ThemeChoice.Dynamic -> stringResource(R.string.theme_dynamic)
    is ThemeChoice.Preset -> stringResource(choice.preset.labelRes)
}

@Composable
private fun ThemeTile(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier =
        Modifier.fillMaxWidth().semantics {
            role = Role.RadioButton
            this.selected = selected
        },
        shape = TileShape,
        color = colors.surfaceContainerLow,
        border =
        if (selected) {
            BorderStroke(TileBorderSelected, colors.primary)
        } else {
            BorderStroke(TileBorder, colors.outlineVariant)
        },
    ) {
        Column(
            modifier = Modifier.padding(TilePadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(SwatchHeight).clip(SwatchShape),
                horizontalArrangement = Arrangement.spacedBy(SwatchSpacing),
            ) {
                Swatch(colors.primary)
                Swatch(colors.secondaryContainer)
                Swatch(colors.background)
            }
            Text(
                text = label,
                modifier = Modifier.padding(top = TilePadding),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RowScope.Swatch(color: Color) {
    Box(modifier = Modifier.weight(1f).height(SwatchHeight).background(color))
}

@PreviewLightDark
@Composable
private fun ThemePresetPreferenceWidgetPreview() {
    AkonTheme {
        Surface {
            ThemePresetPreferenceWidget(
                selected = ThemeChoice.Preset(ThemePreset.Default),
                themeMode = ThemeMode.System,
                pureBlack = false,
                onSelect = {},
            )
        }
    }
}
