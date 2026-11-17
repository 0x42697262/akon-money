package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ROW_HEIGHT_DP = 60
private const val ROW_COUNT = 40
private const val SCROLLED_INDEX = 20

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PinToTopTest {
    @get:Rule
    val compose = createComposeRule()

    private val rows = mutableStateOf((1..ROW_COUNT).map { "row-$it" })
    private lateinit var listState: LazyListState

    private fun show() {
        compose.setContent {
            listState = rememberLazyListState()
            val keys = rows.value
            PinToTopOnInsert(listState, keys.firstOrNull())
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(keys, key = { it }) { Text(it, Modifier.height(ROW_HEIGHT_DP.dp)) }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `rows inserted above the top stay visible when the list was at the top`() {
        show()
        rows.value = rows.value.drop(2)
        compose.waitForIdle()
        rows.value = listOf("restored-a", "restored-b") + rows.value
        compose.waitForIdle()

        assertEquals(0, listState.firstVisibleItemIndex)
        assertEquals(0, listState.firstVisibleItemScrollOffset)
    }

    @Test
    fun `a list scrolled away from the top keeps its place`() {
        show()
        runBlocking { listState.scrollToItem(SCROLLED_INDEX) }
        compose.waitForIdle()
        rows.value = listOf("new-row") + rows.value
        compose.waitForIdle()

        assertTrue(listState.firstVisibleItemIndex > 0)
        assertEquals("row-${SCROLLED_INDEX + 1}", listState.layoutInfo.visibleItemsInfo.first().key)
    }

    @Test
    fun `removing rows at the top does not jump`() {
        show()
        rows.value = rows.value.drop(1)
        compose.waitForIdle()

        assertEquals(0, listState.firstVisibleItemIndex)
        assertEquals("row-2", listState.layoutInfo.visibleItemsInfo.first().key)
    }
}
