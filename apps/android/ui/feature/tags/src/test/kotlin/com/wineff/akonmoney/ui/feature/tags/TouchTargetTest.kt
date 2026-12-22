package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onParent
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.MaterialSymbolTable
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertTrue

private val MIN_TOUCH_TARGET = 48.dp
private const val ICON_QUERY = "cof"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class TouchTargetTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `icon picker cells are at least 48 dp in both directions`() {
        val table =
            MaterialSymbolTable.parse(File("../../core/src/main/res/raw/material_symbols_codepoints.txt").readText())
        composeRule.setContent {
            AkonTheme { IconPickerContent(TagForm(), IconPickerState(query = ICON_QUERY), table, TagsActions()) }
        }

        val cells =
            composeRule.onAllNodes(
                useUnmergedTree = true,
                matcher =
                SemanticsMatcher("icon cell") { node ->
                    node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(TestTags.ICON_PICKER_ITEM_PREFIX) ==
                        true
                },
            )
        val count = cells.fetchSemanticsNodes().size
        assertTrue(count > 0)
        repeat(count) { index ->
            cells[index].onParent().assertHeightIsAtLeast(MIN_TOUCH_TARGET).assertWidthIsAtLeast(MIN_TOUCH_TARGET)
        }
    }
}
