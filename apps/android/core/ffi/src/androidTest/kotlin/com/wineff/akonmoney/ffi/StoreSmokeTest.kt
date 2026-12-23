package com.wineff.akonmoney.ffi

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val CURRENT_SCHEMA_VERSION = 7L
private const val LUNCH_MINOR = 18_900L
private const val DAILY_FOOD_TAG_ID = 0L
private const val MANILA_ZONE_ID = "Asia/Manila"
private const val PAGE_SIZE = 20L
private const val DB_FILE_NAME = "ffi-smoke.db"
private const val CENTAVO_EXPONENT = 2u
private const val MEDIUM_INDEX = 2
private const val MEDIUM_MIN = 10_001L
private const val MEDIUM_MAX = 50_000L
private val TIER_LABELS = listOf("Micro", "Small", "Medium", "Large", "Major", "Massive")

@RunWith(AndroidJUnit4::class)
class StoreSmokeTest {
    private lateinit var dbFile: File

    @Before
    fun freshDatabase() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        dbFile = context.getDatabasePath(DB_FILE_NAME)
        dbFile.parentFile?.mkdirs()
        context.deleteDatabase(DB_FILE_NAME)
    }

    @After
    fun removeDatabase() {
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(DB_FILE_NAME)
    }

    @Test
    fun opensInsertsListsAndReportsOnTheDevice() {
        Store.open(dbFile.path).use { store ->
            assertEquals(CURRENT_SCHEMA_VERSION, store.schemaVersion())

            val created = store.createExpense(
                NewExpenseInput(
                    LUNCH_MINOR,
                    "Jollibee",
                    "2026-11-14T12:20:00+08:00",
                    listOf(DAILY_FOOD_TAG_ID),
                    null,
                    null,
                ),
                MANILA_ZONE_ID,
            )
            assertEquals("₱189.00", created.amountDisplay)
            assertEquals("2026-11-14", created.spentOn)

            val page = store.listExpenses(
                ExpenseQueryInput(
                    null,
                    listOf(),
                    listOf(),
                    null,
                    null,
                    null,
                    null,
                    listOf(),
                    SortInput.NEWEST,
                    0,
                    PAGE_SIZE,
                ),
                MANILA_ZONE_ID,
            )
            assertEquals(1L, page.total)

            val pace = store.monthPace("2026-11-14", MANILA_ZONE_ID)
            assertEquals(LUNCH_MINOR, pace.spentMinor)
        }
    }

    @Test
    fun spendingTiersCrossTheBoundaryInMinorUnits() {
        val tiers = spendingTiers(CENTAVO_EXPONENT)
        assertEquals(TIER_LABELS, tiers.map { it.label })
        assertEquals(MEDIUM_MIN to MEDIUM_MAX, tiers[MEDIUM_INDEX].minMinor to tiers[MEDIUM_INDEX].maxMinor)
        assertEquals(null, tiers.last().maxMinor)
    }

    @Test
    fun validationErrorsCrossTheBoundaryWithTheirText() {
        Store.open(dbFile.path).use { store ->
            val error = assertFailsWith<FfiException.Validation> {
                store.createExpense(NewExpenseInput(0, "", "2026-11-14", listOf(), null, null), MANILA_ZONE_ID)
            }
            assertEquals("amount must be positive", error.detail)
            assertEquals(ErrorCode.AmountNotPositive, error.code)
        }
    }
}
