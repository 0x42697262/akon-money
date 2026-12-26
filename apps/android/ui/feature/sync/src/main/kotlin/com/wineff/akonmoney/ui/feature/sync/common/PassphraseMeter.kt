package com.wineff.akonmoney.ui.feature.sync.common

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.snapshotFlow
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.sync.PassphraseAssessment
import com.wineff.akonmoney.domain.sync.PassphraseStrength
import com.wineff.akonmoney.domain.sync.SyncRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

@Immutable
data class MeterUi(val codePoints: Int = 0, val assessment: PassphraseAssessment? = null) {
    val accepted: Boolean
        get() = assessment != null && assessment.refusal == null && assessment.strength != PassphraseStrength.Weak
}

private class Checked(text: CharSequence, val meter: MeterUi) {
    private val assessed = WeakReference(text)

    fun isFor(current: CharSequence): Boolean = assessed.get() === current
}

class PassphraseMeter(
    private val passphrase: TextFieldState,
    accountName: Flow<String>,
    private val sync: SyncRepository,
    private val background: CoroutineDispatcher,
    scope: CoroutineScope,
) {
    private val checked: StateFlow<Checked?> =
        combine(snapshotFlow { passphrase.text }.distinctUntilChanged(), accountName) { text, name -> text to name }
            .debounce(SyncUiConstants.METER_DEBOUNCE_MILLIS)
            .mapLatest { (text, name) -> Checked(text, assess(text, name)) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    val meter: Flow<MeterUi> =
        combine(checked, snapshotFlow { passphrase.text }) { result, text ->
            if (text.isEmpty()) {
                MeterUi()
            } else {
                result?.meter?.copy(codePoints = codePoints(text))
                    ?: MeterUi(codePoints(text))
            }
        }

    fun acceptsCurrent(): Boolean {
        val result = checked.value ?: return false
        return result.isFor(passphrase.text) && result.meter.accepted
    }

    private suspend fun assess(text: CharSequence, name: String): MeterUi {
        if (text.isEmpty()) return MeterUi()
        return withContext(background) {
            val assessment =
                try {
                    CharArray(text.length) { index -> text[index] }.consume { chars ->
                        sync.assessPassphrase(chars, name)
                    }
                } catch (failure: DomainError) {
                    PassphraseAssessment(failure.code, PassphraseStrength.Weak, 0.0, 0.0)
                }
            MeterUi(codePoints(text), assessment)
        }
    }

    private fun codePoints(text: CharSequence): Int = Character.codePointCount(text, 0, text.length)
}
