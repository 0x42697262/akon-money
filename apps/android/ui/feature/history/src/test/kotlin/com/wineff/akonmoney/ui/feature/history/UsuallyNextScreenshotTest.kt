package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale

private val TODAY = LocalDate.of(2026, 11, 14)
private val PESO = CurrencyFormat("₱", 2)
private val MP2 = Tag(11, "MP2", "#34C759", "Banking", true)
private val BANK_FEES = Tag(12, "Bank Fees", "#8E8E93", "Banking", false)
private val INSTAPAY = Tag(13, "InstaPay", "#30B0C7", "Banking", false)
private const val LARGE_TEXT_SCALE = 2f
private const val TIMES = 9
internal const val FEE_MEMBER = "00000000000000a1"
internal const val INSTAPAY_MEMBER = "00000000000000a2"

private fun item(id: Long, note: String, tags: List<Tag>, day: LocalDate, time: LocalTime, minor: Long) = HistoryItem(
    id = id,
    note = note,
    tags = tags,
    date = day,
    time = time,
    amount = formatMoney(minor, PESO),
    amountMinor = minor,
    isTransfer = tags.any { it.isTransfer },
)

internal fun usualState(): HistoryState {
    val items =
        listOf(
            item(1, "Transfer · Pag-IBIG MP2", listOf(MP2, SAVINGS), TODAY, LocalTime.of(9, 0), 500_000),
            item(2, "Jollibee lunch", listOf(FOOD), TODAY.minusDays(1), LocalTime.of(12, 20), 18_900),
            item(3, "Grab to office", listOf(TRANSPORT), TODAY.minusDays(1), LocalTime.of(8, 5), 24_500),
        )
    val days = listOf(DaySummary(TODAY, 0, 0, 1, transferMinor = 500_000), DaySummary(TODAY.minusDays(1), 43_400, 2, 0))
    val with = "Transfer · Pag-IBIG MP2"
    return HistoryState(
        today = TODAY,
        load = LoadState.Content,
        entries =
        timelineEntries(
            items,
            TimelineGroup.Timeline,
            days.associateBy { it.date },
            TODAY,
            PESO,
            WeekStart.Monday,
            Locale.US,
        ),
        total = 3,
        usuallyNext =
        listOf(
            UsualNextRow(
                FEE_MEMBER,
                "Fee · Pag-IBIG MP2",
                listOf(BANK_FEES, MP2),
                formatMoney(1_500, PESO),
                with,
                TIMES,
            ),
            UsualNextRow(
                INSTAPAY_MEMBER,
                "Fee · InstaPay",
                listOf(BANK_FEES, INSTAPAY),
                formatMoney(1_000, PESO),
                with,
                TIMES,
            ),
        ),
    )
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class UsuallyNextScreenshotTest {
    @Test
    fun ghostRowsLight() = capture("usually-next-light", ThemeMode.Light)

    @Test
    fun ghostRowsDark() = capture("usually-next-dark", ThemeMode.Dark)

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE)
    fun ghostRowsLargeText() = capture("usually-next-font-200", ThemeMode.Dark)

    private fun capture(name: String, theme: ThemeMode) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = theme) {
                HistoryContent(
                    state = usualState(),
                    pagerState = rememberPagerState(initialPage = HistoryPage.Timeline.ordinal) {
                        HistoryPage.entries.size
                    },
                    listState = rememberLazyListState(),
                    actions = HistoryActions(),
                    snackbarHostState = remember { SnackbarHostState() },
                )
            }
        }
    }
}
