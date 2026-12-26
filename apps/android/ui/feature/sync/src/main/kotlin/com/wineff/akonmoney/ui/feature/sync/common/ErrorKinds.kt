package com.wineff.akonmoney.ui.feature.sync.common

import com.wineff.akonmoney.domain.error.ErrorCode

fun ErrorCode.isNameError(): Boolean =
    this is ErrorCode.SyncAccountNameInvalid || this == ErrorCode.SyncAccountNameTaken

fun ErrorCode.isPassphraseError(): Boolean = this is ErrorCode.SyncPassphraseTooShort ||
    this is ErrorCode.SyncPassphraseTooLong ||
    this == ErrorCode.SyncPassphraseBlocklisted ||
    this == ErrorCode.SyncPassphraseWeak ||
    this == ErrorCode.SyncPassphraseUnchanged ||
    this == ErrorCode.SyncResetPassphraseReused
