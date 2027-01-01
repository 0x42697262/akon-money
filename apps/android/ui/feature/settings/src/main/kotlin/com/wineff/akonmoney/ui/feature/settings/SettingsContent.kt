package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.preferences.AddButtonStyle
import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.preferences.PayeeTagMode
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.icons.SettingsIcons
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.settings.Preference
import com.wineff.akonmoney.ui.core.settings.PreferenceScreen
import com.wineff.akonmoney.ui.core.settings.widget.TextPreferenceWidget
import com.wineff.akonmoney.ui.core.settings.widget.ThemeChoice
import com.wineff.akonmoney.ui.core.settings.widget.ThemeModePreferenceWidget
import com.wineff.akonmoney.ui.core.settings.widget.ThemePresetPreferenceWidget
import java.math.BigDecimal
import com.wineff.akonmoney.domain.preferences.ThemeMode as DomainThemeMode
import com.wineff.akonmoney.domain.preferences.ThemePreset as DomainThemePreset
import com.wineff.akonmoney.ui.core.theme.ThemeMode as UiThemeMode
import com.wineff.akonmoney.ui.core.theme.ThemePreset as UiThemePreset

private data class RootRow(val item: SettingsItem, val title: Int, val summary: Int, val icon: ImageVector)

private val rootRows =
    listOf(
        RootRow(
            SettingsItem.Appearance,
            R.string.settings_appearance,
            R.string.settings_appearance_summary,
            AkonIcons.Palette,
        ),
        RootRow(SettingsItem.General, R.string.settings_general, R.string.settings_general_summary, SettingsIcons.Tune),
        RootRow(SettingsItem.Tags, R.string.settings_tags, R.string.settings_tags_summary, AkonIcons.Sell),
        RootRow(
            SettingsItem.Currency,
            R.string.settings_currency,
            R.string.settings_currency_summary,
            SettingsIcons.CurrencyExchange,
        ),
        RootRow(
            SettingsItem.Scanning,
            R.string.settings_scanning,
            R.string.settings_scanning_summary,
            ScanIcons.DocumentScanner,
        ),
        RootRow(
            SettingsItem.Backup,
            R.string.settings_backup,
            R.string.settings_backup_summary,
            AkonIcons.SettingsBackupRestore,
        ),
        RootRow(
            SettingsItem.Advanced,
            R.string.settings_advanced,
            R.string.settings_advanced_summary,
            SettingsIcons.Code,
        ),
    )

@Composable
fun SettingsRootContent(actions: SettingsActions, snackbarHostState: SnackbarHostState? = null) {
    SettingsScaffold(stringResource(R.string.settings_title), actions.onBack, snackbarHostState) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag(TestTags.SETTINGS_LIST),
            contentPadding = padding,
        ) {
            rootRows.forEach { row ->
                item(key = row.item.name) {
                    TextPreferenceWidget(
                        modifier = Modifier.testTag(TestTags.SETTINGS_ROW_PREFIX + row.item.name.lowercase()),
                        title = stringResource(row.title),
                        subtitle = stringResource(row.summary),
                        icon = row.icon,
                        onPreferenceClick = { actions.onOpen(row.item) },
                    )
                }
            }
        }
    }
}

