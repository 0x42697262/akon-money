package com.wineff.akonmoney.data.core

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
        else -> RateOrigin.Manual
    }
}
