package com.wineff.akonmoney.ui.feature.scan

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureFailedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private const val GALLERY_WORD = "gallery"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class CaptureFailedTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    fun `the camera failure copy names only the actions the screen offers`() {
        composeRule.setContent {
            AkonTheme { CaptureFailedContent(ScanSource.Camera, null, onRetry = {}, onClose = {}) }
        }

        val text = resources.getString(R.string.capture_failed_take_text)
        composeRule.onNodeWithText(text).assertExists()
        assertFalse(text.contains(GALLERY_WORD, ignoreCase = true), "the screen has no gallery button: $text")
        val buttons =
            composeRule.onAllNodesWithText("", substring = true).fetchSemanticsNodes()
                .filter { hasClickAction().matches(it) }
                .mapNotNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.joinToString() }
        assertEquals(
            listOf(resources.getString(R.string.error_retake), resources.getString(R.string.scan_close)),
            buttons,
        )
    }
}
