package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private val MIN_TOUCH_TARGET = 48.dp

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class TouchTargetTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the breakdown grouping toggle is at least 48 dp tall`() {
        composeRule.setContent {
            AkonTheme { BreakdownPage(sampleState().breakdown, HomeActions(), PaddingValues()) }
        }

        GroupBy.entries.forEach { group ->
            composeRule
                .onNodeWithTag(TestTags.HOME_GROUP_PREFIX + group.name.lowercase())
                .assertHeightIsAtLeast(MIN_TOUCH_TARGET)
        }
    }
}