@Composable
fun AppearanceContent(state: SettingsState, actions: SettingsActions) {
    val prefs = state.preferences
    val uiMode = UiThemeMode.valueOf(prefs.themeMode.name)
    val pages =
        mapOf<StartChoice<HomePage>, String>(
            StartChoice.Page(HomePage.Pace) to stringResource(R.string.settings_page_pace),
            StartChoice.Page(HomePage.Breakdown) to stringResource(R.string.settings_page_breakdown),
            StartChoice.Page(HomePage.Calendar) to stringResource(R.string.settings_page_calendar),
            StartChoice.LastViewed to stringResource(R.string.settings_page_last_viewed),
        )
    val historyPages =
        mapOf<StartChoice<HistoryPage>, String>(
            StartChoice.Page(HistoryPage.Timeline) to stringResource(R.string.settings_page_timeline),
            StartChoice.Page(HistoryPage.Months) to stringResource(R.string.settings_page_months),
            StartChoice.LastViewed to stringResource(R.string.settings_page_last_viewed),
        )
    val items =
        listOf(
            Preference.PreferenceItem.CustomPreference(title = stringResource(R.string.settings_appearance)) {
                ThemeModePreferenceWidget(value = uiMode) { actions.onThemeMode(DomainThemeMode.valueOf(it.name)) }
            },
            Preference.PreferenceItem.CustomPreference(title = stringResource(R.string.settings_appearance)) {
                ThemePresetPreferenceWidget(
                    selected = state.theme.toChoice(),
                    themeMode = uiMode,
                    pureBlack = prefs.pureBlack,
                    onSelect = { actions.onTheme(it.toSelection()) },
                )
            },
            Preference.PreferenceItem.SwitchPreference(
                title = stringResource(R.string.settings_pure_black),
                checked = prefs.pureBlack,
                onCheckedChange = actions.onPureBlack,
            ),
            Preference.PreferenceItem.ListPreference(
                title = stringResource(R.string.settings_home_opens_on),
                value = state.homeStart,
                entries = pages,
                onValueChange = actions.onHomeStart,
            ),
            Preference.PreferenceItem.ListPreference(
                title = stringResource(R.string.settings_history_opens_on),
                value = state.historyStart,
                entries = historyPages,
                onValueChange = actions.onHistoryStart,
            ),
            Preference.PreferenceItem.InfoPreference(title = stringResource(R.string.settings_theme_credit)),
        )
    SettingsPage(stringResource(R.string.settings_appearance), actions.onBack, items)
}

@Composable
fun GeneralContent(state: SettingsState, actions: SettingsActions, editingEmptyNote: Boolean = false) {
    val prefs = state.preferences
    var editing by rememberSaveable { mutableStateOf(editingEmptyNote) }
    val items =
        listOf(
            rowsGroup(state, actions) { editing = true },
            Preference.PreferenceItem.ListPreference(
                title = stringResource(R.string.settings_week_start),
                value = prefs.weekStart,
                entries =
                mapOf(
                    WeekStart.Monday to stringResource(R.string.settings_week_monday),
                    WeekStart.Sunday to stringResource(R.string.settings_week_sunday),
                ),
                onValueChange = actions.onWeekStart,
            ),
            addButtonPreference(prefs.addButtonStyle, actions.onAddButtonStyle),
            swipeDeletePreference(prefs.swipeDelete, actions.onSwipeDelete),
            repeatLabelPreference(prefs.repeatLabel, actions.onRepeatLabel),
            chartSelectPreference(prefs.chartSelectMode, actions.onChartSelectMode),
            breakdownGroupPreference(prefs.breakdownGroupBy, actions.onBreakdownGroupBy),
            Preference.PreferenceItem.SwitchPreference(
                title = stringResource(R.string.settings_header_tap),
                subtitle = stringResource(R.string.settings_header_tap_summary),
                checked = prefs.headerTapFilter,
                onCheckedChange = actions.onHeaderTapFilter,
            ),
            Preference.PreferenceItem.ListPreference(
                title = stringResource(R.string.settings_monthly_totals),
                value = prefs.insightsMonthlyRange,
                entries =
                mapOf(
                    MonthlyTotalsRange.LastTwelveMonths to stringResource(R.string.settings_monthly_totals_last_12),
                    MonthlyTotalsRange.SelectedPeriod to stringResource(R.string.settings_monthly_totals_period),
                ),
                onValueChange = actions.onMonthlyRange,
            ),
            Preference.PreferenceItem.SwitchPreference(
                title = stringResource(R.string.settings_show_ids),
                subtitle = stringResource(R.string.settings_show_ids_summary),
                checked = prefs.showTransactionIds,
                onCheckedChange = actions.onShowIds,
            ),
            unusualDaysGroup(state, actions),
            reportsGroup(state, actions),
        ) + listOfNotNull(syncGroup(state.sync, actions))
    SettingsPage(stringResource(R.string.settings_general), actions.onBack, items)
    if (editing) {
        EmptyNoteTextDialog(
            initial = prefs.emptyNoteText,
            onSave = { text ->
                actions.onEmptyNoteText(text)
                editing = false
            },
            onDismiss = { editing = false },
        )
    }
}

