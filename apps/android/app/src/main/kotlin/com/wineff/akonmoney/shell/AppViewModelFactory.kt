package com.wineff.akonmoney.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import com.wineff.akonmoney.AppContainer
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.RouteExtras
import com.wineff.akonmoney.ui.feature.backup.BackupViewModel
import com.wineff.akonmoney.ui.feature.editor.add.AddViewModel
import com.wineff.akonmoney.ui.feature.editor.edit.EditViewModel
import com.wineff.akonmoney.ui.feature.history.HistoryViewModel
import com.wineff.akonmoney.ui.feature.home.HomeViewModel
import com.wineff.akonmoney.ui.feature.insights.InsightsViewModel
import com.wineff.akonmoney.ui.feature.insights.ReportSources
import com.wineff.akonmoney.ui.feature.insights.compare.CompareViewModel
import com.wineff.akonmoney.ui.feature.insights.drill.DrillViewModel
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationViewModel
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionViewModel
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualViewModel
import com.wineff.akonmoney.ui.feature.more.MoreViewModel
import com.wineff.akonmoney.ui.feature.settings.SettingsViewModel
import com.wineff.akonmoney.ui.feature.settings.advanced.AdvancedViewModel
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogViewModel
import com.wineff.akonmoney.ui.feature.settings.currency.CurrencySettingsViewModel
import com.wineff.akonmoney.ui.feature.tags.TagsViewModel
import java.time.Clock
import java.time.LocalDate

class AppViewModelFactory(private val container: AppContainer, private val clock: Clock) : ViewModelProvider.Factory {
    private val creators: Map<Class<out ViewModel>, (CreationExtras, Route?) -> ViewModel> =
        mapOf(
            HomeViewModel::class.java to { extras, _ -> home(extras) },
            AddViewModel::class.java to
                { extras, route -> add(extras, route as? Route.AddExpense ?: Route.AddExpense()) },
            EditViewModel::class.java to { extras, route -> edit(extras, route) },
            HistoryViewModel::class.java to { extras, _ -> history(extras) },
            TagsViewModel::class.java to { _, _ -> TagsViewModel(container.tags, container.preferences) },
            MoreViewModel::class.java to
                { _, _ -> MoreViewModel(container.expenses, container.tags, container.preferences) },
            SettingsViewModel::class.java to { _, _ -> SettingsViewModel(container.preferences) },
            CurrencySettingsViewModel::class.java to { _, _ ->
                CurrencySettingsViewModel(container.currency, container.preferences, container.backup)
            },
            AdvancedViewModel::class.java to { _, _ -> AdvancedViewModel(container.backup, container.debugLog) },
            DebugLogViewModel::class.java to { _, _ -> DebugLogViewModel(container.debugLog) },
            BackupViewModel::class.java to { _, _ -> BackupViewModel(container.backup, clock) },
            InsightsViewModel::class.java to { extras, _ ->
                InsightsViewModel(
                    extras.createSavedStateHandle(),
                    container.reports,
                    container.preferences,
                    ReportSources(
                        container.income,
                        container.projection,
                        container.compare,
                        container.tags,
                        container.unusual,
                    ),
                    container.currency,
                    clock,
                )
            },
            UnusualViewModel::class.java to { extras, _ ->
                UnusualViewModel(
                    extras.createSavedStateHandle(),
                    container.unusual,
                    container.tags,
                    container.currency,
                    clock,
                )
            },
            CompareViewModel::class.java to { extras, _ ->
                CompareViewModel(
                    extras.createSavedStateHandle(),
                    container.compare,
                    container.tags,
                    container.preferences,
                    container.currency,
                    clock,
                )
            },
            ProjectionViewModel::class.java to { extras, _ ->
                ProjectionViewModel(extras.createSavedStateHandle(), container.projection, container.currency, clock)
            },
            InflationViewModel::class.java to { extras, _ ->
                InflationViewModel(
                    extras.createSavedStateHandle(),
                    container.income,
                    container.preferences,
                    container.currency,
                    clock,
                )
            },
            DrillViewModel::class.java to { extras, route -> drill(extras, route) },
        )

    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        val creator = creators[modelClass] ?: error("No factory for ${modelClass.name}")
        val viewModel = creator(extras, extras[RouteExtras.ROUTE])
        return modelClass.cast(viewModel) ?: error("Factory produced the wrong type for ${modelClass.name}")
    }

    private fun home(extras: CreationExtras) = HomeViewModel(
        savedState = extras.createSavedStateHandle(),
        expenses = container.expenses,
        reports = container.reports,
        preferences = container.preferences,
        currency = container.currency,
        backup = container.backup,
        clock = clock,
    )

    private fun drill(extras: CreationExtras, route: Route?) = DrillViewModel(
        savedState = extras.createSavedStateHandle(),
        drill = (route as? Route.InsightDetail)?.detail ?: error("Insight detail needs its route"),
        reports = container.reports,
        tags = container.tags,
        currency = container.currency,
        zone = clock.zone,
        today = LocalDate.now(clock),
    )

    private fun history(extras: CreationExtras) = HistoryViewModel(
        savedState = extras.createSavedStateHandle(),
        expenses = container.expenses,
        tags = container.tags,
        currency = container.currency,
        preferences = container.preferences,
        clock = clock,
    )

    private fun add(extras: CreationExtras, route: Route.AddExpense) = AddViewModel(
        savedState = extras.createSavedStateHandle(),
        seed = route.seed,
        expenses = container.expenses,
        tags = container.tags,
        currencyRepository = container.currency,
        preferences = container.preferences,
        clock = clock,
    )

    private fun edit(extras: CreationExtras, route: Route?) = EditViewModel(
        savedState = extras.createSavedStateHandle(),
        expenseId = (route as? Route.EditExpense)?.expenseId,
        seed = (route as? Route.NewExpenseForm)?.seed,
        expenses = container.expenses,
        tags = container.tags,
        currencyRepository = container.currency,
        preferences = container.preferences,
        clock = clock,
    )
}
