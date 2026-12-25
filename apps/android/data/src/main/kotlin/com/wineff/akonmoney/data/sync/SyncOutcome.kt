package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.domain.error.ErrorCode

enum class SyncOutcome {
    Done,
    Retry,
    Stop,
    ;

    companion object {
        fun of(code: ErrorCode): SyncOutcome = when (code) {
            ErrorCode.SyncNotSignedIn, ErrorCode.SyncNotConfigured -> Done

            ErrorCode.SyncNetworkFailed,
            is ErrorCode.SyncUnavailable,
            is ErrorCode.SyncRateLimited,
            ErrorCode.SyncKeystoreFailed,
            ErrorCode.SyncServerFailed,
            ErrorCode.ConnectionUnavailable,
            -> Retry

            else -> Stop
        }
    }
}
