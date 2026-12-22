package com.wineff.akonmoney

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ApplicationScopeTest {
    @Test
    fun `a failed background job is reported and leaves the scope running`() {
        val failures = mutableListOf<Throwable>()
        val scope = applicationScope(Dispatchers.Unconfined) { failures += it }
        var laterJobRan = false

        scope.launch { error("refresh broke") }
        scope.launch { laterJobRan = true }

        assertEquals(listOf("refresh broke"), failures.map { it.message })
        assertTrue(laterJobRan)
        assertTrue(scope.isActive)
    }
}
