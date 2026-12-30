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
}
