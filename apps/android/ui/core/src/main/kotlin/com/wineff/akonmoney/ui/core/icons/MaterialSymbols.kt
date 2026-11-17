package com.wineff.akonmoney.ui.core.icons

import android.content.res.Resources
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.wineff.akonmoney.ui.core.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val HEX_RADIX = 16
private const val NAME_SEPARATOR = '_'
private const val WORD_SEPARATOR = ' '
private const val RANK_EXACT = 0
private const val RANK_PREFIX = 1
private const val RANK_WORD_PREFIX = 2
private const val RANK_SUBSTRING = 3

@Immutable
data class MaterialSymbol(val name: String, val codepoint: Int) {
    val glyph: String get() = String(Character.toChars(codepoint))

    val label: String get() = name.replace(NAME_SEPARATOR, WORD_SEPARATOR)
}

@Immutable
class MaterialSymbolTable(val symbols: List<MaterialSymbol>) {
    private val byName: Map<String, MaterialSymbol> = symbols.associateBy { it.name }

    val size: Int get() = symbols.size

    fun symbolOf(name: String): MaterialSymbol? = byName[name]

    fun search(query: String): List<MaterialSymbol> {
        val needle = normalized(query)
        if (needle.isEmpty()) return symbols.distinctBy { it.codepoint }
        return symbols
            .mapNotNull { symbol -> rank(symbol.label, needle)?.let { it to symbol } }
            .sortedBy { it.first }
            .map { it.second }
            .distinctBy { it.codepoint }
    }

    fun group(group: IconGroup, query: String = ""): List<MaterialSymbol> {
        val needle = normalized(query)
        return IconGroups.names
            .getValue(group)
            .mapNotNull(byName::get)
            .filter { needle.isEmpty() || it.label.contains(needle) }
    }

    companion object {
        val Empty: MaterialSymbolTable = MaterialSymbolTable(emptyList())

        fun parse(text: String): MaterialSymbolTable = MaterialSymbolTable(
            text.lineSequence().mapNotNull { line ->
                val parts = line.trim().split(WORD_SEPARATOR)
                val codepoint = parts.getOrNull(1)?.toIntOrNull(HEX_RADIX)
                if (parts.size == 2 && parts[0].isNotEmpty() && codepoint != null) {
                    MaterialSymbol(parts[0], codepoint)
                } else {
                    null
                }
            }.toList(),
        )

        private fun normalized(query: String): String =
            query.trim().lowercase().replace(NAME_SEPARATOR, WORD_SEPARATOR).replace(Regex("\\s+"), " ")

        private fun rank(label: String, needle: String): Int? = when {
            label == needle -> RANK_EXACT
            label.startsWith(needle) -> RANK_PREFIX
            label.contains("$WORD_SEPARATOR$needle") -> RANK_WORD_PREFIX
            label.contains(needle) -> RANK_SUBSTRING
            else -> null
        }
    }
}

object MaterialSymbols {
    @Volatile
    private var cached: MaterialSymbolTable? = null

    suspend fun load(resources: Resources): MaterialSymbolTable = cached ?: withContext(Dispatchers.IO) {
        val text = resources.openRawResource(R.raw.material_symbols_codepoints).bufferedReader().use { it.readText() }
        MaterialSymbolTable.parse(text).also { cached = it }
    }
}

val LocalMaterialSymbols = staticCompositionLocalOf { MaterialSymbolTable.Empty }

val LocalTagIcons = staticCompositionLocalOf<Map<Long, String>> { emptyMap() }
