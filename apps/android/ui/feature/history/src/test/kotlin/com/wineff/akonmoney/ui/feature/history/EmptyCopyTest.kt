package com.wineff.akonmoney.ui.feature.history

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class EmptyCopyTest {
    @Test
    fun `the empty History points to the Add button`() {
        val message = RuntimeEnvironment.getApplication().getString(R.string.history_empty_message)
        assertEquals("Add one with the Add button.", message)
    }
}
