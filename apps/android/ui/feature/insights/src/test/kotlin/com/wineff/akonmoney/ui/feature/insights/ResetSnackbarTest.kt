package com.wineff.akonmoney.ui.feature.insights

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.LocalViewModelFactory
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.insights.impulse.EMPTY_IMPULSE
import com.wineff.akonmoney.ui.feature.insights.momentum.EMPTY_MOMENTUM
import com.wineff.akonmoney.ui.feature.insights.scenarios.FakeScenariosRepository
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.wineff.akonmoney.ui.core.R as CoreR

private val SNACKBAR_CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-14T04:00:00Z"), ZoneId.of("Asia/Manila"))
private const val SNACKBAR_WAIT_MILLIS = 5_000L
private const val SYNTHETIC_REFUSAL = "synthetic refused group-by write"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class ResetSnackbarTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    private class SwitchingRefusal(delegate: FakePreferencesRepository) : PreferencesRepository by delegate {
        var refusal: DomainError = DomainError.Storage(SYNTHETIC_REFUSAL)

        override suspend fun setInsightsGroupBy(groupBy: GroupBy): Unit = throw refusal
    }

    private fun showScreen(refusing: SwitchingRefusal): Pair<InsightsViewModel, SnackbarHostState> {
        val viewModel =
            InsightsViewModel(
                SavedStateHandle(),
                FakeReportRepository(),
                refusing,
                ReportSources(
                    FakeIncomeRepository(),
                    FakeReportPreviewRepository(FakeProjectionRepository(), FakeUnusualRepository()),
                    FakeCompareRepository(),
                    FakeTagRepository(),
                    FakeMomentumRepository(reportOf = { EMPTY_MOMENTUM }),
                    FakeImpulseRepository(reportOf = { EMPTY_IMPULSE }),
                    FakeScenariosRepository(),
                ),
                FakeCurrencyRepository(),
                SNACKBAR_CLOCK,
            )
        val factory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T =
                    checkNotNull(modelClass.cast(viewModel))
            }
        val snackbars = SnackbarHostState()
        composeRule.setContent {
            CompositionLocalProvider(
                LocalViewModelFactory provides factory,
                LocalSnackbarHostState provides snackbars,
            ) {
                AkonTheme { InsightsScreen() }
            }
        }
        return viewModel to snackbars
    }

    @Test
    fun `only an unreadable filter offers Reset, and tapping it opens the reset confirmation`() {
        val refusing = SwitchingRefusal(FakePreferencesRepository())
        val (viewModel, snackbars) = showScreen(refusing)

        composeRule.runOnIdle { viewModel.setGroupBy(GroupBy.Tag) }
        composeRule.waitUntil(SNACKBAR_WAIT_MILLIS) { snackbars.currentSnackbarData != null }
        assertNull(snackbars.currentSnackbarData?.visuals?.actionLabel)
        composeRule.runOnIdle { snackbars.currentSnackbarData?.dismiss() }

        refusing.refusal = DomainError.StoredValueMalformed(SYNTHETIC_REFUSAL)
        composeRule.runOnIdle { viewModel.setGroupBy(GroupBy.Tag) }
        composeRule.waitUntil(SNACKBAR_WAIT_MILLIS) { snackbars.currentSnackbarData?.visuals?.actionLabel != null }
        composeRule.onNodeWithText(resources.getString(CoreR.string.action_reset)).performClick()

        composeRule.waitUntil(SNACKBAR_WAIT_MILLIS) {
            composeRule.onAllNodesWithTag(TestTags.RESET_SETTING_DIALOG).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `dismissing the Reset snackbar opens no confirmation`() {
        val refusing = SwitchingRefusal(FakePreferencesRepository())
        refusing.refusal = DomainError.StoredValueMalformed(SYNTHETIC_REFUSAL)
        val (viewModel, snackbars) = showScreen(refusing)

        composeRule.runOnIdle { viewModel.setGroupBy(GroupBy.Tag) }
        composeRule.waitUntil(SNACKBAR_WAIT_MILLIS) { snackbars.currentSnackbarData?.visuals?.actionLabel != null }
        composeRule.runOnIdle { snackbars.currentSnackbarData?.dismiss() }
        composeRule.waitForIdle()

        assertTrue(composeRule.onAllNodesWithTag(TestTags.RESET_SETTING_DIALOG).fetchSemanticsNodes().isEmpty())
        assertNull(viewModel.state.value.dialog)
    }
}
