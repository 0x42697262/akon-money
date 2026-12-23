package com.wineff.akonmoney

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.wineff.akonmoney.domain.repository.LogLevel
import com.wineff.akonmoney.shell.AkonApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as AkonApplication).container
        if (savedInstanceState == null) {
            container.debugLog.record(
                LogLevel.Info,
                AppLogConstants.APP_SERVICE,
                AppLogConstants.APP_START_EVENT,
                mapOf(
                    AppLogConstants.VERSION_FIELD to BuildConfig.VERSION_NAME,
                    AppLogConstants.VERSION_CODE_FIELD to BuildConfig.VERSION_CODE,
                    AppLogConstants.SDK_FIELD to Build.VERSION.SDK_INT,
                ),
            )
        }
        setContent {
            AkonApp(container)
        }
    }

    override fun onStart() {
        super.onStart()
        (application as AkonApplication).container.rateRefresher.onForeground()
    }
}

object AppLogConstants {
    const val APP_SERVICE = "app"
    const val APP_START_EVENT = "app_start"
    const val VERSION_FIELD = "version"
    const val VERSION_CODE_FIELD = "version_code"
    const val SDK_FIELD = "sdk"
    const val KIND_FIELD = "kind"
    const val CODE_FIELD = "code"
    const val BACKGROUND_FAILURE_EVENT = "background_failure"
    const val REFRESH_FAILED_EVENT = "provisional_refresh_failed"
}
