package com.wineff.akonmoney

import com.wineff.akonmoney.shell.screenName
import com.wineff.akonmoney.ui.core.navigation.Route
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SyncScreenLogTest {
    @Test
    fun `sync screens log fixed names and never the account name in the route`() {
        val expected =
            mapOf(
                Route.Sync to "sync",
                Route.SyncCreateAccount to "sync_create_account",
                Route.SyncChangePassphrase to "sync_change_passphrase",
                Route.SyncResetServer to "sync_reset_server",
                Route.SyncSignIn("juan.delacruz@example.org") to "sync_sign_in",
                Route.SyncRecover("juan.delacruz@example.org") to "sync_recover",
            )

        val logged = expected.mapValues { (route, _) -> screenName(route) }

        assertEquals(expected, logged)
        assertFalse(logged.values.any { it.contains("juan") })
    }
}
