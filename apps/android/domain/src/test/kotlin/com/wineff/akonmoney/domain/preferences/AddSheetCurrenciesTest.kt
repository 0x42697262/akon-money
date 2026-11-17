package com.wineff.akonmoney.domain.preferences

import kotlin.test.Test
import kotlin.test.assertEquals

class AddSheetCurrenciesTest {
    @Test
    fun unsetMeansTheMainCurrencyAndUsd() {
        assertEquals(listOf("PHP", "USD"), Preferences().addSheetCurrencies("PHP"))
        assertEquals(listOf("USD"), Preferences().addSheetCurrencies("USD"))
    }

    @Test
    fun theMainCurrencyAlwaysComesFirst() {
        val prefs = Preferences(addSheetCurrencyCodes = listOf("JPY", "PHP", "AED"))
        assertEquals(listOf("PHP", "JPY", "AED"), prefs.addSheetCurrencies("PHP"))
        assertEquals(listOf("EUR", "JPY", "PHP", "AED"), prefs.addSheetCurrencies("EUR"))
    }
}
