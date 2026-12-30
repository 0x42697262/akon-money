package com.wineff.akonmoney.ui.core.components

import androidx.compose.ui.graphics.vector.ImageVector
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import kotlin.test.Test
import kotlin.test.assertEquals

class TagVisualsTest {
    private fun assertIcon(expected: ImageVector, name: String, category: String) {
        assertEquals(expected.name, tagIcon(name, category).name, "$name in $category")
    }

    @Test
    fun `the default categories of a new install each get their own icon`() {
        assertIcon(AkonIcons.Restaurant, "Groceries", "Food")
        assertIcon(AkonIcons.DirectionsCar, "Public Transit", "Transport")
        assertIcon(AkonIcons.Home, "Rent", "Housing & Bills")
        assertIcon(AkonIcons.ShoppingCart, "Household", "Shopping")
        assertIcon(AkonIcons.MedicalServices, "Doctor", "Health")
        assertIcon(AkonIcons.Celebration, "Entertainment", "Fun")
        assertIcon(AkonIcons.SyncAlt, "Card Payment", "Transfers")
        assertIcon(AkonIcons.Label, "Education", "Other")
    }

    @Test
    fun `category names match whatever their case and surrounding spaces`() {
        assertIcon(AkonIcons.Home, "Water", " housing & BILLS ")
        assertIcon(AkonIcons.Celebration, "Travel", "FUN")
        assertIcon(AkonIcons.SyncAlt, "Savings", "transfers")
    }

    @Test
    fun `default tag names that name a vehicle or a drink keep the name icon`() {
        assertIcon(AkonIcons.Coffee, "Coffee & Snacks", "Food")
        assertIcon(AkonIcons.DirectionsCar, "Taxi & Ride-hailing", "Transport")
        assertIcon(AkonIcons.DirectionsCar, "Parking & Tolls", "Transport")
    }

    @Test
    fun `a card or care in a default tag name is not read as a car`() {
        assertIcon(AkonIcons.MedicalServices, "Personal Care", "Health")
        assertIcon(AkonIcons.SyncAlt, "Card Payment", "Transfers")
        assertIcon(AkonIcons.SyncAlt, "Cards", "Transfers")
    }

    @Test
    fun `a car inside a longer word still names a vehicle`() {
        assertIcon(AkonIcons.DirectionsCar, "Carwash", "Custom")
        assertIcon(AkonIcons.DirectionsCar, "Gasoline", "Bills")
        assertIcon(AkonIcons.Coffee, "Coffeeshop-run", "Food")
    }

    @Test
    fun `the legacy categories and tag names keep their icons`() {
        assertIcon(AkonIcons.Restaurant, "Daily Food", "Food")
        assertIcon(AkonIcons.ReceiptLong, "Rent", "Bills")
        assertIcon(AkonIcons.DirectionsCar, "Transport", "Bills")
        assertIcon(AkonIcons.ShoppingCart, "Fun", "Shopping")
        assertIcon(AkonIcons.Savings, "Stocks", "Investment")
        assertIcon(AkonIcons.MedicalServices, "Health", "Health")
        assertIcon(AkonIcons.AccountBalance, "Savings", "Banking")
        assertIcon(AkonIcons.VolunteerActivism, "Loan", "Giving")
        assertIcon(AkonIcons.Label, "Untracked", "Other")
        assertIcon(AkonIcons.Label, "Board Games", "Custom")
    }
}
