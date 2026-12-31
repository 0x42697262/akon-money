package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val LARGE_TEXT_SCALE = 2f
private const val FULL_LIST_QUALIFIERS = "w360dp-h2700dp-xhdpi"
private const val FOOD = "Food"
private const val TRANSPORT = "Transport"
private const val HOUSING = "Housing & Bills"
private const val SHOPPING = "Shopping"
private const val HEALTH = "Health"
private const val FUN = "Fun"
private const val OTHER = "Other"
private const val TRANSFERS = "Transfers"

private val NEW_INSTALL_CATEGORIES = listOf(FOOD, TRANSPORT, HOUSING, SHOPPING, HEALTH, FUN, OTHER, TRANSFERS)

private val NEW_INSTALL_TAGS =
    listOf(
        Tag(0, "Groceries", "#FF9500", FOOD, false),
        Tag(1, "Dining Out", "#FF9500", FOOD, false),
        Tag(2, "Coffee & Snacks", "#FF9500", FOOD, false),
        Tag(3, "Food Delivery", "#FF9500", FOOD, false),
        Tag(10, "Public Transit", "#2B6FF0", TRANSPORT, false),
        Tag(11, "Taxi & Ride-hailing", "#2B6FF0", TRANSPORT, false),
        Tag(12, "Fuel", "#2B6FF0", TRANSPORT, false),
        Tag(13, "Parking & Tolls", "#2B6FF0", TRANSPORT, false),
        Tag(20, "Rent", "#30B0C7", HOUSING, false),
        Tag(21, "Electricity", "#30B0C7", HOUSING, false),
        Tag(22, "Water", "#30B0C7", HOUSING, false),
        Tag(23, "Internet", "#30B0C7", HOUSING, false),
        Tag(24, "Phone", "#30B0C7", HOUSING, false),
        Tag(30, "Clothes", "#AF52DE", SHOPPING, false),
        Tag(31, "Electronics", "#AF52DE", SHOPPING, false),
        Tag(32, "Household", "#AF52DE", SHOPPING, false),
        Tag(33, "Gifts", "#AF52DE", SHOPPING, false),
        Tag(40, "Medicine", "#FF3B30", HEALTH, false),
        Tag(41, "Doctor", "#FF3B30", HEALTH, false),
        Tag(42, "Personal Care", "#FF3B30", HEALTH, false),
        Tag(50, "Entertainment", "#FF2D55", FUN, false),
        Tag(51, "Subscriptions", "#FF2D55", FUN, false),
        Tag(52, "Travel", "#FF2D55", FUN, false),
        Tag(60, "Education", "#8E8E93", OTHER, false),
        Tag(61, "Fees", "#8E8E93", OTHER, false),
        Tag(62, "Miscellaneous", "#8E8E93", OTHER, false),
        Tag(70, "Savings", "#5856D6", TRANSFERS, true),
        Tag(71, "Investments", "#5856D6", TRANSFERS, true),
        Tag(72, "Card Payment", "#5856D6", TRANSFERS, true),
        Tag(73, "Loan Payment", "#5856D6", TRANSFERS, true),
    )

internal fun newInstallState(): TagsState {
    val categories = orderedCategories(NEW_INSTALL_CATEGORIES, NEW_INSTALL_TAGS)
    val counts = NEW_INSTALL_TAGS.groupingBy { it.category }.eachCount()
    return TagsState(
        load = LoadState.Content,
        sections = tagSections(NEW_INSTALL_TAGS, categories, emptyList(), emptyMap()),
        categories = categories.map { CategoryInfo(it, counts[it] ?: 0) },
        tagCount = NEW_INSTALL_TAGS.size,
    )
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class TagsDefaultsScreenshotTest {
    @Test
    fun newInstallTags() = capture("tags-new-install-light") {
        TagsContent(state = newInstallState(), actions = TagsActions(), snackbarHostState = SnackbarHostState())
    }

    @Test
    @Config(qualifiers = FULL_LIST_QUALIFIERS)
    fun newInstallTagsFullList() = capture("tags-new-install-full-light") {
        TagsContent(state = newInstallState(), actions = TagsActions(), snackbarHostState = SnackbarHostState())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE)
    fun newInstallTagsLargeText() = capture("tags-new-install-font-200") {
        TagsContent(state = newInstallState(), actions = TagsActions(), snackbarHostState = SnackbarHostState())
    }

    @Test
    fun newInstallCategoryManager() = capture("tags-new-install-categories-light") {
        Surface { CategoryManagerContent(categories = newInstallState().categories, actions = TagsActions()) }
    }

    private fun capture(name: String, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = ThemeMode.Light) { content() }
        }
    }
}
