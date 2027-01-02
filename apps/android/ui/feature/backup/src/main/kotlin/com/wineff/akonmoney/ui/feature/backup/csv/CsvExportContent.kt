package com.wineff.akonmoney.ui.feature.backup.csv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.CsvBuiltInPreset
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvLayout
import com.wineff.akonmoney.domain.model.CsvSeparator
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.tagpicker.TagField
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickMode
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.format.formatBytes
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.core.theme.amountSmall
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.backup.R
import java.text.NumberFormat
import java.time.LocalDate

private val SectionTop = 16.dp
private val LabelBottom = 8.dp
private val ChipSpacing = 8.dp
private val CardRadius = 16.dp
private val PreviewRadius = 12.dp
private val RowMinHeight = 56.dp
private val BarSpacing = 12.dp
private val ShareSize = 48.dp
private const val SUMMARY_NAMES = 3

@Stable
class CsvExportActions(
    val onBack: () -> Unit = {},
    val onPreset: (CsvBuiltInPreset) -> Unit = {},
    val onSavedPreset: (String) -> Unit = {},
    val onCustomPreset: () -> Unit = {},
    val onDeletePreset: (String) -> Unit = {},
    val onRange: (CsvRange) -> Unit = {},
    val onCustomRange: (LocalDate, LocalDate) -> Unit = { _, _ -> },
    val onCurrency: (String?) -> Unit = {},
    val onRemoveTag: (Long) -> Unit = {},
    val onOpenSheet: (CsvExportSheet) -> Unit = {},
    val onCloseSheet: () -> Unit = {},
    val onToggleColumn: (CsvColumnKey) -> Unit = {},
    val onRenameColumn: (CsvColumnKey, String) -> Unit = { _, _ -> },
    val onMoveColumn: (CsvColumnKey, CsvColumnKey) -> Unit = { _, _ -> },
    val onAmountsDivided: (Boolean) -> Unit = {},
    val onDateOnly: (Boolean) -> Unit = {},
    val onTagsAsIds: (Boolean) -> Unit = {},
    val onSeparator: (CsvSeparator) -> Unit = {},
    val onSavePreset: (String) -> Unit = {},
    val tagPicker: TagPickerActions = TagPickerActions(),
    val onShare: () -> Unit = {},
    val onSave: () -> Unit = {},
)

@Composable
fun CsvExportContent(state: CsvExportState, actions: CsvExportActions, snackbarHostState: SnackbarHostState? = null) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.csv_title),
                navigateUp = actions.onBack,
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = { BottomBar(state, actions) },
        snackbarHostState = snackbarHostState,
    ) { padding ->
        Column(
            modifier =
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MaterialTheme.padding.medium)
                .padding(bottom = MaterialTheme.padding.medium)
                .testTag(TestTags.CSV_SCREEN),
        ) {
            PresetSection(state, actions)
            RangeSection(state, actions)
            Section(stringResource(R.string.csv_tags)) {
                TagField(
                    picked = state.includeTags,
                    hidden = state.excludeTags,
                    mode = TagPickMode.Filter,
                    onOpen = { actions.onOpenSheet(CsvExportSheet.Tags()) },
                    onRemove = actions.onRemoveTag,
                )
            }
            if (state.currencies.size > 1) CurrencySection(state, actions)
            Section(stringResource(R.string.csv_preview)) { Preview(state.summary) }
            SettingsCard(state.layout, actions)
        }
    }
    CsvExportSheets(state, actions)
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Text(
        text = title,
        modifier = Modifier.padding(top = SectionTop, bottom = LabelBottom),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.primary,
    )
    content()
}

@Composable
private fun PresetSection(state: CsvExportState, actions: CsvExportActions) {
    Section(stringResource(R.string.csv_preset)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(ChipSpacing)) {
            CsvBuiltInPreset.entries.forEach { preset ->
                Chip(
                    label = stringResource(preset.label()),
                    selected = state.preset == CsvPresetChoice.BuiltIn(preset),
                    tag = TestTags.CSV_PRESET_PREFIX + preset.name,
                    onClick = { actions.onPreset(preset) },
                )
            }
            state.savedPresets.forEach { name ->
                Chip(
                    label = name,
                    selected = state.preset == CsvPresetChoice.Saved(name),
                    tag = TestTags.CSV_PRESET_PREFIX + name,
                    onClick = { actions.onSavedPreset(name) },
                )
            }
            Chip(
                label = stringResource(R.string.csv_preset_custom),
                selected = state.preset == CsvPresetChoice.Custom,
                tag = TestTags.CSV_PRESET_PREFIX + CUSTOM_TAG,
                onClick = actions.onCustomPreset,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(state.preset.hint()),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val saved = state.preset as? CsvPresetChoice.Saved
            if (saved != null) {
                TextButton(
                    onClick = { actions.onDeletePreset(saved.name) },
                    modifier = Modifier.testTag(TestTags.CSV_PRESET_DELETE),
                ) { Text(text = stringResource(R.string.csv_preset_delete)) }
            }
        }
    }
}

