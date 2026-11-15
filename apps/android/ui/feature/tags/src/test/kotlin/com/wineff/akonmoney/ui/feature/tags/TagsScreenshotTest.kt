package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.preferences.PreferenceDefaults
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val MOCKUP_ORDER = listOf(0L, 3, 1)

private fun sampleState(): TagsState {
    val categories = orderedCategories(PreferenceDefaults.categories, SAMPLE_TAGS)
    val counts = SAMPLE_TAGS.groupingBy { it.category }.eachCount()
    return TagsState(
        loading = false,
        sections = tagSections(SAMPLE_TAGS, categories, MOCKUP_ORDER, SAMPLE_USAGE),
        categories = categories.map { CategoryInfo(it, counts[it] ?: 0) },
        tagCount = SAMPLE_TAGS.size,
    )
}

private val COFFEE_FORM =
    TagForm(
        editingId = COFFEE.id,
        name = COFFEE.name,
        category = COFFEE.category,
        color = COFFEE.color,
        idText = COFFEE.id.toString(),
        uses = SAMPLE_USAGE.getValue(COFFEE.id),
    )

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class TagsScreenshotTest {
    @Test
    fun tagsList() = capture("t046-tags-list") {
        TagsContent(state = sampleState(), actions = TagsActions(), snackbarHostState = SnackbarHostState())
    }

    @Test
    fun tagsSearch() = capture("t046-tags-search") {
        val state = sampleState()
        TagsContent(
            state = state.copy(search = "co", sections = state.sections.matching("co")),
            actions = TagsActions(),
            snackbarHostState = SnackbarHostState(),
        )
    }

    @Test
    fun tagEditor() = capture("t046-tag-editor") {
        Surface { TagEditorContent(form = COFFEE_FORM, categories = sampleState().categories, actions = TagsActions()) }
    }

    @Test
    fun tagEditorNewWithErrors() = capture("t046-tag-editor-new") {
        Surface {
            TagEditorContent(
                form =
                TagForm(
                    showId = true,
                    newCategory = "Noodles",
                    customColor = "#12AB",
                    error = TagFormError.Store("a tag with that name already exists"),
                ),
                categories = sampleState().categories,
                actions = TagsActions(),
            )
        }
    }

    @Test
    fun categoryManager() = capture("t046-category-manager") {
        Surface { CategoryManagerContent(categories = sampleState().categories, actions = TagsActions()) }
    }

    private fun capture(name: String, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) { content() }
        }
    }
}
