package com.wineff.akonmoney.ui.feature.sync.common

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.SyncRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class KeyStep { Show, Confirm }

@Immutable
data class RecoveryKeyUi(
    val key: RecoveryKey,
    val step: KeyStep = KeyStep.Show,
    val error: ErrorCode? = null,
    val busy: Boolean = false,
    val leaving: Boolean = false,
)

class RecoveryKeyFlow(
    private val sync: SyncRepository,
    private val scope: CoroutineScope,
    private val onConfirmed: suspend () -> Unit,
) {
    val lastGroup: TextFieldState = TextFieldState()
    private val current = MutableStateFlow<RecoveryKeyUi?>(null)
    val state: StateFlow<RecoveryKeyUi?> = current.asStateFlow()

    val showing: Boolean get() = current.value != null

    fun show(chars: CharArray) {
        current.value?.key?.wipe()
        lastGroup.wipe()
        current.value = RecoveryKeyUi(RecoveryKey(chars))
    }

    fun stored() = current.update { it?.copy(step = KeyStep.Confirm, error = null) }

    fun showAgain() = current.update { it?.copy(step = KeyStep.Show, error = null) }

    fun askToLeave() = current.update { it?.copy(leaving = true) }

    fun stay() = current.update { it?.copy(leaving = false) }

    fun confirm() {
        val ui = current.value ?: return
        if (ui.busy) return
        current.value = ui.copy(busy = true, error = null)
        scope.launch {
            try {
                lastGroup.copyChars().consume { typed -> sync.confirmRecoveryKey(typed) }
                wipe()
                onConfirmed()
            } catch (failure: DomainError) {
                current.update { it?.copy(busy = false, error = failure.code) }
            }
        }
    }

    fun abandon(then: suspend (ErrorCode?) -> Unit) {
        wipe()
        scope.launch {
            val failure =
                try {
                    sync.forgetShownRecoveryKey()
                    null
                } catch (error: DomainError) {
                    error.code
                }
            then(failure)
        }
    }

    fun wipe() {
        current.value?.key?.wipe()
        current.value = null
        lastGroup.wipe()
    }
}
