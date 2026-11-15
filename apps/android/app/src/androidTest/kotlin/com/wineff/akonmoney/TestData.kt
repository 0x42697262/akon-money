package com.wineff.akonmoney

import androidx.test.platform.app.InstrumentationRegistry
import com.wineff.akonmoney.data.DataConstants
import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.model.ExpenseQuery
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

object TestData {
    val container: AppContainer
        get() =
            (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AkonApplication)
                .container

    fun reset() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = context.getDatabasePath(DataConstants.DATABASE_FILE_NAME)
        (listOf("") + DataConstants.SQLITE_SIDE_FILE_SUFFIXES).forEach { suffix ->
            database.resolveSibling(database.name + suffix).delete()
        }
        runBlocking {
            val expenses = container.expenses
            do {
                val page = expenses.expenses(ExpenseQuery(pageSize = DomainConstants.MAX_PAGE_SIZE)).first()
                page.items.forEach { expenses.delete(it.id) }
            } while (page.items.isNotEmpty())
        }
    }
}
