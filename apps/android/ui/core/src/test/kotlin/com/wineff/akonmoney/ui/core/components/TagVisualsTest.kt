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
    fun `a keyword inside a longer word does not name a vehicle or a drink`() {
        assertIcon(AkonIcons.MedicalServices, "Healthcare", "Health")
        assertIcon(AkonIcons.ShoppingCart, "Skincare", "Shopping")
        assertIcon(AkonIcons.MedicalServices, "Cardio", "Health")
        assertIcon(AkonIcons.ShoppingCart, "Scarf", "Shopping")
        assertIcon(AkonIcons.AccountBalance, "Credit Card", "Banking")
        assertIcon(AkonIcons.Label, "Pet Care", "Custom")
        assertIcon(AkonIcons.Label, "Vegas Trip", "Custom")
    }

    @Test
    fun `keywords match whole words whatever their case or punctuation`() {
        assertIcon(AkonIcons.DirectionsCar, "CAR wash", "Custom")
        assertIcon(AkonIcons.DirectionsCar, "Grab/Taxi", "Custom")
        assertIcon(AkonIcons.Coffee, "Morning-coffee", "Food")
        assertIcon(AkonIcons.Coffee, "Cafe", "Food")
    }

    @Test
    fun `a simple plural of a keyword still names a vehicle or a drink`() {
        assertIcon(AkonIcons.DirectionsCar, "Cars", "Custom")
        assertIcon(AkonIcons.DirectionsCar, "Taxis", "Custom")
        assertIcon(AkonIcons.DirectionsCar, "Gases", "Bills")
        assertIcon(AkonIcons.Coffee, "Cafes", "Food")
        assertIcon(AkonIcons.Coffee, "Coffees", "Food")
    }

    @Test
    fun `an es plural counts only after a hissing ending`() {
        assertIcon(AkonIcons.Label, "Cares", "Custom")
        assertIcon(AkonIcons.MedicalServices, "Day Cares", "Health")
    }

    @Test
    fun `a CamelCase compound splits into its words`() {
        assertIcon(AkonIcons.DirectionsCar, "GrabCar", "Transport")
        assertIcon(AkonIcons.DirectionsCar, "GrabFood", "Food")
        assertIcon(AkonIcons.Coffee, "MorningCoffee", "Food")
        assertIcon(AkonIcons.DirectionsCar, "ATMTaxi", "Custom")
        assertIcon(AkonIcons.MedicalServices, "HealthCare", "Health")
        assertIcon(AkonIcons.ShoppingCart, "SkinCare", "Shopping")
    }

    @Test
    fun `every legacy seed tag keeps its icon`() {
        val food = listOf("Daily Food", "Grocery", "Snacks", "Eating Out", "Cats")
        val bills =
            listOf("Rent", "Water", "Electricity", "Laundry", "Internet", "Medicine", "Hygiene", "Miscellaneous")
        val shopping =
            listOf(
                "Shopping", "Gifts", "Personal", "Gadgets", "Clothes", "Good Services", "Fun", "Date",
                "Subscriptions", "Appliances",
            )
        val banking = listOf("Bank", "ATM Fees", "Savings", "CC Payment", "Bank Fee")
        val giving = listOf("Give", "Debt", "Loan", "Lent", "Documents")
        food.forEach { assertIcon(AkonIcons.Restaurant, it, "Food") }
        bills.forEach { assertIcon(AkonIcons.ReceiptLong, it, "Bills") }
        listOf("Transport", "Gas").forEach { assertIcon(AkonIcons.DirectionsCar, it, "Bills") }
        shopping.forEach { assertIcon(AkonIcons.ShoppingCart, it, "Shopping") }
        listOf("Investment", "Stocks").forEach { assertIcon(AkonIcons.Savings, it, "Investment") }
        assertIcon(AkonIcons.MedicalServices, "Health", "Health")
        banking.forEach { assertIcon(AkonIcons.AccountBalance, it, "Banking") }
        giving.forEach { assertIcon(AkonIcons.VolunteerActivism, it, "Giving") }
        listOf("Loss", "Untracked").forEach { assertIcon(AkonIcons.Label, it, "Other") }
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
