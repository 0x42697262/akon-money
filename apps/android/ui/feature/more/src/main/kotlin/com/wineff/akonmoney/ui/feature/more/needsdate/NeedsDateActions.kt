package com.wineff.akonmoney.ui.feature.more.needsdate

import androidx.compose.runtime.Stable
import java.time.LocalDate

@Stable
class NeedsDateActions(
    val onBack: () -> Unit = {},
    val onPick: (Long) -> Unit = {},
    val onDate: (LocalDate) -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onRetry: () -> Unit = {},
)
