package com.wineff.akonmoney.ui.feature.editor

import com.wineff.akonmoney.domain.preferences.RepeatLabel
import kotlin.test.Test
import kotlin.test.assertEquals

class RepeatChipLabelTest {
    @Test
    fun `repeat chips use the first tag by default and the note otherwise`() {
        assertEquals(
            RepeatChipLabel.FirstTag(TRANSPORT, "₱245"),
            repeatChipLabel("Grab to office", listOf(TRANSPORT, FOOD), "₱245", RepeatLabel.FirstTag),
        )
        assertEquals(
            RepeatChipLabel.Note("Grab to office", "₱245"),
            repeatChipLabel("Grab to office", listOf(TRANSPORT), "₱245", RepeatLabel.Note),
        )
        assertEquals(
            RepeatChipLabel.Note("Lunch", "₱95"),
            repeatChipLabel("Lunch", emptyList(), "₱95", RepeatLabel.FirstTag),
        )
        assertEquals(RepeatChipLabel.Note(null, "₱95"), repeatChipLabel("  ", emptyList(), "₱95", RepeatLabel.FirstTag))
    }
}
