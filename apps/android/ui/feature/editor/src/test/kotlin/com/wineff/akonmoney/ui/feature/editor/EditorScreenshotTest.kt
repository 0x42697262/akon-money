package com.wineff.akonmoney.ui.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.ui.core.components.AdaptiveSheetContent
import com.wineff.akonmoney.ui.core.components.row.LocalRowAppearance
import com.wineff.akonmoney.ui.core.components.row.RowAppearance
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerContent
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.feature.editor.add.AddActions
import com.wineff.akonmoney.ui.feature.editor.add.AddContent
import com.wineff.akonmoney.ui.feature.editor.add.AddState
import com.wineff.akonmoney.ui.feature.editor.edit.EditActions
import com.wineff.akonmoney.ui.feature.editor.edit.EditContent
import com.wineff.akonmoney.ui.feature.editor.edit.EditInfo
import com.wineff.akonmoney.ui.feature.editor.edit.EditState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime

private val TODAY = LocalDate.of(2026, 11, 14)
private val DATE = Tag(4, "Date", "#AF52DE", "Food", false)
private val EATING_OUT = Tag(5, "Eating Out", "#FF9500", "Food", false)
private val SheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
private const val SCRIM_ALPHA = 0.5f
private const val LARGE_TEXT_SCALE = 2f
private const val LARGE_TEXT_QUALIFIERS = "w360dp-h1600dp-xhdpi"
private val KeyboardHeight = 300.dp

private fun repeatItem(note: String, minor: Long, text: String, tag: Tag, mode: RepeatLabel = RepeatLabel.FirstTag) =
    RepeatItem(
        note = note,
        amountMinor = minor,
        currency = PHP,
        amountText = text,
        tags = listOf(tag),
        label = repeatChipLabel(note, listOf(tag), text, mode),
    )

internal fun s3State() = AddState(
    today = TODAY,
    load = LoadState.Content,
    draft =
    Draft(
        expression = "245",
        currency = PHP,
        date = TODAY,
        time = LocalTime.of(12, 31),
        tagIds = listOf(TRANSPORT.id),
        note = "Grab to office",
    ),
    main = PHP,
    amount = AmountPreview.Value(24_500, "₱245.00"),
    dateChoice = DateChoice.Today,
    chipTags = listOf(TRANSPORT, FOOD, COFFEE),
    recent =
    listOf(
        repeatItem("Grab to office", 24_500, "₱245", TRANSPORT),
        repeatItem("Jollibee", 18_900, "₱189", FOOD),
    ),
    canSave = true,
)

private fun s12State() = s3State().copy(
    draft =
    Draft(
        expression = "12.50×2+4",
        currency = USD,
        date = TODAY,
        time = LocalTime.of(19, 40),
        tagIds = listOf(DATE.id),
        note = "Dinner, Tokyo trip",
    ),
    amount = AmountPreview.Value(2_900, "$29.00"),
    showResult = true,
    rate = RateState.Resolved(ExchangeRate("63.813", RateOrigin.Ecb, TODAY)),
    conversion = Conversion("₱1,850.58", "63.813", missing = false),
    chipTags = listOf(EATING_OUT, DATE, COFFEE),
    recent = emptyList(),
)

private const val S14_PREVIEW = "₱2,343.00"

private fun s14Dialog() = EditorDialog.ManualRate(
    currency = AED,
    main = PHP,
    date = TODAY,
    initial = "15.62",
    lastKnown = ExchangeRate("15.58", RateOrigin.Manual, LocalDate.of(2026, 10, 30)),
    amountMinor = 15_000,
    reason = RatePromptReason.NoOnlineRate,
)

internal fun s4State(showIds: Boolean) = EditState(
    today = TODAY,
    load = LoadState.Content,
    draft =
    Draft(
        expression = "245.00",
        currency = PHP,
        date = TODAY,
        time = LocalTime.of(8, 5),
        tagIds = listOf(TRANSPORT.id),
        note = "Grab to office",
    ),
    main = PHP,
    amount = AmountPreview.Value(24_500, "₱245.00"),
    selectedTags = listOf(TRANSPORT),
    info =
    EditInfo(
        id = 2814,
        createdAt = OffsetDateTime.parse("2026-11-14T08:06:00+08:00"),
        updatedAt = OffsetDateTime.parse("2026-11-14T08:10:00+08:00"),
    ),
    showTransactionIds = showIds,
    canSave = true,
)

private val COOKIES = Tag(6, "Cookies", "#FF9500", "Food", false)
private val CONDO = Tag(7, "Condo dues", "#30B0C7", "Bills", false)
private val POWER = Tag(8, "Electricity", "#30B0C7", "Bills", false)
internal val PICKER_GROUPS =
    listOf(
        TagGroup("Food", listOf(COFFEE, COOKIES, FOOD, EATING_OUT)),
        TagGroup("Bills", listOf(CONDO, POWER)),
        TagGroup("Other", listOf(TRANSPORT, DATE)),
    )

private val POWER_BILL = Tag(9, "Electricity", "#30B0C7", "Bills", false)

private fun suggestedAddState() = s3State().copy(
    draft = s3State().draft?.copy(expression = "3120", tagIds = emptyList(), note = "Meralco"),
    amount = AmountPreview.Value(312_000, "₱3,120.00"),
    chipTags = listOf(POWER_BILL, TRANSPORT, FOOD, COFFEE),
    suggestedIds = setOf(POWER_BILL.id),
)

private fun suggestedEditState() = s4State(showIds = false).copy(suggestedTags = listOf(COFFEE, POWER_BILL))

