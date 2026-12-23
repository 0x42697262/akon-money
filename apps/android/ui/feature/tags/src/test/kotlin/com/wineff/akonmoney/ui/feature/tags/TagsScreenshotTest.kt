package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.color.ColorMath
import com.wineff.akonmoney.domain.color.Hsv
import com.wineff.akonmoney.domain.color.Rgb
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.preferences.PreferenceDefaults
import com.wineff.akonmoney.ui.core.icons.IconGroup
import com.wineff.akonmoney.ui.core.icons.LocalMaterialSymbols
import com.wineff.akonmoney.ui.core.icons.LocalTagIcons
import com.wineff.akonmoney.ui.core.icons.MaterialSymbolTable
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

internal val SYMBOLS =
    MaterialSymbolTable.parse(File("../../core/src/main/res/raw/material_symbols_codepoints.txt").readText())

private val MOCKUP_ORDER = listOf(0L, 3, 1)

internal fun sampleState(): TagsState {
    val categories = orderedCategories(PreferenceDefaults.categories, SAMPLE_TAGS)
    val counts = SAMPLE_TAGS.groupingBy { it.category }.eachCount()
    return TagsState(
        load = LoadState.Content,
        sections = tagSections(SAMPLE_TAGS, categories, MOCKUP_ORDER, SAMPLE_USAGE),
        categories = categories.map { CategoryInfo(it, counts[it] ?: 0) },
        tagCount = SAMPLE_TAGS.size,
    )
}

internal val COFFEE_FORM =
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
                    error = TagFormError.Store(ErrorCode.TagNameTaken),
                ),
                categories = sampleState().categories,
                actions = TagsActions(),
            )
        }
    }

    @Test
    fun iconPicker() = capture("t056-icon-picker") {
        Surface {
            IconPickerContent(
                form = COFFEE_FORM.copy(icon = "coffee"),
                picker = IconPickerState(query = "cof"),
                table = SYMBOLS,
                actions = TagsActions(),
            )
        }
    }

    @Test
    fun iconPickerGroup() = capture("t056-icon-picker-food") {
        Surface {
            IconPickerContent(
                form = COFFEE_FORM,
                picker = IconPickerState(group = IconGroup.Food),
                table = SYMBOLS,
                actions = TagsActions(),
            )
        }
    }

    @Test
    fun tagsWithCustomIcon() = capture("t056-tags-custom-icon") {
        CompositionLocalProvider(
            LocalMaterialSymbols provides SYMBOLS,
            LocalTagIcons provides mapOf(COFFEE.id to "coffee_maker", GROCERY.id to "shopping_basket"),
        ) {
            TagsContent(state = sampleState(), actions = TagsActions(), snackbarHostState = SnackbarHostState())
        }
    }

    @Test
    fun tagEditorCustomIcon() = capture("t056-tag-editor-icon") {
        CompositionLocalProvider(LocalMaterialSymbols provides SYMBOLS) {
            Surface {
                TagEditorContent(
                    form = COFFEE_FORM.copy(icon = "coffee_maker"),
                    categories = sampleState().categories,
                    actions = TagsActions(),
                )
            }
        }
    }

    @Test
    fun tagEditorRecentColors() = capture("t074-tag-editor-recent-colors") {
        Surface {
            TagEditorContent(
                form = COFFEE_FORM.copy(color = "#7A1FA2"),
                categories = sampleState().categories,
                actions = TagsActions(),
                recentColors = listOf("#0F766E", "#FF9500", "#E11D48"),
            )
        }
    }

    @Test
    fun colorPickerGrid() = capture("t074-color-picker-grid") {
        Surface { ColorPickerContent(COFFEE_FORM, picker(ColorMath.grid()[6][2], ColorSegment.Grid), TagsActions()) }
    }

    @Test
    fun colorPickerSpectrum() = capture("t074-color-picker-spectrum") {
        Surface {
            ColorPickerContent(
                COFFEE_FORM,
                ColorPickerState.of("#2B6FF0").dragging(Hsv(200f, 0.7f, 0.8f)).copy(segment = ColorSegment.Spectrum),
                TagsActions(),
            )
        }
    }

    @Test
    fun colorPickerSliders() = capture("t074-color-picker-sliders") {
        Surface { ColorPickerContent(COFFEE_FORM, picker(Rgb(255, 149, 0), ColorSegment.Sliders), TagsActions()) }
    }

    @Test
    fun colorPickerInvalidHex() = capture("t074-color-picker-invalid-hex") {
        Surface {
            ColorPickerContent(
                TagForm(),
                picker(Rgb(255, 149, 0), ColorSegment.Sliders).typing("#FF95"),
                TagsActions(),
            )
        }
    }

    private fun picker(rgb: Rgb, segment: ColorSegment): ColorPickerState =
        ColorPickerState.of(TagsConstants.DEFAULT_COLOR).picking(rgb).copy(segment = segment)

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