@Composable
private fun addButtonPreference(value: AddButtonStyle, onChange: (AddButtonStyle) -> Unit) =
    Preference.PreferenceItem.ListPreference(
        title = stringResource(R.string.settings_add_button),
        value = value,
        entries = addButtonEntries(),
        entrySummaries = addButtonSummaries(),
        onValueChange = onChange,
    )

@Composable
internal fun addButtonEntries(): Map<AddButtonStyle, String> = mapOf(
    AddButtonStyle.Sheet to stringResource(R.string.settings_add_button_sheet),
    AddButtonStyle.SpeedDial to stringResource(R.string.settings_add_button_dial),
)

@Composable
internal fun addButtonSummaries(): Map<AddButtonStyle, String> = mapOf(
    AddButtonStyle.Sheet to stringResource(R.string.settings_add_button_sheet_summary),
    AddButtonStyle.SpeedDial to stringResource(R.string.settings_add_button_dial_summary),
)

@Composable
internal fun payeeTagEntries(): Map<PayeeTagMode, String> = mapOf(
    PayeeTagMode.UsualTags to stringResource(R.string.settings_payee_tags_usual),
    PayeeTagMode.MostUsedTag to stringResource(R.string.settings_payee_tags_most_used),
    PayeeTagMode.MostCommonSet to stringResource(R.string.settings_payee_tags_common_set),
)

@Composable
internal fun payeeTagSummaries(window: Int): Map<PayeeTagMode, String> = mapOf(
    PayeeTagMode.UsualTags to pluralStringResource(R.plurals.settings_payee_tags_usual_summary, window, window),
    PayeeTagMode.MostUsedTag to stringResource(R.string.settings_payee_tags_most_used_summary),
    PayeeTagMode.MostCommonSet to stringResource(R.string.settings_payee_tags_common_set_summary),
)

@Composable
private fun swipeDeletePreference(value: SwipeDelete, onChange: (SwipeDelete) -> Unit) =
    Preference.PreferenceItem.ListPreference(
        title = stringResource(R.string.settings_swipe_delete),
        value = value,
        entries = swipeDeleteEntries(),
        entrySummaries = swipeDeleteSummaries(),
        onValueChange = onChange,
    )

@Composable
private fun breakdownGroupPreference(value: GroupBy, onChange: (GroupBy) -> Unit) =
    Preference.PreferenceItem.ListPreference(
        title = stringResource(R.string.settings_breakdown_group),
        value = value,
        entries =
        mapOf(
            GroupBy.Tag to stringResource(R.string.settings_breakdown_group_tags),
            GroupBy.Category to stringResource(R.string.settings_breakdown_group_categories),
        ),
        onValueChange = onChange,
    )

@Composable
private fun chartSelectPreference(value: ChartSelectMode, onChange: (ChartSelectMode) -> Unit) =
    Preference.PreferenceItem.ListPreference(
        title = stringResource(R.string.settings_chart_select),
        value = value,
        entries =
        mapOf(
            ChartSelectMode.Multi to stringResource(R.string.settings_chart_select_multi),
            ChartSelectMode.Tri to stringResource(R.string.settings_chart_select_tri),
        ),
        entrySummaries =
        mapOf(
            ChartSelectMode.Multi to stringResource(R.string.settings_chart_select_multi_summary),
            ChartSelectMode.Tri to stringResource(R.string.settings_chart_select_tri_summary),
        ),
        onValueChange = onChange,
    )

