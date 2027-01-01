package com.wineff.akonmoney.ui.core.components.tagpicker

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties.StateDescription
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

private val COFFEE = Tag(1, "Coffee", "#FF9500", "Food", false)
private val DAILY = Tag(2, "Daily Food", "#FF9500", "Food", false)
private val GROCERIES = Tag(3, "Groceries", "#FF9500", "Food", false)
private val POWER = Tag(4, "Electricity", "#30B0C7", "Bills", false)
private val INTERNET = Tag(5, "Internet", "#30B0C7", "Bills", false)
private val SAVINGS = Tag(6, "Savings", "#34C759", "Transfers", true)
private val GROUPS =
    listOf(
        TagGroup("Food", listOf(COFFEE, DAILY, GROCERIES)),
        TagGroup("Bills", listOf(POWER, INTERNET)),
        TagGroup("Transfers", listOf(SAVINGS)),
    )
private val FILTER = TagPickerState(listOf(DAILY.id, COFFEE.id), excluded = listOf(SAVINGS.id))

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
class TagPickerFilterScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pickerLight() = capture("tag-picker-filter-light", ThemeMode.Light) { Picker() }

    @Test
    fun pickerDark() = capture("tag-picker-filter-dark", ThemeMode.Dark) { Picker() }

    @Test
    @Config(fontScale = 2f)
    fun pickerLargeText() = capture("tag-picker-filter-font-200", ThemeMode.Dark) { Picker() }

    @Test
    fun fieldLight() = capture("tag-field-light", ThemeMode.Light) { Fields() }

    @Test
    fun fieldDark() = capture("tag-field-dark", ThemeMode.Dark) { Fields() }

    @Test
    @Config(fontScale = 2f)
    fun fieldLargeText() = capture("tag-field-font-200", ThemeMode.Light) { Fields() }

    @Test
    fun `a row tap cycles only then hide then off and the legend shows`() {
        composeRule.setContent {
            var state by remember { mutableStateOf(TagPickerState(emptyList())) }
            AkonTheme(themeMode = ThemeMode.Light) {
                TagPickerContent(
                    title = "Filter by tags",
                    groups = GROUPS,
                    state = state,
                    actions = TagPickerActions(onToggle = { state = state.cycle(it) }, onRemove = {
                        state =
                            state.remove(it)
                    }),
                    mode = TagPickMode.Filter,
                )
            }
            Text(text = "state " + state.selected + state.excluded)
        }

        composeRule.onNodeWithTag(TestTags.TAG_PICKER_LEGEND).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TAG_PICKER_ROW_PREFIX + POWER.id).performClick()
        composeRule.onNodeWithText("state [4][]").assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TAG_PICKER_ROW_PREFIX + POWER.id).performClick()
        composeRule.onNodeWithText("state [][4]").assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TAG_PICKER_PINNED_PREFIX + POWER.id).performClick()
        composeRule.onNodeWithText("state [][]").assertIsDisplayed()
    }

    @Test
    fun `the field opens the picker and its chip removes a tag`() {
        var opened = 0
        val removed = mutableListOf<Long>()
        composeRule.setContent {
            AkonTheme(themeMode = ThemeMode.Light) {
                TagField(listOf(COFFEE), listOf(SAVINGS), TagPickMode.Filter, { opened++ }, { removed += it })
            }
        }

        composeRule.onNodeWithTag(TestTags.TAG_FIELD_LEGEND, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.TAG_FIELD_CHOOSE).performClick()
        composeRule.onNodeWithTag(TestTags.TAG_FIELD_CHIP_PREFIX + SAVINGS.id).performClick()

        assertEquals(1, opened)
        assertEquals(listOf(SAVINGS.id), removed)
    }

    @Composable
    private fun Picker() {
        TagPickerContent("Filter by tags", GROUPS, FILTER, TagPickerActions(), mode = TagPickMode.Filter)
    }

    @Composable
    private fun Fields() {
        Column(modifier = Modifier.padding(16.dp)) {
            TagField(listOf(DAILY, COFFEE), listOf(SAVINGS), TagPickMode.Filter, {}, {})
            Text(text = "", modifier = Modifier.padding(8.dp))
            TagField(emptyList(), emptyList(), TagPickMode.Filter, {}, {})
        }
    }

    private fun capture(name: String, mode: ThemeMode, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = mode) {
                Surface(color = MaterialTheme.colorScheme.surface) { content() }
            }
        }
    }

    @Test
    fun `filter rows and chips announce only these, hidden and not selected`() {
        composeRule.setContent {
            var state by remember { mutableStateOf(TagPickerState(emptyList())) }
            AkonTheme(themeMode = ThemeMode.Light) {
                Column {
                    TagField(
                        pickedTags(GROUPS, state),
                        excludedTags(GROUPS, state),
                        TagPickMode.Filter,
                        {},
                        { state = state.remove(it) },
                    )
                    TagPickerContent(
                        title = "Filter by tags",
                        groups = GROUPS,
                        state = state,
                        actions = TagPickerActions(onToggle = { state = state.cycle(it) }),
                        mode = TagPickMode.Filter,
                    )
                }
            }
        }
        val row = TestTags.TAG_PICKER_ROW_PREFIX + POWER.id

        composeRule.onNodeWithTag(row).assert(SemanticsMatcher.expectValue(StateDescription, "Not selected"))
        composeRule.onNodeWithTag(row).performClick()
        composeRule.onNodeWithTag(row).assert(SemanticsMatcher.expectValue(StateDescription, "Only these"))
        composeRule.onNodeWithTag(TestTags.TAG_FIELD_CHIP_PREFIX + POWER.id)
            .assert(SemanticsMatcher.expectValue(StateDescription, "Only these"))
        composeRule.onNodeWithTag(TestTags.TAG_PICKER_PINNED_PREFIX + POWER.id)
            .assert(SemanticsMatcher.expectValue(StateDescription, "Only these"))
        composeRule.onNodeWithTag(row).performClick()
        composeRule.onNodeWithTag(row).assert(SemanticsMatcher.expectValue(StateDescription, "Hidden"))
        composeRule.onNodeWithTag(TestTags.TAG_FIELD_CHIP_PREFIX + POWER.id)
            .assert(SemanticsMatcher.expectValue(StateDescription, "Hidden"))
        composeRule.onNodeWithTag(TestTags.TAG_PICKER_PINNED_PREFIX + POWER.id)
            .assert(SemanticsMatcher.expectValue(StateDescription, "Hidden"))
    }

    @Test
    fun `chips in pick mode announce no filter state`() {
        composeRule.setContent {
            AkonTheme(themeMode = ThemeMode.Light) {
                TagPickerContent("Tags", GROUPS, TagPickerState(listOf(POWER.id)), TagPickerActions())
            }
        }

        composeRule.onNodeWithTag(TestTags.TAG_PICKER_PINNED_PREFIX + POWER.id)
            .assert(SemanticsMatcher.keyNotDefined(StateDescription))
    }
}