private fun noteRepeatState() = s3State().copy(
    recent =
    listOf(
        repeatItem("Grab to office", 24_500, "₱245", TRANSPORT, RepeatLabel.Note),
        repeatItem("", 9_500, "₱95", FOOD, RepeatLabel.Note),
    ),
)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class EditorScreenshotTest {
    @Test
    fun s3AddSheet() = capture("s3-add-sheet") { Sheet { AddContent(state = s3State(), actions = AddActions()) } }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun s3AddSheetLargeText() = capture("s3-add-sheet-font-200") {
        Sheet { AddContent(state = s3State(), actions = AddActions()) }
    }

    @Test
    fun addSuggested() = capture("add-suggested") {
        Sheet { AddContent(state = suggestedAddState(), actions = AddActions()) }
    }

    @Test
    fun addSuggestedLight() = capture("add-suggested-light", ThemeMode.Light) {
        Sheet { AddContent(state = suggestedAddState(), actions = AddActions()) }
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun addSuggestedLargeText() = capture("add-suggested-200") {
        Sheet { AddContent(state = suggestedAddState(), actions = AddActions()) }
    }

    @Test
    fun editSuggested() = capture("edit-suggested") {
        EditContent(
            state = suggestedEditState(),
            actions = EditActions(),
            snackbarHostState = remember {
                SnackbarHostState()
            },
        )
    }

    @Test
    fun editSuggestedLight() = capture("edit-suggested-light", ThemeMode.Light) {
        EditContent(
            state = suggestedEditState(),
            actions = EditActions(),
            snackbarHostState = remember {
                SnackbarHostState()
            },
        )
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun editSuggestedLargeText() = capture("edit-suggested-200") {
        EditContent(
            state = suggestedEditState(),
            actions = EditActions(),
            snackbarHostState = remember {
                SnackbarHostState()
            },
        )
    }

    @Test
    fun s12AddForeign() = capture("s12-add-currency") {
        Sheet { AddContent(state = s12State(), actions = AddActions()) }
    }

    @Test
    fun s14RatePrompt() = capture("s14-rate-prompt") {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = SCRIM_ALPHA))) {
            ManualRateCard(
                dialog = s14Dialog(),
                preview = S14_PREVIEW,
                actions = EditorDialogActions(),
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
            )
        }
    }

    @Test
    fun s4EditForm() = capture("s4-edit-form") {
        EditContent(
            state = s4State(showIds = true),
            actions = EditActions(),
            snackbarHostState = remember { SnackbarHostState() },
        )
    }

    @Test
    fun s4EditFormMenu() = capture("s4-edit-form-menu") {
        EditContent(
            state = s4State(showIds = false),
            actions = EditActions(),
            snackbarHostState = remember { SnackbarHostState() },
            menuExpanded = true,
        )
    }

    @Test
    fun t075PickerSearch() = capture("t075-tag-picker-search") {
        Sheet {
            TagPickerContent(
                stringResource(R.string.editor_tags),
                PICKER_GROUPS,
                TagPickerState(listOf(COFFEE.id, TRANSPORT.id), query = "co"),
                TagPickerActions(),
            )
        }
    }

    @Test
    fun t075PickerCategory() = capture("t075-tag-picker-category") {
        Sheet {
            TagPickerContent(
                stringResource(R.string.editor_tags),
                PICKER_GROUPS,
                TagPickerState(listOf(FOOD.id), category = "Food"),
                TagPickerActions(),
            )
        }
    }

    @Test
    fun t075PickerAll() = capture("t075-tag-picker-all") {
        Sheet {
            TagPickerContent(
                stringResource(R.string.editor_tags),
                PICKER_GROUPS,
                TagPickerState(emptyList()),
                TagPickerActions(),
            )
        }
    }

    @Test
    fun t075ChipsWithIconsOff() = capture("t075-add-chips-icons-off") {
        CompositionLocalProvider(LocalRowAppearance provides RowAppearance(tagIcons = TagIconsMode.Off)) {
            Sheet { AddContent(state = s3State(), actions = AddActions()) }
        }
    }

    @Test
    fun t075RepeatByNote() = capture("t075-add-repeat-note") {
        Sheet { AddContent(state = noteRepeatState(), actions = AddActions()) }
    }

    @Test
    fun d98PickerAboveKeyboard() = capture("d98-tag-picker-keyboard") {
        KeyboardShown {
            AdaptiveSheetContent(isTabletUi = false, enableImplicitDismiss = true, onDismissRequest = {}) {
                TagPickerContent(
                    stringResource(R.string.editor_tags),
                    PICKER_GROUPS,
                    TagPickerState(listOf(COFFEE.id), query = ""),
                    TagPickerActions(),
                )
            }
        }
    }

    private fun capture(name: String, theme: ThemeMode = ThemeMode.Dark, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = theme) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
            }
        }
    }
}

@Composable
private fun Sheet(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = SCRIM_ALPHA))) {
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter),
            shape = SheetShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) { content() }
    }
}

@Composable
private fun KeyboardShown(content: @Composable () -> Unit) {
    val view = LocalView.current
    val heightPx = with(LocalDensity.current) { KeyboardHeight.roundToPx() }
    LaunchedEffect(view) {
        withFrameNanos {}
        view.post { view.dispatchKeyboard(heightPx) }
    }
    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = SCRIM_ALPHA))) {
        content()
        Box(
            modifier =
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(KeyboardHeight)
                .background(MaterialTheme.colorScheme.outline.copy(alpha = SCRIM_ALPHA)),
        )
    }
}