@Composable
private fun repeatLabelPreference(value: RepeatLabel, onChange: (RepeatLabel) -> Unit) =
    Preference.PreferenceItem.ListPreference(
        title = stringResource(R.string.settings_repeat_label),
        value = value,
        entries =
        mapOf(
            RepeatLabel.FirstTag to stringResource(R.string.settings_repeat_label_tag),
            RepeatLabel.Note to stringResource(R.string.settings_repeat_label_note),
        ),
        onValueChange = onChange,
    )

@Composable
internal fun swipeDeleteEntries(): Map<SwipeDelete, String> = mapOf(
    SwipeDelete.Left to stringResource(R.string.settings_swipe_left),
    SwipeDelete.Right to stringResource(R.string.settings_swipe_right),
    SwipeDelete.Off to stringResource(R.string.settings_swipe_off),
)

@Composable
internal fun swipeDeleteSummaries(): Map<SwipeDelete, String> =
    mapOf(SwipeDelete.Off to stringResource(R.string.settings_swipe_off_summary))

@Composable
private fun reportsGroup(state: SettingsState, actions: SettingsActions): Preference.PreferenceGroup {
    val momentum = state.momentum
    val amount =
        momentum.amount?.let { stringResource(R.string.settings_momentum_amount, it) }
            ?: stringResource(R.string.settings_momentum_auto)
    val summary =
        if (momentum.leftOut == 0) {
            stringResource(R.string.settings_momentum_no_tags, amount)
        } else {
            pluralStringResource(R.plurals.settings_momentum_tags, momentum.leftOut, amount, momentum.leftOut)
        }
    return Preference.PreferenceGroup(
        title = stringResource(R.string.settings_reports),
        preferenceItems =
        listOf(
            Preference.PreferenceItem.TextPreference(
                title = stringResource(R.string.settings_momentum),
                subtitle = summary,
                showChevron = true,
                onClick = actions.onMomentum,
            ),
            Preference.PreferenceItem.TextPreference(
                title = stringResource(R.string.settings_impulse),
                subtitle = impulseSummary(state.impulse),
                showChevron = true,
                onClick = actions.onImpulse,
            ),
            Preference.PreferenceItem.TextPreference(
                title = stringResource(R.string.settings_scenarios),
                subtitle = scenariosSummary(state.scenarios),
                showChevron = true,
                onClick = actions.onScenarios,
            ),
            Preference.PreferenceItem.InfoPreference(title = stringResource(R.string.settings_reports_info)),
        ),
    )
}

@Composable
private fun scenariosSummary(scenarios: ScenariosRow): String {
    val rate = scenarios.rate?.let { stringResource(R.string.settings_scenarios_rate, it) }
        ?: stringResource(R.string.settings_scenarios_default_rate)
    val years = scenarios.years?.let { pluralStringResource(R.plurals.settings_scenarios_years, it, it) }
        ?: stringResource(R.string.settings_scenarios_default_years)
    val growth = stringResource(R.string.settings_scenarios_summary, rate, years)
    return scenarios.goal?.let { stringResource(R.string.settings_scenarios_with_goal, growth, it) } ?: growth
}

@Composable
private fun impulseSummary(impulse: ImpulseRow): String {
    val amount =
        impulse.amount?.let { stringResource(R.string.settings_impulse_amount, it) }
            ?: stringResource(R.string.settings_impulse_auto)
    return impulse.tags?.let { count -> pluralStringResource(R.plurals.settings_impulse_tags, count, amount, count) }
        ?: stringResource(R.string.settings_impulse_default_tags, amount)
}

