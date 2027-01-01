package com.wineff.akonmoney.shell

import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.repository.LogLevel
import com.wineff.akonmoney.ui.core.navigation.Route

private const val UI_SERVICE = "ui"
private const val SCREEN_OPEN_EVENT = "screen_open"
private const val SCREEN_FIELD = "screen"

object ScreenNames {
    const val HOME = "home"
    const val HISTORY = "history"
    const val INSIGHTS = "insights"
    const val MORE = "more"
    const val TAGS = "tags"
    const val SETTINGS = "settings"
    const val SETTINGS_APPEARANCE = "settings_appearance"
    const val SETTINGS_GENERAL = "settings_general"
    const val SETTINGS_TAGS = "settings_tags"
    const val SETTINGS_ADVANCED = "settings_advanced"
    const val SETTINGS_CURRENCY = "settings_currency"
    const val SETTINGS_SYNC = "settings_sync"
    const val DEBUG_LOG = "debug_log"
    const val LIFESTYLE_INFLATION = "lifestyle_inflation"
    const val PROJECTION = "projection"
    const val COMPARE_TAGS = "compare_tags"
    const val UNUSUAL_SPENDING = "unusual_spending"
    const val ABOUT = "about"
    const val BACKUP = "backup"
    const val CSV_EXPORT = "csv_export"
    const val NEEDS_DATE = "needs_date"
    const val ADD_EXPENSE = "add_expense"
    const val EDIT_EXPENSE = "edit_expense"
    const val NEW_EXPENSE_FORM = "new_expense_form"
    const val INSIGHT_DETAIL = "insight_detail"
    const val MOMENTUM = "momentum"
    const val IMPULSE = "impulse"
    const val SCENARIOS = "scenarios"
    const val SYNC = "sync"
    const val SYNC_CREATE_ACCOUNT = "sync_create_account"
    const val SYNC_CHANGE_PASSPHRASE = "sync_change_passphrase"
    const val SYNC_RESET_SERVER = "sync_reset_server"
    const val SYNC_SIGN_IN = "sync_sign_in"
    const val SYNC_RECOVER = "sync_recover"
    const val SETTINGS_SCANNING = "settings_scanning"
    const val ADD_CHOOSER = "add_chooser"
    const val SCAN_SOURCE = "scan_source"
    const val SCAN_CAPTURE = "scan_capture"
    const val SCAN_PROCESSING = "scan_processing"
    const val SCAN_REVIEW = "scan_review"
}

private val screenNames: Map<Route, String> =
    mapOf(
        Route.Home to ScreenNames.HOME,
        Route.History to ScreenNames.HISTORY,
        Route.Insights to ScreenNames.INSIGHTS,
        Route.More to ScreenNames.MORE,
        Route.Tags to ScreenNames.TAGS,
        Route.Settings to ScreenNames.SETTINGS,
        Route.SettingsAppearance to ScreenNames.SETTINGS_APPEARANCE,
        Route.SettingsGeneral to ScreenNames.SETTINGS_GENERAL,
        Route.SettingsTags to ScreenNames.SETTINGS_TAGS,
        Route.SettingsAdvanced to ScreenNames.SETTINGS_ADVANCED,
        Route.SettingsCurrency to ScreenNames.SETTINGS_CURRENCY,
        Route.SettingsSync to ScreenNames.SETTINGS_SYNC,
        Route.DebugLog to ScreenNames.DEBUG_LOG,
        Route.LifestyleInflation to ScreenNames.LIFESTYLE_INFLATION,
        Route.Projection to ScreenNames.PROJECTION,
        Route.CompareTags to ScreenNames.COMPARE_TAGS,
        Route.UnusualSpending to ScreenNames.UNUSUAL_SPENDING,
        Route.About to ScreenNames.ABOUT,
        Route.Backup to ScreenNames.BACKUP,
        Route.CsvExport to ScreenNames.CSV_EXPORT,
        Route.NeedsDate to ScreenNames.NEEDS_DATE,
        Route.Sync to ScreenNames.SYNC,
        Route.SyncCreateAccount to ScreenNames.SYNC_CREATE_ACCOUNT,
        Route.SyncChangePassphrase to ScreenNames.SYNC_CHANGE_PASSPHRASE,
        Route.SyncResetServer to ScreenNames.SYNC_RESET_SERVER,
        Route.SettingsScanning to ScreenNames.SETTINGS_SCANNING,
        Route.AddChooser to ScreenNames.ADD_CHOOSER,
        Route.ScanSourceChooser to ScreenNames.SCAN_SOURCE,
        Route.ScanProcessing to ScreenNames.SCAN_PROCESSING,
        Route.ScanReview to ScreenNames.SCAN_REVIEW,
    )

fun screenName(route: Route): String = when (route) {
    is Route.AddExpense -> ScreenNames.ADD_EXPENSE
    is Route.EditExpense -> ScreenNames.EDIT_EXPENSE
    is Route.NewExpenseForm -> ScreenNames.NEW_EXPENSE_FORM
    is Route.HistoryFiltered -> ScreenNames.HISTORY
    is Route.InsightDetail -> ScreenNames.INSIGHT_DETAIL
    is Route.Momentum -> ScreenNames.MOMENTUM
    is Route.Impulse -> ScreenNames.IMPULSE
    is Route.Scenarios -> ScreenNames.SCENARIOS
    is Route.SyncSignIn -> ScreenNames.SYNC_SIGN_IN
    is Route.SyncRecover -> ScreenNames.SYNC_RECOVER
    is Route.ScanCapture -> ScreenNames.SCAN_CAPTURE
    else -> screenNames.getValue(route)
}

fun logScreenOpen(log: DebugLogRepository, route: Route) =
    log.record(LogLevel.Info, UI_SERVICE, SCREEN_OPEN_EVENT, mapOf(SCREEN_FIELD to screenName(route)))
