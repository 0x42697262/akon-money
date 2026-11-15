package com.wineff.akonmoney.ui.core.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.icons.AkonIcons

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
    )

fun tagIcon(name: String, category: String): ImageVector {
    val lowerName = name.lowercase()
    nameIcons.firstOrNull { (words, _) -> words.any { lowerName.contains(it) } }?.let { return it.second() }
    return categoryIcons[category.trim().lowercase()]?.invoke() ?: AkonIcons.Label
}

fun Tag.color(): Color = tagColor(color)

fun Tag.icon(): ImageVector = tagIcon(name, category)
