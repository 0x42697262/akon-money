package com.wineff.akonmoney.ui.feature.home

import com.wineff.akonmoney.domain.model.RateOrigin
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class RatePendingTest {
    @Test
    fun `only a provisional rate marks the row as rate pending`() {
        val pending =
            RateOrigin.entries.associateWith { origin ->
                expense(1, "2026-11-15", 12_763, "Netflix").copy(rateSource = origin).toItem(ZoneOffset.UTC).ratePending
            }
        assertEquals(
            mapOf(
                RateOrigin.Same to false,
                RateOrigin.Ecb to false,
                RateOrigin.EcbProvisional to true,
                RateOrigin.Manual to false,
            ),
            pending,
        )
    }
}
