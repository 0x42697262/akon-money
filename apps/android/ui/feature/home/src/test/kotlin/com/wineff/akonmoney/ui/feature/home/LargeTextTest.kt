package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.testing.textOverflows
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val LARGE_TEXT_SCALE = 2f
private val CHANGE_VALUE = Regex("""^[+\u2212-]\d+%$""")

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h1600dp-xhdpi", fontScale = LARGE_TEXT_SCALE)
class LargeTextTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `breakdown change percentages are not clipped at 200 percent text`() {
        composeRule.setContent { AkonTheme { BreakdownPage(sampleState().breakdown, HomeActions(), PaddingValues()) } }

        val changes =
            composeRule.onAllNodes(
                useUnmergedTree = true,
                matcher =
                SemanticsMatcher("a change value") { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { CHANGE_VALUE.matches(it.text) }
                },
            )
        val count = changes.fetchSemanticsNodes().size
        assertTrue(count > 0)
        repeat(count) { index ->
            val node = changes[index]
            val text = node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            assertFalse(node.textOverflows(singleLine = false), "$text is clipped")
        }
    }
}
