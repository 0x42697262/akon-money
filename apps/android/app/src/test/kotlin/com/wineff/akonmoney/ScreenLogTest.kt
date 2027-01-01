package com.wineff.akonmoney

import com.wineff.akonmoney.shell.screenName
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.navigation.Route
import kotlin.test.Test
import kotlin.test.assertEquals

class ScreenLogTest {
    @Test
    fun `screen keys in the debug log keep their exact names`() {
        val expected =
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
                Route.About to "about",
                Route.Backup to "backup",
                Route.CsvExport to "csv_export",
                Route.NeedsDate to "needs_date",
                Route.AddExpense() to "add_expense",
                Route.EditExpense(7) to "edit_expense",
                Route.NewExpenseForm(ExpenseSeed()) to "new_expense_form",
                Route.HistoryFiltered(HistorySeed()) to "history",
            )

        assertEquals(expected, expected.mapValues { (route, _) -> screenName(route) })
    }

    @Test
    fun `the sync settings page logs its own screen name`() {
        assertEquals("settings_sync", screenName(Route.SettingsSync))
    }

    @Test
    fun `the momentum report logs one screen name with or without the adjust deep link`() {
        assertEquals("momentum", screenName(Route.Momentum()))
        assertEquals("momentum", screenName(Route.Momentum(adjust = true)))
    }

    @Test
    fun `the impulse report logs one screen name with or without the adjust deep link`() {
        assertEquals("impulse", screenName(Route.Impulse()))
        assertEquals("impulse", screenName(Route.Impulse(adjust = true)))
        assertEquals("scenarios", screenName(Route.Scenarios()))
        assertEquals("scenarios", screenName(Route.Scenarios(adjust = true)))
    }
}
