package com.wineff.akonmoney.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import com.wineff.akonmoney.AppContainer
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.RouteExtras
import com.wineff.akonmoney.ui.feature.editor.add.AddViewModel
import com.wineff.akonmoney.ui.feature.editor.edit.EditViewModel
import com.wineff.akonmoney.ui.feature.history.HistoryViewModel
import com.wineff.akonmoney.ui.feature.home.HomeViewModel
import com.wineff.akonmoney.ui.feature.more.MoreViewModel
import com.wineff.akonmoney.ui.feature.more.income.IncomeViewModel
import com.wineff.akonmoney.ui.feature.settings.SettingsViewModel
import com.wineff.akonmoney.ui.feature.settings.advanced.AdvancedViewModel
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogViewModel
import com.wineff.akonmoney.ui.feature.tags.TagsViewModel
import java.time.Clock

class AppViewModelFactory(private val container: AppContainer, private val clock: Clock) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        val route = extras[RouteExtras.ROUTE]
        val viewModel: ViewModel =
            when (modelClass) {
                HomeViewModel::class.java -> home()
                AddViewModel::class.java -> add(extras, route as? Route.AddExpense ?: Route.AddExpense())
                EditViewModel::class.java -> edit(extras, route)
                HistoryViewModel::class.java -> history(extras)
                TagsViewModel::class.java -> TagsViewModel(container.tags, container.preferences)
                MoreViewModel::class.java -> MoreViewModel(container.expenses, container.tags, container.preferences)
                IncomeViewModel::class.java -> IncomeViewModel(container.preferences, container.currency)
                SettingsViewModel::class.java -> SettingsViewModel(container.preferences)
                AdvancedViewModel::class.java -> AdvancedViewModel(container.backup, container.debugLog)
                DebugLogViewModel::class.java -> DebugLogViewModel(container.debugLog)
                else -> error("No factory for ${modelClass.name}")
            }
        return modelClass.cast(viewModel) ?: error("Factory produced the wrong type for ${modelClass.name}")
    }

    private fun home() = HomeViewModel(
        expenses = container.expenses,
        reports = container.reports,
        preferences = container.preferences,
        currency = container.currency,
        backup = container.backup,
        clock = clock,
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
