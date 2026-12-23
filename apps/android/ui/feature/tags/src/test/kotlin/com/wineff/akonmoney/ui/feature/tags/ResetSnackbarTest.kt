package com.wineff.akonmoney.ui.feature.tags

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
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.LocalViewModelFactory
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.wineff.akonmoney.ui.core.R as CoreR

private const val SNACKBAR_WAIT_MILLIS = 5_000L
private const val SYNTHETIC_REFUSAL = "synthetic refused icon write"
private const val SNACKBAR_ICON = "local_cafe"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class ResetSnackbarTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    private class SwitchingRefusal(delegate: FakePreferencesRepository) : PreferencesRepository by delegate {
        var refusal: DomainError = DomainError.Storage(SYNTHETIC_REFUSAL)

        override suspend fun setTagIcon(tagId: Long, icon: String?): Unit = throw refusal
    }

    private fun TagsViewModel.saveNewTag(name: String) {
        openNew()
        updateForm(TagForm(name = name, icon = SNACKBAR_ICON))
        saveTag()
    }

    private fun showScreen(refusing: SwitchingRefusal): Pair<TagsViewModel, SnackbarHostState> {
        val viewModel = TagsViewModel(SavedStateHandle(), FakeTagRepository(), refusing)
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
                AkonTheme { TagsScreen() }
            }
        }
        return viewModel to snackbars
    }

    @Test
    fun `only unreadable tag icons offer Reset, and tapping it opens the reset confirmation`() {
        val refusing = SwitchingRefusal(FakePreferencesRepository())
        val (viewModel, snackbars) = showScreen(refusing)

        composeRule.runOnIdle { viewModel.saveNewTag("Milk tea") }
        composeRule.waitUntil(SNACKBAR_WAIT_MILLIS) { snackbars.currentSnackbarData != null }
        assertNull(snackbars.currentSnackbarData?.visuals?.actionLabel)
        composeRule.runOnIdle { snackbars.currentSnackbarData?.dismiss() }

        refusing.refusal = DomainError.StoredValueMalformed(SYNTHETIC_REFUSAL)
        composeRule.runOnIdle { viewModel.saveNewTag("Barley tea") }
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

        composeRule.runOnIdle { viewModel.saveNewTag("Milk tea") }
        composeRule.waitUntil(SNACKBAR_WAIT_MILLIS) { snackbars.currentSnackbarData?.visuals?.actionLabel != null }
        composeRule.runOnIdle { snackbars.currentSnackbarData?.dismiss() }
        composeRule.waitForIdle()

        assertTrue(composeRule.onAllNodesWithTag(TestTags.RESET_SETTING_DIALOG).fetchSemanticsNodes().isEmpty())
        assertNull(viewModel.state.value.dialog)
    }
}
