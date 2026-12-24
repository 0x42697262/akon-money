package com.wineff.akonmoney.domain.preferences

import com.wineff.akonmoney.domain.report.ImpulseOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImpulseSettingsTest {
    @Test
    fun `a custom amount counts only in the main currency it was entered in`() {
        val settings = ImpulseSettings().withAmount(20_000, "PHP")
        assertEquals(ImpulseSettings(20_000, "PHP"), settings)
        assertEquals(20_000L, settings.customThreshold("PHP"))
        assertEquals(null, settings.customThreshold("USD"))
        assertEquals(ImpulseSettings(), settings.withAmount(null, "PHP"))
    }

    @Test
    fun `no saved tags ask for the default names and saved tags cross sorted and distinct`() {
        assertEquals(ImpulseOptions(null, null), ImpulseSettings.DEFAULT.options("PHP"))
        val chosen = ImpulseSettings(tagIds = listOf(10, 3, 10))
        assertEquals(ImpulseOptions(null, listOf(3, 10)), chosen.options("PHP"))
        assertEquals(ImpulseSettings(tagIds = listOf(3, 10)), ImpulseSettings().withTags(listOf(10, 3, 3)))
        assertEquals(ImpulseSettings(), ImpulseSettings(tagIds = listOf(3)).withTags(emptyList()))
    }

    @Test
    fun `only live tags are kept and none left means the default names again`() {
        val chosen = ImpulseSettings(tagIds = listOf(3, 10))
        assertEquals(ImpulseSettings(tagIds = listOf(10)), chosen.keepingTags(setOf(10, 11)))
        assertEquals(ImpulseSettings(), chosen.keepingTags(setOf(11)))
        assertEquals(ImpulseSettings(), ImpulseSettings().keepingTags(setOf(3)))
    }

    @Test
    fun `a renumbered tag moves and a deleted tag is dropped`() {
        val chosen = ImpulseSettings(tagIds = listOf(3, 10))
        assertTrue(chosen.chooses(3))
        assertFalse(chosen.chooses(4))
        assertFalse(ImpulseSettings().chooses(3))
        assertEquals(ImpulseSettings(tagIds = listOf(10, 12)), chosen.movingTag(3, 12))
        assertEquals(ImpulseSettings(tagIds = listOf(10)), chosen.movingTag(3, 10))
        assertEquals(ImpulseSettings(tagIds = listOf(10)), chosen.movingTag(3, null))
        assertEquals(ImpulseSettings(), ImpulseSettings(tagIds = listOf(3)).movingTag(3, null))
        assertEquals(ImpulseSettings(), ImpulseSettings().movingTag(3, 4))
    }
}
