package com.wineff.akonmoney

import androidx.compose.material3.SnackbarHostState
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.shell.savedExpensesUndo
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

private val DAY = LocalDate.of(2026, 12, 28)

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35])
class SavedExpensesUndoTest {
    private val app: TestApplication = ApplicationProvider.getApplicationContext()

    @Test
    fun undoAfterSaveDeletesExactlyTheSavedExpensesAndNothingElse() {
        val earlier = expense(1, DAY, 5_000, "Earlier", FOOD, 8)
        val saved = (2L..4L).map { expense(it, DAY, it * 1_000, "Scanned $it", FOOD, 12) }
        val expenses = FakeExpenseRepository(listOf(earlier) + saved)
        val scope = TestScope(StandardTestDispatcher())
        val snackbar = SnackbarHostState()
        val undo = savedExpensesUndo(scope, snackbar, expenses, app.resources)

        undo.offer(saved)
        scope.runCurrent()
        assertNotNull(snackbar.currentSnackbarData).performAction()
        scope.runCurrent()

        assertEquals(listOf(earlier), expenses.items.value)
    }

    @Test
    fun aSnackbarThatClosesWithoutTheUndoTapKeepsEverySavedExpense() {
        val saved = (1L..3L).map { expense(it, DAY, it * 1_000, "Scanned $it", FOOD, 12) }
        val expenses = FakeExpenseRepository(saved)
        val scope = TestScope(StandardTestDispatcher())
        val snackbar = SnackbarHostState()
        val undo = savedExpensesUndo(scope, snackbar, expenses, app.resources)

        undo.offer(saved)
        scope.runCurrent()
        assertNotNull(snackbar.currentSnackbarData).dismiss()
        scope.runCurrent()

        assertEquals(saved, expenses.items.value)
    }

    @Test
    fun aSecondSaveThatReplacesTheSnackbarKeepsTheFirstSavedExpenses() {
        val first = (1L..2L).map { expense(it, DAY, it * 1_000, "First $it", FOOD, 12) }
        val second = (3L..4L).map { expense(it, DAY, it * 1_000, "Second $it", FOOD, 13) }
        val expenses = FakeExpenseRepository(first + second)
        val scope = TestScope(StandardTestDispatcher())
        val snackbar = SnackbarHostState()
        val undo = savedExpensesUndo(scope, snackbar, expenses, app.resources)

        undo.offer(first)
        scope.runCurrent()
        undo.offer(second)
        scope.runCurrent()

        assertEquals(first + second, expenses.items.value)
        assertNotNull(snackbar.currentSnackbarData).dismiss()
        scope.runCurrent()
        assertEquals(first + second, expenses.items.value)
    }
}
