package com.wineff.akonmoney.domain.preferences

import com.wineff.akonmoney.domain.report.MomentumOptions
import kotlin.test.Test
import kotlin.test.assertEquals

class MomentumSettingsTest {
    @Test
    fun `a custom amount counts only in the main currency it was entered in`() {
        val settings = MomentumSettings().withAmount(250_000, "PHP")
        assertEquals(MomentumSettings(250_000, "PHP"), settings)
        assertEquals(250_000L, settings.customThreshold("PHP"))
        assertEquals(null, settings.customThreshold("USD"))
    }

    @Test
    fun `options carry sorted distinct left out tags and fall back to auto`() {
        val settings = MomentumSettings(excludedTagIds = listOf(10, 3, 10))
        assertEquals(MomentumOptions(null, listOf(3, 10)), settings.options("PHP"))
        assertEquals(MomentumSettings(excludedTagIds = listOf(10, 3, 10)), settings.withAmount(null, "PHP"))
    }
}
