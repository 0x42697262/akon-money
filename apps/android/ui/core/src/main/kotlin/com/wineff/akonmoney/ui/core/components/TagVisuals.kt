package com.wineff.akonmoney.ui.core.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.LocalMaterialSymbols
import com.wineff.akonmoney.ui.core.icons.LocalTagIcons
import com.wineff.akonmoney.ui.core.icons.MaterialSymbol

private const val HEX_PREFIX = '#'
private const val RGB_DIGITS = 6
private const val HEX_RADIX = 16
private const val OPAQUE_ALPHA = 0xFF000000L

val FallbackTagColor = Color(0xFF8E8E93)

fun tagColor(hex: String): Color = hex
    .trim()
    .removePrefix(HEX_PREFIX.toString())
    .takeIf { it.length == RGB_DIGITS }
    ?.toLongOrNull(HEX_RADIX)
    ?.let { Color(OPAQUE_ALPHA or it) }
    ?: FallbackTagColor

private val nameIcons: List<Pair<List<String>, () -> ImageVector>> =
    listOf(
        listOf("coffee", "cafe") to { AkonIcons.Coffee },
        listOf("transport", "grab", "taxi", "fuel", "gas", "parking", "car") to { AkonIcons.DirectionsCar },
    )

private val categoryIcons: Map<String, () -> ImageVector> =
    mapOf(
        "food" to { AkonIcons.Restaurant },
        "bills" to { AkonIcons.ReceiptLong },
        "shopping" to { AkonIcons.ShoppingCart },
        "investment" to { AkonIcons.Savings },
        "health" to { AkonIcons.MedicalServices },
        "banking" to { AkonIcons.AccountBalance },
        "giving" to { AkonIcons.VolunteerActivism },
        "transport" to { AkonIcons.DirectionsCar },
        "housing & bills" to { AkonIcons.Home },
        "fun" to { AkonIcons.Celebration },
        "transfers" to { AkonIcons.SyncAlt },
    )

private val nameWordSeparator = Regex("[^\\p{L}\\p{N}]+")
private val camelCaseBoundary = Regex("(?<=\\p{Ll})(?=\\p{Lu})|(?<=\\p{Lu})(?=\\p{Lu}\\p{Ll})")
private const val PLURAL_S = "s"
private const val PLURAL_ES = "es"
private val hissingEndings = listOf("s", "x", "z", "ch", "sh")

private fun nameWords(name: String): Set<String> = name
    .split(nameWordSeparator)
    .flatMap { it.split(camelCaseBoundary) }
    .filter { it.isNotEmpty() }
    .map { it.lowercase() }
    .toSet()

private fun String.namesKeyword(key: String): Boolean = this == key ||
    this == key + PLURAL_S ||
    (hissingEndings.any { key.endsWith(it) } && this == key + PLURAL_ES)

fun tagIcon(name: String, category: String): ImageVector {
    val words = nameWords(name)
    nameIcons
        .firstOrNull { (keys, _) -> keys.any { key -> words.any { it.namesKeyword(key) } } }
        ?.let { return it.second() }
    return categoryIcons[category.trim().lowercase()]?.invoke() ?: AkonIcons.Label
}

fun Tag.color(): Color = tagColor(color)

fun Tag.icon(): ImageVector = tagIcon(name, category)

@Immutable
sealed interface TagGlyph {
    @Immutable
    data class Vector(val image: ImageVector) : TagGlyph

    @Immutable
    data class Symbol(val symbol: MaterialSymbol) : TagGlyph
}

@Composable
fun Tag.glyph(): TagGlyph {
    val chosen = LocalTagIcons.current[id]?.let(LocalMaterialSymbols.current::symbolOf)
    return chosen?.let(TagGlyph::Symbol) ?: TagGlyph.Vector(icon())
}

@Composable
fun tagGlyph(tag: Tag?): TagGlyph = tag?.glyph() ?: TagGlyph.Vector(AkonIcons.Label)
