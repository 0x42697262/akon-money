package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.domain.sync.ThirdPartyNotice

object ThirdPartyNotices {
    private val BUNDLED = listOf(
        Triple("curve25519-dalek", "BSD-3-Clause", "curve25519-dalek.txt"),
        Triple("subtle", "BSD-3-Clause", "subtle.txt"),
        Triple("SecLists passwords blocklist", "MIT", "seclists-blocklist.txt"),
    )

    fun load(): List<ThirdPartyNotice> = BUNDLED.map { (component, license, file) ->
        val text = checkNotNull(ThirdPartyNotices::class.java.classLoader)
            .getResourceAsStream(SyncConstants.NOTICES_DIR + file)
            ?.use { it.readBytes().toString(Charsets.UTF_8) }
            .orEmpty()
        ThirdPartyNotice(component, license, text)
    }
}
