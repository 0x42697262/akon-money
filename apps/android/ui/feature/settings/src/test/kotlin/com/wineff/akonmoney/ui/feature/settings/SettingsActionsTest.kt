package com.wineff.akonmoney.ui.feature.settings

import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.RouteNavigator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsActionsTest {
    private val routes = mutableListOf<Route>()
    private val navigator =
        object : RouteNavigator {
            override fun navigate(route: Route) {
                routes += route
            }

            override fun back() = Unit
        }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the Momentum row opens the report with its Adjust sheet`() {
        val viewModel = SettingsViewModel(FakePreferencesRepository(), FakeCurrencyRepository(), FakeTagRepository())

        settingsActions(viewModel, navigator).onMomentum()

        assertEquals(listOf<Route>(Route.Momentum(adjust = true)), routes)
    }

    @Test
    fun `the Impulse row opens the report with its Adjust sheet`() {
        val viewModel = SettingsViewModel(FakePreferencesRepository(), FakeCurrencyRepository(), FakeTagRepository())

        settingsActions(viewModel, navigator).onImpulse()

        assertEquals(listOf<Route>(Route.Impulse(adjust = true)), routes)
    }

    @Test
    fun `the Scenarios row opens the report with its Adjust sheet`() {
        val viewModel = SettingsViewModel(FakePreferencesRepository(), FakeCurrencyRepository(), FakeTagRepository())

        settingsActions(viewModel, navigator).onScenarios()

        assertEquals(listOf<Route>(Route.Scenarios(adjust = true)), routes)
    }
}
