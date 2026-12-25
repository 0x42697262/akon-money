package com.wineff.akonmoney.data.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NoticesTest {
    @Test
    fun `the bsd and mit notices the app must carry are bundled with their full text`() {
        val notices = ThirdPartyNotices.load()
        assertEquals(listOf("curve25519-dalek", "subtle", "SecLists passwords blocklist"), notices.map { it.component })
        val dalek = notices.first { it.component == "curve25519-dalek" }
        assertEquals("BSD-3-Clause", dalek.license)
        assertTrue("isis agora lovecruft" in dalek.text && "Redistribution and use" in dalek.text)
        assertTrue("Redistribution and use" in notices.first { it.component == "subtle" }.text)
        val blocklist = notices.last()
        assertEquals("MIT", blocklist.license)
        assertTrue("Permission is hereby granted" in blocklist.text)
    }
}
