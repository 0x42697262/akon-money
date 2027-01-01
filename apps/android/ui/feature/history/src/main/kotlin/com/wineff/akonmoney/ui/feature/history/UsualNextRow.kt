package com.wineff.akonmoney.ui.feature.history

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.UsualNext
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.minorToInput
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import java.time.LocalDate

@Immutable
data class UsualNextRow(
    val member: String,
    val note: String,
    val tags: List<Tag>,
    val amount: String,
    val withNote: String,
    val count: Int,
)

internal fun showsUsuallyNext(filter: HistoryFilter, group: TimelineGroup, selecting: Boolean): Boolean =
    !filter.hasFilters &&
        filter.search.isNullOrBlank() &&
        filter.drillSteps.isEmpty() &&
        group == TimelineGroup.Timeline &&
        !selecting

internal fun UsualNext.toRow(tags: Map<Long, Tag>): UsualNextRow = UsualNextRow(
    member = member,
    note = note,
    tags = tagIds.mapNotNull { tags[it] },
    amount = formatMoney(amountMinor, currency.format(), FractionMode.Auto),
    withNote = withNote,
    count = count,
)

internal fun UsualNext.toSeed(today: LocalDate): ExpenseSeed = ExpenseSeed(
    expression = minorToInput(amountMinor, currency.exponent),
    currencyCode = currency.code,
    date = today,
    tagIds = tagIds,
    note = note,
)
