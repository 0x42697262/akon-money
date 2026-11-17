package com.wineff.akonmoney.ui.feature.more.income

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.preferences.Income
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.ui.feature.more.MoreConstants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class IncomeState(
    val loading: Boolean = true,
    val currencySymbol: String = "",
    val before: String = "",
    val now: String = "",
)

@Stable
class IncomeActions(val onBack: () -> Unit = {}, val onBefore: (String) -> Unit = {}, val onNow: (String) -> Unit = {})

class IncomeViewModel(private val preferences: PreferencesRepository, currency: CurrencyRepository) : ViewModel() {
    private val income = MutableStateFlow<Income?>(null)

    val state: StateFlow<IncomeState> =
        combine(income, currency.mainCurrency().map { it.symbol }) { current, symbol ->
            if (current == null) {
                IncomeState()
            } else {
                IncomeState(loading = false, currencySymbol = symbol, before = current.before, now = current.now)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(MoreConstants.STOP_TIMEOUT_MILLIS), IncomeState())

    init {
        viewModelScope.launch { income.value = preferences.preferences().first().income }
    }

    fun setBefore(text: String) = edit { it.copy(before = amountText(text)) }

    fun setNow(text: String) = edit { it.copy(now = amountText(text)) }

    private fun edit(change: (Income) -> Income) {
        val current = income.value ?: return
        val next = change(current)
        if (next == current) return
        income.value = next
        viewModelScope.launch {
            try {
                preferences.setIncome(next)
            } catch (ignored: DomainError) {
                Unit
            }
        }
    }
}

internal fun amountText(raw: String): String {
    val builder = StringBuilder()
    var seenPoint = false
    raw.forEach { char ->
        when {
            char.isDigit() && char.code < MoreConstants.ASCII_LIMIT -> builder.append(char)

            char == MoreConstants.DECIMAL_POINT && !seenPoint -> {
                seenPoint = true
                builder.append(char)
            }
        }
    }
    return builder.toString().take(MoreConstants.INCOME_MAX_CHARS)
}
