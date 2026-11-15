package com.wineff.akonmoney

import android.app.Application

class AkonApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
