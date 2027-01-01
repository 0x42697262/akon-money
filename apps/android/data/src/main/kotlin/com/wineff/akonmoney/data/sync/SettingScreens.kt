package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.domain.sync.SettingScreen

internal object SettingScreens {
    private val byPrefix: List<Pair<String, SettingScreen>> =
        listOf(
            "akon-money:impulse:" to SettingScreen.Impulse,
            "akon-money:momentum:" to SettingScreen.Momentum,
            "akon-money:scenarios:" to SettingScreen.Scenarios,
            "akon-money:metrics:saved-scenarios" to SettingScreen.Scenarios,
            "akon-money:metrics:projection" to SettingScreen.Projection,
            "akon-money:metrics:compare-tags" to SettingScreen.CompareTags,
            "akon-money:compare-period" to SettingScreen.CompareTags,
            "akon-money:unusual-day" to SettingScreen.UnusualSpending,
            "akon-money:income" to SettingScreen.LifestyleInflation,
            "akon-money:main-currency" to SettingScreen.Currency,
            "akon-money:add-currencies" to SettingScreen.Currency,
            "akon-money:online-rates" to SettingScreen.Currency,
            "akon-money.categories" to SettingScreen.Tags,
            "akon-money:tag-" to SettingScreen.Tags,
            "akon-money:recent-colors" to SettingScreen.Tags,
            "akon-money:dashboard:" to SettingScreen.Insights,
            "akon-money:insights-" to SettingScreen.Insights,
            "akon-money:scan-" to SettingScreen.Settings,
            "akon-money:csv-presets" to SettingScreen.CsvExport,
        )

    private val settingsKeys: Set<String> =
        setOf(
            "akon-money.showTransactionIds",
            "akon-money.modifiableTagIds",
            "akon-money:theme-mode:v1",
            "akon-money:theme-preset:v1",
            "akon-money:pure-black:v1",
            "akon-money:dynamic-color:v1",
            "akon-money:home-start-page:v1",
            "akon-money:history-start-page:v1",
            "akon-money:home-last-page:v1",
            "akon-money:history-last-page:v1",
            "akon-money:sync-schedule:v1",
            "akon-money:week-start:v1",
            "akon-money:most-used-tags:v1",
            "akon-money:swipe-delete:v1",
            "akon-money:row-style:v1",
            "akon-money:empty-note-mode:v1",
            "akon-money:empty-note-text:v1",
            "akon-money:history-group:v1",
            "akon-money:header-tap-filter:v1",
            "akon-money:repeat-label:v1",
            "akon-money:chart-select-mode:v1",
            "akon-money:breakdown-group:v1",
            "akon-money:add-button-style:v1",
            "akon-money:payee-tag-mode:v1",
        )

    fun of(key: String): SettingScreen? = byPrefix.firstOrNull { (prefix, _) -> key.startsWith(prefix) }?.second
        ?: SettingScreen.Settings.takeIf { key in settingsKeys }
}
