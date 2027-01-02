package com.wineff.akonmoney.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import com.wineff.akonmoney.AppContainer
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.RouteExtras
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.feature.backup.BackupViewModel
import com.wineff.akonmoney.ui.feature.backup.csv.CsvExportViewModel
import com.wineff.akonmoney.ui.feature.editor.add.AddViewModel
import com.wineff.akonmoney.ui.feature.editor.edit.EditViewModel
import com.wineff.akonmoney.ui.feature.history.HistoryViewModel
import com.wineff.akonmoney.ui.feature.home.HomeViewModel
import com.wineff.akonmoney.ui.feature.insights.InsightsViewModel
import com.wineff.akonmoney.ui.feature.insights.ReportSources
import com.wineff.akonmoney.ui.feature.insights.compare.CompareViewModel
import com.wineff.akonmoney.ui.feature.insights.drill.DrillViewModel
import com.wineff.akonmoney.ui.feature.insights.impulse.ImpulseViewModel
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationViewModel
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumViewModel
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionViewModel
import com.wineff.akonmoney.ui.feature.insights.scenarios.ScenariosViewModel
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualViewModel
import com.wineff.akonmoney.ui.feature.more.MoreViewModel
import com.wineff.akonmoney.ui.feature.more.needsdate.NeedsDateViewModel
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureViewModel
import com.wineff.akonmoney.ui.feature.scan.capture.cameraAllowed
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingViewModel
import com.wineff.akonmoney.ui.feature.scan.review.ReviewViewModel
import com.wineff.akonmoney.ui.feature.scan.settings.ScanningSettingsViewModel
import com.wineff.akonmoney.ui.feature.settings.SettingsViewModel
import com.wineff.akonmoney.ui.feature.settings.advanced.AdvancedViewModel
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogViewModel
import com.wineff.akonmoney.ui.feature.settings.currency.CurrencySettingsViewModel
import com.wineff.akonmoney.ui.feature.sync.create.CreateAccountViewModel
import com.wineff.akonmoney.ui.feature.sync.hub.SyncViewModel
import com.wineff.akonmoney.ui.feature.sync.passphrase.ChangePassphraseViewModel
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverViewModel
import com.wineff.akonmoney.ui.feature.sync.reset.ResetServerViewModel
import com.wineff.akonmoney.ui.feature.sync.signin.SignInViewModel
import com.wineff.akonmoney.ui.feature.tags.TagsViewModel
import kotlinx.coroutines.flow.map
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
            TagsViewModel::class.java to { extras, _ ->
                TagsViewModel(extras.createSavedStateHandle(), container.tags, container.preferences)
            },
            MoreViewModel::class.java to
                { _, _ ->
                    MoreViewModel(
                        container.expenses,
                        container.tags,
                        container.preferences,
                        container.dateRepair,
                        container.sync,
                    )
                },
            NeedsDateViewModel::class.java to
                { extras, _ -> NeedsDateViewModel(extras.createSavedStateHandle(), container.dateRepair) },
            SettingsViewModel::class.java to { _, _ ->
                SettingsViewModel(
                    container.preferences,
                    container.currency,
                    container.tags,
                    container.scenarios,
                    container.sync,
                )
            },
            CurrencySettingsViewModel::class.java to { extras, _ ->
                CurrencySettingsViewModel(
                    extras.createSavedStateHandle(),
                    container.currency,
                    container.preferences,
                    container.backup,
                )
            },
            AdvancedViewModel::class.java to { _, _ -> AdvancedViewModel(container.backup, container.debugLog) },
            DebugLogViewModel::class.java to { _, _ -> DebugLogViewModel(container.debugLog) },
            BackupViewModel::class.java to { _, _ -> BackupViewModel(container.backup, clock, container.sync) },
            CsvExportViewModel::class.java to { extras, _ ->
                CsvExportViewModel(
                    extras.createSavedStateHandle(),
                    container.csvExport,
                    container.tags,
                    container.preferences.preferences().map { it.categories },
                    clock,
                )
            },
            InsightsViewModel::class.java to { extras, _ ->
                InsightsViewModel(
                    extras.createSavedStateHandle(),
                    container.reports,
                    container.preferences,
                    ReportSources(
                        container.income,
                        container.previews,
                        container.compare,
                        container.tags,
                        container.momentum,
                        container.impulse,
                        container.scenarios,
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
            MomentumViewModel::class.java to { extras, route -> momentum(extras, route) },
            ImpulseViewModel::class.java to { extras, route -> impulse(extras, route) },
            ScenariosViewModel::class.java to { extras, route -> scenarios(extras, route) },
            SyncViewModel::class.java to { extras, _ ->
                SyncViewModel(extras.createSavedStateHandle(), container.sync, clock.zone)
            },
            CreateAccountViewModel::class.java to { extras, _ ->
                CreateAccountViewModel(extras.createSavedStateHandle(), container.sync)
            },
            SignInViewModel::class.java to { extras, route ->
                SignInViewModel(
                    extras.createSavedStateHandle(),
                    container.sync,
                    (route as? Route.SyncSignIn)?.accountName.orEmpty(),
                )
            },
            RecoverViewModel::class.java to { extras, route ->
                RecoverViewModel(
                    extras.createSavedStateHandle(),
                    container.sync,
                    (route as? Route.SyncRecover)?.accountName.orEmpty(),
                )
            },
            ChangePassphraseViewModel::class.java to { extras, _ ->
                ChangePassphraseViewModel(extras.createSavedStateHandle(), container.sync)
            },
            ResetServerViewModel::class.java to { extras, _ ->
                ResetServerViewModel(extras.createSavedStateHandle(), container.sync)
            },
            CaptureViewModel::class.java to { extras, route ->
                CaptureViewModel(
                    extras.createSavedStateHandle(),
                    (route as? Route.ScanCapture)?.source ?: ScanSource.Camera,
                    container.scanImages,
                    container.scanSession,
                    cameraAllowed(checkNotNull(extras[APPLICATION_KEY])),
                    (route as? Route.ScanCapture)?.target,
                )
            },
            ProcessingViewModel::class.java to
                { _, _ -> ProcessingViewModel(container.scanSession, clock, container.scanSettings) },
            ReviewViewModel::class.java to { extras, _ ->
                ReviewViewModel(
                    extras.createSavedStateHandle(),
                    container.scanSession,
                    container.scans,
                    container.scanSettings,
                    container.tags,
                    container.preferences,
                    container.currency,
                    clock,
                )
            },
            ScanningSettingsViewModel::class.java to { _, _ ->
                ScanningSettingsViewModel(container.scanSettings, container.scanSession)
            },
        )

    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        val creator = creators[modelClass] ?: error(FactoryMessages.NO_FACTORY + modelClass.name)
        val viewModel = creator(extras, extras[RouteExtras.ROUTE])
        return modelClass.cast(viewModel) ?: error(FactoryMessages.WRONG_TYPE + modelClass.name)
    }

    private fun home(extras: CreationExtras) = HomeViewModel(
        savedState = extras.createSavedStateHandle(),
        expenses = container.expenses,
        reports = container.reports,
        preferences = container.preferences,
        currency = container.currency,
        backup = container.backup,
        clock = clock,
        sync = container.sync,
    )

    private fun drill(extras: CreationExtras, route: Route?) = DrillViewModel(
        savedState = extras.createSavedStateHandle(),
        drill = (route as? Route.InsightDetail)?.detail ?: error(FactoryMessages.MISSING_DRILL_ROUTE),
        reports = container.reports,
        tags = container.tags,
        currency = container.currency,
        zone = clock.zone,
        today = LocalDate.now(clock),
    )

    private fun momentum(extras: CreationExtras, route: Route?) = MomentumViewModel(
        savedState = extras.createSavedStateHandle(),
        adjust = (route as? Route.Momentum)?.adjust ?: false,
        momentum = container.momentum,
        tags = container.tags,
        preferences = container.preferences,
        currency = container.currency,
        clock = clock,
    )

    private fun impulse(extras: CreationExtras, route: Route?) = ImpulseViewModel(
        savedState = extras.createSavedStateHandle(),
        adjust = (route as? Route.Impulse)?.adjust ?: false,
        impulse = container.impulse,
        tags = container.tags,
        preferences = container.preferences,
        currency = container.currency,
        clock = clock,
    )

    private fun scenarios(extras: CreationExtras, route: Route?) = ScenariosViewModel(
        savedState = extras.createSavedStateHandle(),
        adjust = (route as? Route.Scenarios)?.adjust ?: false,
        scenarios = container.scenarios,
        tags = container.tags,
        preferences = container.preferences,
        currency = container.currency,
    )

    private fun history(extras: CreationExtras) = HistoryViewModel(
        savedState = extras.createSavedStateHandle(),
        expenses = container.expenses,
        tags = container.tags,
        currency = container.currency,
        preferences = container.preferences,
        clock = clock,
        usuallyNext = container.usuallyNext,
    )

    private fun add(extras: CreationExtras, route: Route.AddExpense) = AddViewModel(
        savedState = extras.createSavedStateHandle(),
        seed = route.seed,
        expenses = container.expenses,
        tags = container.tags,
        currencyRepository = container.currency,
        preferences = container.preferences,
        clock = clock,
        target = route.target,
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
        target = (route as? Route.NewExpenseForm)?.target,
    )
}

private object FactoryMessages {
    const val NO_FACTORY = "No factory for "
    const val WRONG_TYPE = "Factory produced the wrong type for "
    const val MISSING_DRILL_ROUTE = "Insight detail needs its route"
}
