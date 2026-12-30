package com.wineff.akonmoney

import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35])
class NoThirdPartyTelemetryTest {
    private val app: TestApplication = ApplicationProvider.getApplicationContext()

    @Test
    fun theMergedManifestStartsNoOnnxRuntimeTelemetryProvider() {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PROVIDERS)
        val providers = info.providers.orEmpty().map { it.name }
        assertTrue(providers.none { it.startsWith(ORT_PACKAGE) || TELEMETRY in it }, "providers: $providers")
    }

    private companion object {
        const val ORT_PACKAGE = "ai.onnxruntime"
        const val TELEMETRY = "Telemetry"
    }
}
