package com.wineff.akonmoney

import android.app.Application

open class AkonApplication : Application() {
    open val container: AppContainer by lazy { DataAppContainer(this) }
}
