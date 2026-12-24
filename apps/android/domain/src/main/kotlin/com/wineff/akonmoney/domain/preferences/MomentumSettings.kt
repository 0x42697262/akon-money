package com.wineff.akonmoney.domain.preferences

import com.wineff.akonmoney.domain.report.MomentumOptions

data class MomentumSettings(
    val thresholdMinor: Long? = null,
    val thresholdCurrency: String? = null,
    val excludedTagIds: List<Long> = emptyList(),
) {
    fun customThreshold(mainCode: String): Long? = thresholdMinor?.takeIf { it > 0 && thresholdCurrency == mainCode }

    fun options(mainCode: String): MomentumOptions =
        MomentumOptions(customThreshold(mainCode), excludedTagIds.distinct().sorted())

    fun keepingTags(liveTagIds: Set<Long>): MomentumSettings =
        copy(excludedTagIds = excludedTagIds.filter { it in liveTagIds }.distinct().sorted())

    fun leavesOut(tagId: Long): Boolean = tagId in excludedTagIds

    fun movingTag(from: Long, to: Long?): MomentumSettings =
        copy(excludedTagIds = excludedTagIds.mapNotNull { if (it == from) to else it }.distinct().sorted())

    fun withAmount(thresholdMinor: Long?, mainCode: String): MomentumSettings =
        copy(thresholdMinor = thresholdMinor, thresholdCurrency = thresholdMinor?.let { mainCode })

    companion object {
        val DEFAULT = MomentumSettings()
    }
}
