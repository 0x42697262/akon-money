package com.wineff.akonmoney

import android.graphics.drawable.AdaptiveIconDrawable
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertIs
import kotlin.test.assertNotNull

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35])
class LauncherIconTest {
    @Test
    fun bothLauncherIconsCarryAMonochromeLayerForThemedIcons() {
        val context = ApplicationProvider.getApplicationContext<TestApplication>()
        listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round).forEach { id ->
            val icon = assertIs<AdaptiveIconDrawable>(ContextCompat.getDrawable(context, id))
            assertNotNull(icon.monochrome)
        }
    }
}
