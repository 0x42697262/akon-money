package com.wineff.akonmoney.ui.feature.sync.passphrase

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.ui.feature.sync.common.MeterUi
import com.wineff.akonmoney.ui.feature.sync.common.PassphraseMeter
import com.wineff.akonmoney.ui.feature.sync.common.SyncUiConstants
import com.wineff.akonmoney.ui.feature.sync.common.consume
import com.wineff.akonmoney.ui.feature.sync.common.copyChars
import com.wineff.akonmoney.ui.feature.sync.common.isEmpty
import com.wineff.akonmoney.ui.feature.sync.common.sameText
import com.wineff.akonmoney.ui.feature.sync.common.wipe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class PassphraseField { Current, New }

@Immutable
data class ChangePassphraseState(
    val meter: MeterUi = MeterUi(),
    val mismatch: Boolean = false,
    val signOutOthers: Boolean = false,
    val busy: Boolean = false,
    val error: ErrorCode? = null,
    val errorField: PassphraseField? = null,
    val canSave: Boolean = false,
)

sealed interface ChangePassphraseEvent {
    data class Changed(val signedOutOthers: Boolean) : ChangePassphraseEvent
}

class ChangePassphraseViewModel(
    private val savedState: SavedStateHandle,
    private val sync: SyncRepository,
    background: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    val current: TextFieldState = TextFieldState()
    val passphrase: TextFieldState = TextFieldState()
    val confirmation: TextFieldState = TextFieldState()
    private val signOutOthers: StateFlow<Boolean> = savedState.getStateFlow(SIGN_OUT_OTHERS_KEY, false)
    private val busy = MutableStateFlow(false)
    private val failure = MutableStateFlow<ErrorCode?>(null)
    private val accountName = sync.status().map { it.accountName.orEmpty() }
    private val meterSource = PassphraseMeter(passphrase, accountName, sync, background, viewModelScope)
    private val eventChannel = Channel<ChangePassphraseEvent>(Channel.BUFFERED)

    val events: Flow<ChangePassphraseEvent> = eventChannel.receiveAsFlow()

    private val typed = snapshotFlow { Triple(current.text, passphrase.text, confirmation.text) }

    val state: StateFlow<ChangePassphraseState> =
        combine(meterSource.meter, typed, signOutOthers, busy, failure) { meter, _, others, working, code ->
            ChangePassphraseState(
                meter = meter,
                mismatch = mismatch(),
                signOutOthers = others,
                busy = working,
                error = code,
                errorField = code?.let(::fieldOf),
                canSave = !working && !current.isEmpty() && meterSource.acceptsCurrent() &&
                    confirmation.sameText(passphrase),
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(SyncUiConstants.STOP_TIMEOUT_MILLIS),
            ChangePassphraseState(signOutOthers = signOutOthers.value),
        )

    fun setSignOutOthers(value: Boolean) {
        savedState[SIGN_OUT_OTHERS_KEY] = value
    }

    fun save() {
        if (busy.value || current.isEmpty() || !meterSource.acceptsCurrent()) return
        if (!confirmation.sameText(passphrase)) return
        busy.value = true
        failure.value = null
        val others = signOutOthers.value
        viewModelScope.launch {
            try {
                current.copyChars().consume { old ->
                    passphrase.copyChars().consume { fresh -> sync.changePassphrase(old, fresh, others) }
                }
                wipeAll()
                eventChannel.send(ChangePassphraseEvent.Changed(others))
            } catch (error: DomainError) {
                failure.value = error.code
            } finally {
                busy.value = false
            }
        }
    }

    override fun onCleared() = wipeAll()

    private fun wipeAll() {
        current.wipe()
        passphrase.wipe()
        confirmation.wipe()
    }

    private fun mismatch(): Boolean = !confirmation.isEmpty() &&
        confirmation.text.length >= passphrase.text.length && !confirmation.sameText(passphrase)

    private fun fieldOf(code: ErrorCode): PassphraseField? = when (code) {
        ErrorCode.SyncLoginFailed, ErrorCode.SyncReauthRequired -> PassphraseField.Current

        ErrorCode.SyncPassphraseUnchanged,
        ErrorCode.SyncPassphraseWeak,
        ErrorCode.SyncPassphraseBlocklisted,
        is ErrorCode.SyncPassphraseTooShort,
        is ErrorCode.SyncPassphraseTooLong,
        -> PassphraseField.New

        else -> null
    }

    private companion object {
        const val SIGN_OUT_OTHERS_KEY = "sync_change_sign_out_others"
    }
}
