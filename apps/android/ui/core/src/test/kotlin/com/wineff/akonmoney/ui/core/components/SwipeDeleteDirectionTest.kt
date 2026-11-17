package com.wineff.akonmoney.ui.core.components

import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.ui.unit.LayoutDirection
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SwipeDeleteDirectionTest {
    @Test
    fun `swipe left deletes when the row moves toward the start in left to right layouts`() {
        assertEquals(SwipeToDismissBoxValue.EndToStart, SwipeDelete.Left.deleteDirection(LayoutDirection.Ltr))
        assertEquals(SwipeToDismissBoxValue.StartToEnd, SwipeDelete.Right.deleteDirection(LayoutDirection.Ltr))
    }

    @Test
    fun `physical directions flip in right to left layouts`() {
        assertEquals(SwipeToDismissBoxValue.StartToEnd, SwipeDelete.Left.deleteDirection(LayoutDirection.Rtl))
        assertEquals(SwipeToDismissBoxValue.EndToStart, SwipeDelete.Right.deleteDirection(LayoutDirection.Rtl))
    }

    @Test
    fun `off never deletes`() {
        assertNull(SwipeDelete.Off.deleteDirection(LayoutDirection.Ltr))
        assertNull(SwipeDelete.Off.deleteDirection(LayoutDirection.Rtl))
    }

    @Test
    fun `only the chosen direction counts as a delete`() {
        val left = SwipeDelete.Left.deleteDirection(LayoutDirection.Ltr)
        assertTrue(deletes(left, SwipeToDismissBoxValue.EndToStart))
        assertFalse(deletes(left, SwipeToDismissBoxValue.StartToEnd))
        assertFalse(deletes(left, SwipeToDismissBoxValue.Settled))
        assertFalse(deletes(null, SwipeToDismissBoxValue.EndToStart))
        assertFalse(deletes(null, SwipeToDismissBoxValue.StartToEnd))
    }
}
