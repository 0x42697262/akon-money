package com.wineff.akonmoney.ui.core.icons

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val BUNDLED = File("src/main/res/raw/material_symbols_codepoints.txt")

class MaterialSymbolsTest {
    private val table = MaterialSymbolTable.parse(BUNDLED.readText())

    @Test
    fun `the bundled table has every Material Symbols name with its codepoint`() {
        assertEquals(4_304, table.size)
        assertEquals(0xEFEF, table.symbolOf("coffee")?.codepoint)
        assertEquals(0xE56C, table.symbolOf("restaurant")?.codepoint)
        assertEquals("coffee maker", table.symbolOf("coffee_maker")?.label)
        assertNull(table.symbolOf("not_an_icon"))
    }

    @Test
    fun `parsing skips blank and malformed lines`() {
        val parsed = MaterialSymbolTable.parse("coffee efef\n\nbroken\nbad zzzz\nlocal_cafe eb44\n")
        assertEquals(listOf(MaterialSymbol("coffee", 0xEFEF), MaterialSymbol("local_cafe", 0xEB44)), parsed.symbols)
        assertEquals("\uEFEF", parsed.symbols.first().glyph)
    }

    @Test
    fun `search matches substrings with underscores as spaces, best matches first`() {
        val names = table.search("cof").map { it.name }
        assertEquals(listOf("coffee", "coffee_maker"), names.take(2))
        assertTrue(names.all { "cof" in it })
        assertEquals(table.search("coffee maker").map { it.name }, table.search("  Coffee_Maker ").map { it.name })
        assertEquals("coffee_maker", table.search("coffee maker").first().name)
        assertEquals(listOf("local_cafe"), table.search("cafe").map { it.name })
        val ranked = MaterialSymbolTable.parse("credit_card e001\nscarf e002\ncar e003\ncard e004\ndirections_car e005")
        assertEquals(
            listOf("car", "card", "credit_card", "directions_car", "scarf"),
            ranked.search("car").map { it.name },
        )
        val aliases = MaterialSymbolTable.parse("cafe_one e001\ncafe_two e001\ncafe_three e002")
        assertEquals(listOf("cafe_one", "cafe_three"), aliases.search("cafe").map { it.name })
        assertEquals(emptyList(), table.search("zzzqqq"))
    }

    @Test
    fun `an empty search lists each glyph once`() {
        val all = table.search("")
        assertEquals(all.size, all.map { it.codepoint }.distinct().size)
        assertTrue(all.size in 4_000 until table.size)
    }

    @Test
    fun `every quick group name exists in the bundled font`() {
        IconGroup.entries.forEach { group ->
            val names = IconGroups.names.getValue(group)
            assertTrue(names.isNotEmpty(), group.name)
            assertEquals(names, table.group(group).map { it.name }, group.name)
            assertEquals(names.size, names.distinct().size, group.name)
        }
    }

    @Test
    fun `a group narrows further by the search text`() {
        assertEquals(listOf("local_cafe"), table.group(IconGroup.Food, "caf").map { it.name })
        assertEquals(listOf("coffee", "coffee_maker"), table.group(IconGroup.Food, "coffee").map { it.name })
        assertEquals(
            listOf("directions_car", "car_repair", "car_rental"),
            table.group(IconGroup.Transport, "car").map { it.name },
        )
    }
}
