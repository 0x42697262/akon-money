package com.wineff.akonmoney

import android.os.Bundle
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

class FreshStartContainer(private val fake: FakeContainer = FakeContainer()) : AppContainer by fake {
    var freshStarts = 0
        private set

    override fun onFreshStart() {
        freshStarts++
    }
}

class FreshStartApplication : AkonApplication() {
    override val container: FreshStartContainer by lazy { FreshStartContainer() }

    override fun processLifecycle(): Lifecycle = TestProcess().lifecycle
}

@RunWith(AndroidJUnit4::class)
@Config(application = FreshStartApplication::class, sdk = [35], qualifiers = "w400dp-h1600dp")
class FreshStartTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: FreshStartApplication = ApplicationProvider.getApplicationContext()
    private val controllers = mutableListOf<ActivityController<MainActivity>>()

    @After
    fun close() {
        controllers.forEach { it.pause().stop().destroy() }
    }

    @Test
    fun aFreshStartSweepsEarlierCapturesAndARestoredStartKeepsThem() {
        val first = Robolectric.buildActivity(MainActivity::class.java).setup().also(controllers::add)
        compose.waitForIdle()
        assertEquals(1, app.container.freshStarts)

        val saved = Bundle()
        first.saveInstanceState(saved)
        Robolectric.buildActivity(MainActivity::class.java).setup(saved).also(controllers::add)
        compose.waitForIdle()

        assertEquals(1, app.container.freshStarts, "a restored crop may still need its photo")
    }
}
