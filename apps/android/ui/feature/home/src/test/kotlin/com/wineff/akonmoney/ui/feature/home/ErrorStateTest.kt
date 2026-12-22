package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.LocalViewModelFactory
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import kotlinx.coroutines.flow.Flow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals

private val ERROR_TODAY: LocalDate = LocalDate.of(2026, 11, 14)
private val ERROR_CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-14T10:00:00Z"), ZoneOffset.UTC)
private const val WAIT_MILLIS = 5_000L

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class ErrorStateTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the error state shows the error screen and its retry calls back`() {
        var retries = 0
        composeRule.setContent {
            AkonTheme {
                HomeContent(
                    state = HomeState(today = ERROR_TODAY, load = LoadState.Error),
                    pagerState = rememberPagerState { HomePage.entries.size },
                    actions = HomeActions(onRetry = { retries++ }),
                    snackbarHostState = remember { SnackbarHostState() },
                )
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `a failing read on the start tab shows the error screen and retry loads Home`() {
        val failure = FailureSwitch()
        val fake = FakeCurrencyRepository()
        val currency =
            object : CurrencyRepository by fake {
                override fun mainCurrency(): Flow<Currency> = failure.guard(fake.mainCurrency())
            }
        val factory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T = checkNotNull(
                    modelClass.cast(
                        HomeViewModel(
                            SavedStateHandle(),
                            FakeExpenseRepository(),
                            FakeReportRepository(),
                            FakePreferencesRepository(),
                            currency,
                            FakeBackupRepository(),
                            ERROR_CLOCK,
                        ),
                    ),
                )
            }
        composeRule.setContent {
            CompositionLocalProvider(LocalViewModelFactory provides factory) { AkonTheme { HomeScreen() } }
        }
        composeRule.waitUntil(WAIT_MILLIS) {
            composeRule.onAllNodesWithTag(TestTags.ERROR_SCREEN).fetchSemanticsNodes().isNotEmpty()
        }

        failure.failing = false
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()

        composeRule.waitUntil(WAIT_MILLIS) {
            composeRule.onAllNodesWithTag(TestTags.ERROR_SCREEN).fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag(TestTags.HOME_EMPTY).assertIsDisplayed()
    }
}
