package com.wineff.akonmoney

import android.util.Log
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatMoney
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

private const val NETWORK_TIMEOUT_MILLIS = 20_000L
private const val LOG_TAG = "ForeignExpenseFlowTest"
private const val USD_ROW = "USD · $"
private const val USD_MINOR = 2_000L
private val USD_KEYS = listOf("2", "0")

@RunWith(AndroidJUnit4::class)
class ForeignExpenseFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun startWithEmptyDatabase() {
        TestData.reset()
        runBlocking { TestData.container.preferences.setOnlineRates(true) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun close() {
        scenario?.close()
    }

    @Test
    fun aUsdExpenseAddedThroughTheSheetShowsItsConvertedPesoAmountOnHome() {
        compose.waitUntil(NETWORK_TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.HOME_EMPTY).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(TestTags.HOME_ADD_FIRST).performClick()
        compose.waitUntil(NETWORK_TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.ADD_SAVE).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(TestTags.ADD_CURRENCY).performClick()
        compose.onNodeWithText(USD_ROW).performClick()
        USD_KEYS.forEach { key -> compose.onNodeWithTag(TestTags.ADD_KEY_PREFIX + key).performClick() }
        compose.onNodeWithTag(TestTags.ADD_SAVE).performClick()

        compose.waitUntil(NETWORK_TIMEOUT_MILLIS) { savedExpense() != null }
        val saved = checkNotNull(savedExpense())
        val expected = formatMoney(saved.mainAmountMinor, saved.mainCurrency.format(), FractionMode.Auto)
        Log.i(
            LOG_TAG,
            "saved ${saved.amountDisplay} -> $expected rate=${saved.exchangeRate} " +
                "source=${saved.rateSource} date=${saved.rateDate}",
        )
        assertEquals("USD", saved.currency.code)
        assertEquals(USD_MINOR, saved.amountMinor)
        assertTrue(saved.mainAmountMinor > USD_MINOR)

        compose.waitUntil(NETWORK_TIMEOUT_MILLIS) {
            compose
                .onAllNodes(
                    hasText(expected) and hasAnyAncestor(hasTestTag(TestTags.EXPENSE_ROW_PREFIX + saved.id)),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    private fun savedExpense(): Expense? = runBlocking {
        TestData.container.expenses
            .expenses(ExpenseQuery())
            .first()
            .items
            .firstOrNull()
    }
}
