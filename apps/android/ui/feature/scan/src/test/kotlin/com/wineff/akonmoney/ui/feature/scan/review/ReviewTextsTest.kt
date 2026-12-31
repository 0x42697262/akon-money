package com.wineff.akonmoney.ui.feature.scan.review

import com.wineff.akonmoney.domain.model.ScanLineReason
import org.junit.Test
import kotlin.test.assertEquals

class ReviewTextsTest {
    @Test
    fun `every not-used reason has its own text`() {
        val texts = ScanLineReason.entries.map { reasonText(it) }
        assertEquals(ScanLineReason.entries.size, texts.toSet().size)
    }
}
