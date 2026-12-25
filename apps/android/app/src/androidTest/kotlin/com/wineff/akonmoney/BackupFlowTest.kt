package com.wineff.akonmoney

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.ui.core.TestTags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

private const val TIMEOUT_MILLIS = 15_000L
private const val V5_FIXTURE = "fixtures/synthetic-v5.db"
private const val V6_FIXTURE = "fixtures/synthetic-v6.db"
private const val FIXTURE_EXPENSES = 2_169L
private const val FIXTURE_TAGS = 41L
private const val SCHEMA_VERSION = 8L
private const val NEWEST_ID = 2_169L
private const val MORE_TAB = "more"
private const val HISTORY_TAB = "history"
private const val BACKUP_ROW = "backup"
private const val DATABASE_LINE = "2,169 expenses · 41 tags"
private const val NEWEST_ROW_ID = "#2169 ·"
private const val INCOME_KEY = "akon-money:income:v1"

@RunWith(AndroidJUnit4::class)
class BackupFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var before: File

    @Before
    fun keepTheCurrentData() {
        TestData.reset()
        before = TestData.snapshot()
    }

    @After
    fun putTheDataBack() {
        scenario?.close()
        TestData.restore(before)
    }

    @Test
    fun validatingTheV6FixtureReportsItsCounts() {
        val file = TestData.asset(V6_FIXTURE)
        try {
            val summary = runBlocking { TestData.container.backup.validate(FileLocation.Path(file.path)) }
            assertEquals(FIXTURE_EXPENSES, summary.expenseCount)
            assertEquals(FIXTURE_TAGS, summary.tagCount)
        } finally {
            file.delete()
        }
    }

    @Test
    fun restoringTheV5FixtureMigratesItToTheCurrentSchema() {
        TestData.restoreFixture(V5_FIXTURE)
        val stats = runBlocking { TestData.container.backup.stats().first() }
        assertEquals(FIXTURE_EXPENSES, stats.expenseCount)
        assertEquals(SCHEMA_VERSION, stats.schemaVersion)
    }

    @Test
    fun restoringTheV6FixtureRefreshesBackupHistoryAndAppStateSettings() {
        TestData.restoreFixture(V6_FIXTURE)
        val keys = runBlocking { TestData.container.preferences.entries().first().map { it.key } }
        assertTrue(INCOME_KEY in keys)
        scenario = ActivityScenario.launch(MainActivity::class.java)

        compose.waitForTag(TestTags.NAV_PREFIX + MORE_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + MORE_TAB).performClick()
        compose.waitForTag(TestTags.MORE_ROW_PREFIX + BACKUP_ROW)
        compose.onNodeWithTag(TestTags.MORE_ROW_PREFIX + BACKUP_ROW).performClick()
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose
                .onAllNodes(
                    hasText(DATABASE_LINE, substring = true) and hasAnyAncestor(hasTestTag(TestTags.BACKUP_DATABASE)),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes()
                .isNotEmpty()
        }

        scenario?.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForTag(TestTags.NAV_PREFIX + HISTORY_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + HISTORY_TAB).performClick()
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose
                .onAllNodes(
                    hasText(NEWEST_ROW_ID, substring = true) and
                        hasAnyAncestor(hasTestTag(TestTags.EXPENSE_ROW_PREFIX + NEWEST_ID)),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
}
