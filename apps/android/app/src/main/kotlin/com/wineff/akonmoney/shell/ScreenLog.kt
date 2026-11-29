package com.wineff.akonmoney.shell

import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.repository.LogLevel
import com.wineff.akonmoney.ui.core.navigation.Route

private const val UI_SERVICE = "ui"
private const val SCREEN_OPEN_EVENT = "screen_open"
private const val SCREEN_FIELD = "screen"

private val screenNames: Map<Route, String> =
    mapOf(
        Route.Home to "home",
        Route.History to "history",
        Route.Insights to "insights",
        Route.More to "more",
        Route.Tags to "tags",
        Route.Settings to "settings",
        Route.SettingsAppearance to "settings_appearance",
        Route.SettingsGeneral to "settings_general",
        Route.SettingsTags to "settings_tags",
        Route.SettingsAdvanced to "settings_advanced",
        Route.SettingsCurrency to "settings_currency",
        Route.DebugLog to "debug_log",
        Route.LifestyleInflation to "lifestyle_inflation",
        Route.Projection to "projection",
        Route.CompareTags to "compare_tags",
        Route.UnusualSpending to "unusual_spending",
        Route.About to "about",
        Route.Backup to "backup",
    )

fun screenName(route: Route): String = when (route) {
    is Route.AddExpense -> "add_expense"
    is Route.EditExpense -> "edit_expense"
    is Route.NewExpenseForm -> "new_expense_form"
    is Route.HistoryFiltered -> "history"
    is Route.InsightDetail -> "insight_detail"
    else -> screenNames.getValue(route)
}

fun logScreenOpen(log: DebugLogRepository, route: Route) =
    log.record(LogLevel.Info, UI_SERVICE, SCREEN_OPEN_EVENT, mapOf(SCREEN_FIELD to screenName(route)))