@Composable
private fun RangeSection(state: CsvExportState, actions: CsvExportActions) {
    Section(stringResource(R.string.csv_date_range)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(ChipSpacing)) {
            CsvRange.entries.forEach { range ->
                val custom = range == CsvRange.Custom
                Chip(
                    label =
                    if (custom && state.range == CsvRange.Custom) {
                        customRangeLabel(state.from, state.to)
                    } else {
                        stringResource(range.label())
                    },
                    selected = state.range == range,
                    tag = TestTags.CSV_RANGE_PREFIX + range.name,
                    onClick = { if (custom) actions.onOpenSheet(CsvExportSheet.DateRange) else actions.onRange(range) },
                )
            }
        }
    }
}

@Composable
private fun CurrencySection(state: CsvExportState, actions: CsvExportActions) {
    Section(stringResource(R.string.csv_currency)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(ChipSpacing)) {
            Chip(
                label = stringResource(R.string.csv_currency_all),
                selected = state.currencyCode == null,
                tag = TestTags.CSV_CURRENCY_ALL,
                onClick = { actions.onCurrency(null) },
            )
            state.currencies.forEach { code ->
                Chip(
                    label = code,
                    selected = state.currencyCode == code,
                    tag = TestTags.CSV_CURRENCY_PREFIX + code,
                    onClick = { actions.onCurrency(code) },
                )
            }
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.testTag(tag),
        label = { Text(text = label) },
        leadingIcon =
        if (selected) {
            { Icon(AkonIcons.Check, contentDescription = null) }
        } else {
            null
        },
    )
}

