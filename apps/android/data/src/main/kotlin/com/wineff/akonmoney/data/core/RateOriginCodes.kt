package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.data.DataMessages
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.RateOrigin

internal object RateOriginCodes {
    const val SAME = "same"
    const val ECB = "ecb"
    const val ECB_PROVISIONAL = "ecb_provisional"
    const val MANUAL = "manual"

    fun parse(code: String): RateOrigin = when (code.trim().lowercase()) {
        SAME -> RateOrigin.Same
        ECB -> RateOrigin.Ecb
        ECB_PROVISIONAL -> RateOrigin.EcbProvisional
        MANUAL -> RateOrigin.Manual
        else -> throw DomainError.Storage(DataMessages.RATE_ORIGIN_UNKNOWN, code = ErrorCode.StoredDataMalformed)
    }
}
