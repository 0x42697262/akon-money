package com.wineff.akonmoney.ui.core.icons

private const val NAME_LIST_SEPARATOR = " "

enum class IconGroup {
    Food,
    Transport,
    Shopping,
    Bills,
    Health,
    Money,
    Home,
    Fun,
}

object IconGroups {
    val names: Map<IconGroup, List<String>> =
        mapOf(
            IconGroup.Food to
                (
                    "restaurant lunch_dining local_cafe coffee coffee_maker local_pizza ramen_dining " +
                        "bakery_dining fastfood icecream local_bar liquor wine_bar sports_bar " +
                        "breakfast_dining brunch_dining dinner_dining egg_alt rice_bowl kebab_dining " +
                        "tapas set_meal soup_kitchen cake cookie nutrition grocery local_grocery_store " +
                        "emoji_food_beverage takeout_dining delivery_dining kitchen blender skillet"
                    ).split(NAME_LIST_SEPARATOR),
            IconGroup.Transport to
                (
                    "directions_car directions_bus train subway tram local_taxi two_wheeler " +
                        "motorcycle pedal_bike electric_scooter directions_boat flight airport_shuttle " +
                        "local_gas_station ev_station local_parking toll commute directions_walk " +
                        "local_shipping car_repair car_rental luggage map"
                    ).split(NAME_LIST_SEPARATOR),
            IconGroup.Shopping to
                (
                    "shopping_cart shopping_bag shopping_basket storefront store local_mall sell " +
                        "redeem card_giftcard checkroom apparel styler diamond watch devices smartphone " +
                        "laptop headphones chair weekend local_offer loyalty receipt"
                    ).split(NAME_LIST_SEPARATOR),
            IconGroup.Bills to
                (
                    "receipt_long bolt electric_bolt water_drop wifi router phone_iphone sim_card tv " +
                        "local_fire_department gas_meter propane_tank home_work request_quote description " +
                        "calendar_month event_repeat autorenew subscriptions cloud mail"
                    ).split(NAME_LIST_SEPARATOR),
            IconGroup.Health to
                (
                    "medical_services local_hospital local_pharmacy medication vaccines " +
                        "health_and_safety favorite monitor_heart fitness_center sports_gymnastics " +
                        "self_improvement spa dentistry ophthalmology psychology stethoscope healing " +
                        "emergency glucose bloodtype"
                    ).split(NAME_LIST_SEPARATOR),
            IconGroup.Money to
                (
                    "payments account_balance account_balance_wallet savings attach_money " +
                        "currency_exchange credit_card paid price_check request_page monetization_on " +
                        "trending_up trending_down show_chart candlestick_chart pie_chart " +
                        "volunteer_activism handshake atm wallet money_off sync_alt"
                    ).split(NAME_LIST_SEPARATOR),
            IconGroup.Home to
                (
                    "home house apartment cottage bed bathtub shower chair_alt cleaning_services " +
                        "local_laundry_service iron yard grass pets child_care crib construction handyman " +
                        "plumbing light lightbulb key lock_open garage"
                    ).split(NAME_LIST_SEPARATOR),
            IconGroup.Fun to
                (
                    "sports_esports movie theaters music_note headphones celebration attractions " +
                        "casino sports_soccer sports_basketball hiking beach_access pool park camping " +
                        "luggage travel_explore photo_camera palette menu_book local_activity " +
                        "confirmation_number nightlife festival toys"
                    ).split(NAME_LIST_SEPARATOR),
        )
}
