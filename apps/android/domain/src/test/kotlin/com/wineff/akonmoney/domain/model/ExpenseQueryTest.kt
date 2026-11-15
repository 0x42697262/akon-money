package com.wineff.akonmoney.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ExpenseQueryTest {
    @Test
    fun `tri-state tag filters split into sorted include and exclude ids`() {
        val query =
            ExpenseQuery(
                tagFilters =
                mapOf(
                    3L to TagFilterState.Include,
                    1L to TagFilterState.Include,
                    2L to TagFilterState.Exclude,
                    4L to TagFilterState.Off,
                ),
            )

        assertEquals(listOf(1L, 3L), query.includeTagIds)
        assertEquals(listOf(2L), query.excludeTagIds)
    }
}
