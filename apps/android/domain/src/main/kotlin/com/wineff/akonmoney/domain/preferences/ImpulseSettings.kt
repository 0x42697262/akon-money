package com.wineff.akonmoney.domain.preferences

import com.wineff.akonmoney.domain.report.ImpulseOptions

data class ImpulseSettings(
    val thresholdMinor: Long? = null,
    val thresholdCurrency: String? = null,
    val tagIds: List<Long>? = null,
) {
    fun customThreshold(mainCode: String): Long? = thresholdMinor?.takeIf { it > 0 && thresholdCurrency == mainCode }

    fun options(mainCode: String): ImpulseOptions = ImpulseOptions(customThreshold(mainCode), tagIds?.let(::tidy))

    fun keepingTags(liveTagIds: Set<Long>): ImpulseSettings =
        copy(tagIds = tagIds?.filter { it in liveTagIds }?.let(::tidy))

    fun chooses(tagId: Long): Boolean = tagIds?.contains(tagId) == true

    fun movingTag(from: Long, to: Long?): ImpulseSettings =
        copy(tagIds = tagIds?.mapNotNull { if (it == from) to else it }?.let(::tidy))

    fun withAmount(thresholdMinor: Long?, mainCode: String): ImpulseSettings =
        copy(thresholdMinor = thresholdMinor, thresholdCurrency = thresholdMinor?.let { mainCode })

    fun withTags(tagIds: List<Long>): ImpulseSettings = copy(tagIds = tidy(tagIds))

    companion object {
        val DEFAULT = ImpulseSettings()

        private fun tidy(ids: List<Long>): List<Long>? = ids.distinct().sorted().takeIf { it.isNotEmpty() }
    }
}
