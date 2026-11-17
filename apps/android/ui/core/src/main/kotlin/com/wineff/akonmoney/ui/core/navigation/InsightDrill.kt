package com.wineff.akonmoney.ui.core.navigation

import java.io.Serializable
import java.time.LocalDate

enum class InsightDrillKind { Category, Tag, Weekday, Month, Tier }

data class InsightDrill(val kind: InsightDrillKind, val key: String, val from: LocalDate, val to: LocalDate) :
    Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}
