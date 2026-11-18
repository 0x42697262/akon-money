package com.wineff.akonmoney.ui.core.screenshot

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.domain.preferences.RowStyle
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.ui.core.components.DayHeader
import com.wineff.akonmoney.ui.core.components.row.ExpenseListRow
import com.wineff.akonmoney.ui.core.components.row.ExpenseRowData
import com.wineff.akonmoney.ui.core.components.row.RowAppearance
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val DAILY_FOOD = Tag(1, "Daily Food", "#FF9500", "Food", false)
private val TRANSPORT = Tag(2, "Transport", "#30B0C7", "Other", false)
private val EATING_OUT = Tag(3, "Eating Out", "#FF9500", "Food", false)
private val DATE = Tag(4, "Date", "#AF52DE", "Other", false)
private val SAVINGS = Tag(5, "Savings", "#5856D6", "Banking", true)
private val COFFEE = Tag(6, "Coffee", "#A2845E", "Food", false)
private val GROCERY = Tag(7, "Grocery", "#34C759", "Food", false)

private val ROWS =
    listOf(
        ExpenseRowData(1, "Jollibee lunch", listOf(DAILY_FOOD), "₱189", "12:20", isTransfer = false),
        ExpenseRowData(2, "Grab to office", listOf(TRANSPORT), "₱245", "08:05", isTransfer = false),
        ExpenseRowData(
            2166,
            "Dinner date, Samgyup — split with Bea",
            listOf(EATING_OUT, DATE),
            "₱1,128.75",
            "19:42",
            isTransfer = false,
        ),
        ExpenseRowData(4, "To GCash savings", listOf(SAVINGS), "₱5,000", "09:00", isTransfer = true),
        ExpenseRowData(5, "", emptyList(), "₱95", "12:05", isTransfer = false),
        ExpenseRowData(6, "", listOf(DAILY_FOOD), "₱105", "12:40", isTransfer = false),
        ExpenseRowData(
            7,
            "Weekly restock",
            listOf(GROCERY, COFFEE, EATING_OUT, DATE, TRANSPORT),
            "₱2,370",
            "18:42",
            isTransfer = false,
        ),
    )

private val OVERFLOWING =
    ExpenseRowData(
        8,
        "Family trip supplies",
        listOf(GROCERY, COFFEE, EATING_OUT, DATE, TRANSPORT, DAILY_FOOD, SAVINGS),
        "₱12,480",
        "16:10",
        isTransfer = false,
    )

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class RowStyleScreenshotTest {
    @Test
    fun tagsFirstCircle() = capture("tags-circle", RowAppearance())

    @Test
    fun tagsFirstInsidePills() = capture("tags-pills", RowAppearance(tagIcons = TagIconsMode.Pills))

    @Test
    fun tagsFirstBoth() = capture("tags-both", RowAppearance(tagIcons = TagIconsMode.Both))

    @Test
    fun tagsFirstOff() = capture("tags-off", RowAppearance(tagIcons = TagIconsMode.Off))

    @Test
    fun notesFirst() = capture("notes-first", RowAppearance(style = RowStyle.NotesFirst))

    @Test
    fun emptyNoteEmpty() = capture("empty-note-empty", RowAppearance(emptyNote = EmptyNoteMode.Empty))

    @Test
    fun emptyNoteCustom() =
        capture("empty-note-custom", RowAppearance(emptyNote = EmptyNoteMode.Custom, emptyNoteText = "—"))

    @Test
    fun overflowingPills() = capture("tags-overflow", RowAppearance(), rows = listOf(OVERFLOWING))

    @Test
    fun centeredRows() = capture("centered", RowAppearance(), rows = listOf(ROWS[2], ROWS[1]))

    @Test
    fun idsAndSelection() = capture("ids-selecting", RowAppearance(), showId = true, selecting = true)

    private fun capture(
        name: String,
        appearance: RowAppearance,
        showId: Boolean = false,
        selecting: Boolean = false,
        rows: List<ExpenseRowData> = ROWS,
    ) {
        captureRoboImage("src/test/screenshots/rows-$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        DayHeader(label = "Today", total = "₱520")
                        rows.forEach { row ->
                            ExpenseListRow(
                                data = row,
                                appearance = appearance,
                                showId = showId,
                                selecting = selecting,
                                selected = selecting && row.id == ROWS.first().id,
                            )
                        }
                    }
                }
            }
        }
    }
}
