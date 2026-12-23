package com.wineff.akonmoney

import android.content.ComponentName
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35])
class SoftInputModeTest {
    @Test
    fun theMainActivityResizesForTheKeyboardSoComposeGetsImeInsets() {
        val context = ApplicationProvider.getApplicationContext<TestApplication>()
        val info = context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        assertEquals(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
            info.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST,
        )
    }
}
