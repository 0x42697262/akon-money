package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.runtime.Stable
import com.wineff.akonmoney.domain.preferences.AddButtonStyle
import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.preferences.PayeeTagMode
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import com.wineff.akonmoney.domain.preferences.RowStyle
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.domain.preferences.ThemeMode
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.sync.SyncSchedule

@Stable
class SettingsActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onOpen: (SettingsItem) -> Unit = {},
    val onThemeMode: (ThemeMode) -> Unit = {},
    val onTheme: (ThemeSelection) -> Unit = {},
    val onPureBlack: (Boolean) -> Unit = {},
    val onHomeStart: (StartChoice<HomePage>) -> Unit = {},
    val onHistoryStart: (StartChoice<HistoryPage>) -> Unit = {},
    val onWeekStart: (WeekStart) -> Unit = {},
    val onShowIds: (Boolean) -> Unit = {},
    val onUnusualFactor: (Double) -> Unit = {},
    val onUnusualMax: (Int) -> Unit = {},
    val onEditableIds: (Boolean) -> Unit = {},
    val onMostUsed: (Int) -> Unit = {},
    val onSwipeDelete: (SwipeDelete) -> Unit = {},
    val onMonthlyRange: (MonthlyTotalsRange) -> Unit = {},
    val onRowStyle: (RowStyle) -> Unit = {},
    val onTagIcons: (TagIconsMode) -> Unit = {},
    val onRepeatLabel: (RepeatLabel) -> Unit = {},
    val onChartSelectMode: (ChartSelectMode) -> Unit = {},
    val onAddButtonStyle: (AddButtonStyle) -> Unit = {},
    val onPayeeTagMode: (PayeeTagMode) -> Unit = {},
    val onBreakdownGroupBy: (GroupBy) -> Unit = {},
    val onEmptyNoteMode: (EmptyNoteMode) -> Unit = {},
    val onEmptyNoteText: (String) -> Unit = {},
    val onHeaderTapFilter: (Boolean) -> Unit = {},
    val onMomentum: () -> Unit = {},
    val onImpulse: () -> Unit = {},
    val onScenarios: () -> Unit = {},
    val onSyncSchedule: (SyncSchedule) -> Unit = {},
    val onSyncAccount: () -> Unit = {},
)