@Composable
private fun Preview(summary: CsvSummaryState) {
    val note =
        when (summary) {
            CsvSummaryState.Loading -> stringResource(R.string.csv_preview_loading)

            CsvSummaryState.NoColumns -> stringResource(R.string.csv_preview_no_columns)

            CsvSummaryState.Unavailable -> stringResource(R.string.csv_preview_unavailable)

            is CsvSummaryState.Ready ->
                if (summary.summary.rowCount == 0L) stringResource(R.string.csv_preview_empty) else null
        }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag(TestTags.CSV_PREVIEW),
        shape = RoundedCornerShape(PreviewRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(modifier = Modifier.padding(MaterialTheme.padding.medium)) {
            if (summary is CsvSummaryState.Ready) {
                Text(
                    text = summary.summary.preview,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.amountSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    softWrap = false,
                )
            }
            note?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(layout: CsvLayout, actions: CsvExportActions) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = SectionTop),
        shape = RoundedCornerShape(CardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column {
            CardRow(
                title = stringResource(R.string.csv_columns),
                subtitle = columnsSummary(layout),
                icon = AkonIcons.ChevronRight,
                tag = TestTags.CSV_COLUMNS_ROW,
                onClick = { actions.onOpenSheet(CsvExportSheet.Columns) },
            )
            HorizontalDivider()
            CardRow(
                title = stringResource(R.string.csv_format),
                subtitle = formatSummary(layout),
                icon = AkonIcons.ChevronRight,
                tag = TestTags.CSV_FORMAT_ROW,
                onClick = { actions.onOpenSheet(CsvExportSheet.Format) },
            )
            HorizontalDivider()
            CardRow(
                title = stringResource(R.string.csv_save_preset),
                subtitle = stringResource(R.string.csv_save_preset_hint),
                icon = AkonIcons.Add,
                tag = TestTags.CSV_SAVE_PRESET_ROW,
                onClick = { actions.onOpenSheet(CsvExportSheet.SavePreset) },
            )
        }
    }
}

@Composable
private fun CardRow(title: String, subtitle: String, icon: ImageVector, tag: String, onClick: () -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BottomBar(state: CsvExportState, actions: CsvExportActions) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column {
            HorizontalDivider()
            Row(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(MaterialTheme.padding.medium),
                horizontalArrangement = Arrangement.spacedBy(BarSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedIconButton(
                    onClick = actions.onShare,
                    enabled = state.canExport,
                    modifier = Modifier.size(ShareSize).testTag(TestTags.CSV_SHARE),
                ) { Icon(SyncIcons.Share, contentDescription = stringResource(R.string.csv_share)) }
                Button(
                    onClick = actions.onSave,
                    enabled = state.canExport,
                    modifier = Modifier.weight(1f).testTag(TestTags.CSV_SAVE),
                ) { Text(text = saveLabel(state), maxLines = 2) }
            }
        }
    }
}

@Composable
private fun saveLabel(state: CsvExportState): String {
    val ready = (state.summary as? CsvSummaryState.Ready)?.summary
    val rows = ready?.rowCount ?: 0L
    val numbers = NumberFormat.getIntegerInstance(currentLocale())
    return pluralStringResource(
        R.plurals.csv_save_rows,
        rows.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
        numbers.format(rows),
        formatBytes(ready?.sizeBytes ?: 0L),
    )
}

@Composable
private fun columnsSummary(layout: CsvLayout): String {
    val enabled = layout.enabledKeys
    val names = enabled.take(SUMMARY_NAMES).map { stringResource(it.label()) }.joinToString(", ")
    val shown = if (enabled.size > SUMMARY_NAMES) stringResource(R.string.csv_columns_more, names) else names
    return stringResource(R.string.csv_columns_summary, enabled.size, layout.columns.size, shown)
}

@Composable
private fun formatSummary(layout: CsvLayout): String {
    val format = layout.format
    val parts =
        listOfNotNull(
            stringResource(format.separator.label()),
            stringResource(
                if (format.amountsDivided) R.string.csv_format_amounts_short else R.string.csv_format_minor_short,
            ),
            if (format.dateOnly) stringResource(R.string.csv_format_date_short) else null,
            if (format.tagsAsIds) stringResource(R.string.csv_format_tag_ids_short) else null,
        )
    return parts.joinToString(stringResource(R.string.csv_format_joiner))
}

internal const val CUSTOM_TAG = "custom"

@Composable
private fun customRangeLabel(from: LocalDate?, to: LocalDate?): String {
    val locale = currentLocale()
    val start = from?.let { DateFormats.format(it, DateSkeleton.DayYear, locale) }.orEmpty()
    val end = to?.let { DateFormats.format(it, DateSkeleton.DayYear, locale) }.orEmpty()
    return if (start == end) start else stringResource(R.string.csv_range_between, start, end)
}

internal fun CsvBuiltInPreset.label(): Int = when (this) {
    CsvBuiltInPreset.Spreadsheet -> R.string.csv_preset_spreadsheet
    CsvBuiltInPreset.Reimportable -> R.string.csv_preset_reimportable
    CsvBuiltInPreset.MainCurrencyOnly -> R.string.csv_preset_main_only
}

private fun CsvPresetChoice.hint(): Int = when (this) {
    is CsvPresetChoice.BuiltIn ->
        when (preset) {
            CsvBuiltInPreset.Spreadsheet -> R.string.csv_preset_spreadsheet_hint
            CsvBuiltInPreset.Reimportable -> R.string.csv_preset_reimportable_hint
            CsvBuiltInPreset.MainCurrencyOnly -> R.string.csv_preset_main_only_hint
        }

    is CsvPresetChoice.Saved -> R.string.csv_preset_saved_hint

    CsvPresetChoice.Custom -> R.string.csv_preset_custom_hint
}

private fun CsvRange.label(): Int = when (this) {
    CsvRange.ThisMonth -> R.string.csv_range_this_month
    CsvRange.LastMonth -> R.string.csv_range_last_month
    CsvRange.ThisYear -> R.string.csv_range_this_year
    CsvRange.AllTime -> R.string.csv_range_all
    CsvRange.Custom -> R.string.csv_range_custom
}

internal fun CsvSeparator.label(): Int = when (this) {
    CsvSeparator.Comma -> R.string.csv_separator_comma
    CsvSeparator.Semicolon -> R.string.csv_separator_semicolon
    CsvSeparator.Tab -> R.string.csv_separator_tab
}

internal fun CsvColumnKey.label(): Int = when (this) {
    CsvColumnKey.Id -> R.string.csv_column_id
    CsvColumnKey.AmountDisplay -> R.string.csv_column_amount_display
    CsvColumnKey.AmountMinor -> R.string.csv_column_amount
    CsvColumnKey.CurrencyCode -> R.string.csv_column_currency
    CsvColumnKey.CurrencyExponent -> R.string.csv_column_exponent
    CsvColumnKey.Notes -> R.string.csv_column_note
    CsvColumnKey.SpentAt -> R.string.csv_column_date
    CsvColumnKey.Tags -> R.string.csv_column_tags
    CsvColumnKey.ExchangeRate -> R.string.csv_column_rate
    CsvColumnKey.RateSource -> R.string.csv_column_rate_source
    CsvColumnKey.RateDate -> R.string.csv_column_rate_date
    CsvColumnKey.MainAmountMinor -> R.string.csv_column_main_amount
    CsvColumnKey.MainCurrencyCode -> R.string.csv_column_main_currency
}
