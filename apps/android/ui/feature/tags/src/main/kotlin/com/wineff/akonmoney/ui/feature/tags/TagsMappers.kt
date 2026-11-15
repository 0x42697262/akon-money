package com.wineff.akonmoney.ui.feature.tags

import com.wineff.akonmoney.domain.model.Tag

internal fun orderedCategories(saved: List<String>, tags: List<Tag>): List<String> {
    val known = saved.distinct()
    val extras = tags.map { it.category }.distinct().filterNot { it in known }.sortedBy { it.lowercase() }
    return known + extras
}

internal fun tagSections(
    tags: List<Tag>,
    categories: List<String>,
    tagOrder: List<Long>,
    usage: Map<Long, Long>,
): List<TagSection> {
    val rank = tagOrder.withIndex().associate { it.value to it.index }
    val byCategory = tags.groupBy { it.category }
    return categories.mapNotNull { category ->
        byCategory[category]
            ?.sortedWith(compareBy<Tag> { rank[it.id] ?: Int.MAX_VALUE }.thenBy { it.name.lowercase() })
            ?.let { sorted -> TagSection(category, sorted.map { TagRow(it, usage[it.id] ?: 0L) }) }
    }
}

internal fun List<TagSection>.matching(search: String?): List<TagSection> {
    val query = search?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return this
    return mapNotNull { section ->
        val rows =
            if (query in section.category.lowercase()) {
                section.rows
            } else {
                section.rows.filter { query in it.tag.name.lowercase() }
            }
        rows.takeIf { it.isNotEmpty() }?.let { section.copy(rows = it) }
    }
}

internal fun List<TagSection>.entries(): List<TagsEntry> =
    flatMap { section -> listOf(TagsEntry.Header(section)) + section.rows.map { TagsEntry.Row(it) } }

internal fun List<TagSection>.tagIds(): List<Long> = flatMap { section -> section.rows.map { it.tag.id } }

internal fun List<TagSection>.moving(fromKey: String, toKey: String): List<TagSection>? {
    val fromTag = tagIdOf(fromKey)
    val fromCategory = categoryOf(fromKey)
    return when {
        fromTag != null -> tagIdOf(toKey)?.let { movingTag(fromTag, it) }
        fromCategory != null -> categoryAt(toKey)?.let { movingCategory(fromCategory, it) }
        else -> null
    }
}

internal fun List<TagSection>.movingTag(fromId: Long, toId: Long): List<TagSection>? {
    val section = firstOrNull { candidate -> candidate.rows.any { it.tag.id == fromId } }
    val from = section?.rows?.indexOfFirst { it.tag.id == fromId } ?: -1
    val to = section?.rows?.indexOfFirst { it.tag.id == toId } ?: -1
    if (section == null || to < 0 || from == to) return null
    val rows = section.rows.toMutableList().apply { add(to, removeAt(from)) }
    return replacing(section.copy(rows = rows))
}

private fun List<TagSection>.replacing(section: TagSection): List<TagSection> =
    map { if (it.category == section.category) section else it }

internal fun List<TagSection>.movingCategory(from: String, to: String): List<TagSection>? {
    val fromIndex = indexOfFirst { it.category == from }
    val toIndex = indexOfFirst { it.category == to }
    if (fromIndex < 0 || toIndex < 0 || fromIndex == toIndex) return null
    return toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
}

internal fun withVisibleOrder(full: List<String>, visible: List<String>): List<String> {
    val shown = visible.toSet()
    val queue = ArrayDeque(visible)
    return full.map { if (it in shown) queue.removeFirst() else it } + queue
}

internal fun isHexColor(text: String): Boolean {
    val digits = text.trim().removePrefix(TagsConstants.HEX_PREFIX)
    return digits.length == TagsConstants.HEX_DIGITS && digits.toLongOrNull(TagsConstants.HEX_RADIX) != null
}

internal fun normalizedHex(text: String): String =
    TagsConstants.HEX_PREFIX + text.trim().removePrefix(TagsConstants.HEX_PREFIX).uppercase()

private fun tagIdOf(key: String): Long? = key.takeIf {
    it.startsWith(TagsConstants.TAG_KEY_PREFIX)
}?.removePrefix(TagsConstants.TAG_KEY_PREFIX)?.toLongOrNull()

private fun categoryOf(key: String): String? =
    key.takeIf { it.startsWith(TagsConstants.CATEGORY_KEY_PREFIX) }?.removePrefix(TagsConstants.CATEGORY_KEY_PREFIX)

private fun List<TagSection>.categoryAt(key: String): String? = categoryOf(key)
    ?: tagIdOf(key)?.let { id -> firstOrNull { section -> section.rows.any { it.tag.id == id } }?.category }
