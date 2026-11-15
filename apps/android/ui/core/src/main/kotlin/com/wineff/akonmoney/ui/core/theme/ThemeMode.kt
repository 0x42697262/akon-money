package com.wineff.akonmoney.ui.core.theme

import androidx.annotation.StringRes
import com.wineff.akonmoney.ui.core.R

enum class ThemeMode(@param:StringRes val labelRes: Int) {
    Light(R.string.theme_mode_light),
    System(R.string.theme_mode_system),
    Dark(R.string.theme_mode_dark),
}
