package com.wineff.akonmoney

import androidx.test.platform.app.InstrumentationRegistry
import com.wineff.akonmoney.data.DataConstants
import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.FileLocation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File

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

    fun asset(name: String): File {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val target = File(instrumentation.targetContext.cacheDir, name.substringAfterLast('/'))
        instrumentation.context.assets.open(name).use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        return target
    }

    fun restoreFixture(name: String) {
        val file = asset(name)
        try {
            runBlocking { container.backup.restore(FileLocation.Path(file.path)) }
        } finally {
            file.delete()
        }
    }

    fun snapshot(): File {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val target = File(context.cacheDir, SNAPSHOT_FILE_NAME)
        runBlocking { container.backup.snapshot(FileLocation.Path(target.path)) }
        return target
    }

    fun restore(snapshot: File) {
        try {
            runBlocking { container.backup.restore(FileLocation.Path(snapshot.path)) }
        } finally {
            snapshot.delete()
        }
    }

    private const val SNAPSHOT_FILE_NAME = "test-snapshot.db"
}