@Composable
private fun unusualDaysGroup(state: SettingsState, actions: SettingsActions): Preference.PreferenceGroup {
    val rule = state.preferences.unusualDays
    val factors =
        SettingsConstants.UNUSUAL_FACTORS.associateWith {
            stringResource(
                R.string.settings_unusual_factor_entry,
                BigDecimal.valueOf(it).stripTrailingZeros().toPlainString(),
            )
        }
    val limits =
        SettingsConstants.UNUSUAL_MAX_PER_MONTH.associateWith {
            if (it == 0) {
                stringResource(R.string.settings_unusual_off)
            } else {
                pluralStringResource(R.plurals.settings_unusual_max_entry, it, it)
            }
        }
    return Preference.PreferenceGroup(
        title = stringResource(R.string.settings_unusual_days),
        preferenceItems =
        listOf(
            Preference.PreferenceItem.ListPreference(
                title = stringResource(R.string.settings_unusual_max),
                value = rule.maxPerMonth,
                entries = limits,
                onValueChange = actions.onUnusualMax,
                subtitle = limits[rule.maxPerMonth] ?: rule.maxPerMonth.toString(),
            ),
            Preference.PreferenceItem.ListPreference(
                title = stringResource(R.string.settings_unusual_factor),
                value = rule.factor,
                entries = factors,
                onValueChange = actions.onUnusualFactor,
                subtitle =
                factors[rule.factor]
                    ?: stringResource(
                        R.string.settings_unusual_factor_entry,
                        rule.factor.toString(),
                    ),
            ),
            Preference.PreferenceItem.InfoPreference(title = stringResource(R.string.settings_unusual_info)),
        ),
    )
}

@Composable
fun TagsSettingsContent(state: SettingsState, actions: SettingsActions) {
    val prefs = state.preferences
    val counts =
        SettingsConstants.MOST_USED_COUNTS.associateWith {
            pluralStringResource(R.plurals.settings_most_used_entry, it, it)
        }
    val items =
        listOf(
            Preference.PreferenceItem.SwitchPreference(
                title = stringResource(R.string.settings_editable_ids),
                subtitle = stringResource(R.string.settings_editable_ids_summary),
                checked = prefs.modifiableTagIds,
                onCheckedChange = actions.onEditableIds,
            ),
            Preference.PreferenceItem.ListPreference(
                title = stringResource(R.string.settings_most_used),
                value = prefs.mostUsedTagCount,
                entries = counts,
                onValueChange = actions.onMostUsed,
                subtitle =
                counts[prefs.mostUsedTagCount]
                    ?: pluralStringResource(
                        R.plurals.settings_most_used_entry,
                        prefs.mostUsedTagCount,
                        prefs.mostUsedTagCount,
                    ),
            ),
            Preference.PreferenceItem.ListPreference(
                title = stringResource(R.string.settings_payee_tags),
                value = prefs.payeeTagMode,
                entries = payeeTagEntries(),
                entrySummaries = payeeTagSummaries(state.payeeUsualWindow),
                onValueChange = actions.onPayeeTagMode,
            ),
        )
    SettingsPage(stringResource(R.string.settings_tags), actions.onBack, items)
}

@Composable
fun SettingsErrorContent(actions: SettingsActions) {
    SettingsScaffold(stringResource(R.string.settings_title), actions.onBack, null) { padding ->
        ErrorScreen(actions.onRetry, Modifier.padding(padding))
    }
}

@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    items: List<Preference>,
    snackbarHostState: SnackbarHostState? = LocalSnackbarHostState.current,
    modifier: Modifier = Modifier,
) {
    SettingsScaffold(title, onBack, snackbarHostState) { padding ->
        PreferenceScreen(items = items, modifier = Modifier.fillMaxSize().then(modifier), contentPadding = padding)
    }
}

@Composable
internal fun SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    snackbarHostState: SnackbarHostState?,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(title = title, navigateUp = onBack, actions = actions, scrollBehavior = scrollBehavior)
        },
        snackbarHostState = snackbarHostState,
        content = content,
    )
}

private fun ThemeSelection.toChoice(): ThemeChoice = when (this) {
    ThemeSelection.Dynamic -> ThemeChoice.Dynamic
    is ThemeSelection.Preset -> ThemeChoice.Preset(UiThemePreset.valueOf(preset.name))
}

private fun ThemeChoice.toSelection(): ThemeSelection = when (this) {
    ThemeChoice.Dynamic -> ThemeSelection.Dynamic
    is ThemeChoice.Preset -> ThemeSelection.Preset(DomainThemePreset.valueOf(preset.name))
}
