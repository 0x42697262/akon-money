package com.wineff.akonmoney.ui.core.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp

private const val ICON_SIZE = 24f
private const val VIEWPORT_SIZE = 960f

private fun symbol(name: String, autoMirror: Boolean, pathData: String): ImageVector = ImageVector
    .Builder(
        name = name,
        defaultWidth = ICON_SIZE.dp,
        defaultHeight = ICON_SIZE.dp,
        viewportWidth = VIEWPORT_SIZE,
        viewportHeight = VIEWPORT_SIZE,
        autoMirror = autoMirror,
    ).apply {
        group(translationY = VIEWPORT_SIZE) {
            addPath(pathData = addPathNodes(pathData), fill = SolidColor(Color.Black))
        }
    }.build()

object AkonIcons {
    val ArrowBack: ImageVector by lazy {
        symbol(
            name = "ArrowBack",
            autoMirror = true,
            pathData =
            "m313-440 224 224-57 56-320-320 320-320 57 56-224 224h487v80H313Z",
        )
    }

    val Close: ImageVector by lazy {
        symbol(
            name = "Close",
            autoMirror = false,
            pathData =
            "m256-200-56-56 224-224-224-224 56-56 224 224 224-224 56 56-224 224 224 224-56 56-224-224-224 224" +
                "Z",
        )
    }

    val MoreVert: ImageVector by lazy {
        symbol(
            name = "MoreVert",
            autoMirror = false,
            pathData =
            "M480-160q-33 0-56.5-23.5T400-240q0-33 23.5-56.5T480-320q33 0 56.5 23.5T560-240" +
                "q0 33-23.5 56.5T480-160Zm0-240q-33 0-56.5-23.5T400-480q0-33 23.5-56.5T480-560" +
                "q33 0 56.5 23.5T560-480q0 33-23.5 56.5T480-400Zm0-240q-33 0-56.5-23.5T400-720" +
                "q0-33 23.5-56.5T480-800q33 0 56.5 23.5T560-720q0 33-23.5 56.5T480-640Z",
        )
    }

    val Search: ImageVector by lazy {
        symbol(
            name = "Search",
            autoMirror = false,
            pathData =
            "M784-120 532-372q-30 24-69 38t-83 14q-109 0-184.5-75.5T120-580q0-109 75.5-184.5T380-840" +
                "q109 0 184.5 75.5T640-580q0 44-14 83t-38 69l252 252-56 56ZM380-400q75 0 127.5-52.5" +
                "T560-580q0-75-52.5-127.5T380-760q-75 0-127.5 52.5T200-580q0 75 52.5 127.5T380-400Z",
        )
    }

    val Check: ImageVector by lazy {
        symbol(
            name = "Check",
            autoMirror = false,
            pathData =
            "M382-240 154-468l57-57 171 171 367-367 57 57-424 424Z",
        )
    }

    val Add: ImageVector by lazy {
        symbol(
            name = "Add",
            autoMirror = false,
            pathData =
            "M440-440H200v-80h240v-240h80v240h240v80H520v240h-80v-240Z",
        )
    }

    val ChevronRight: ImageVector by lazy {
        symbol(
            name = "ChevronRight",
            autoMirror = true,
            pathData =
            "M504-480 320-664l56-56 240 240-240 240-56-56 184-184Z",
        )
    }

    val FilterList: ImageVector by lazy {
        symbol(
            name = "FilterList",
            autoMirror = false,
            pathData =
            "M400-240v-80h160v80H400ZM240-440v-80h480v80H240ZM120-640v-80h720v80H120Z",
        )
    }

    val Palette: ImageVector by lazy {
        symbol(
            name = "Palette",
            autoMirror = false,
            pathData =
            "M480-80q-82 0-155-31.5t-127.5-86Q143-252 111.5-325T80-480q0-83 32.5-156t88-127" +
                "Q256-817 330-848.5T488-880q80 0 151 27.5t124.5 76q53.5 48.5 85 115T880-518" +
                "q0 115-70 176.5T640-280h-74q-9 0-12.5 5t-3.5 11q0 12 15 34.5t15 51.5q0 50-27.5 74T480-80" +
                "Zm0-400Zm-177 23q17-17 17-43t-17-43q-17-17-43-17t-43 17q-17 17-17 43t17 43q17 17 43 17" +
                "t43-17Zm120-160q17-17 17-43t-17-43q-17-17-43-17t-43 17q-17 17-17 43t17 43q17 17 43 17" +
                "t43-17Zm200 0q17-17 17-43t-17-43q-17-17-43-17t-43 17q-17 17-17 43t17 43q17 17 43 17" +
                "t43-17Zm120 160q17-17 17-43t-17-43q-17-17-43-17t-43 17q-17 17-17 43t17 43q17 17 43 17" +
                "t43-17ZM480-160q9 0 14.5-5t5.5-13q0-14-15-33t-15-57q0-42 29-67t71-25h70q66 0 113-38.5" +
                "T800-518q0-121-92.5-201.5T488-800q-136 0-232 93t-96 227q0 133 93.5 226.5T480-160Z",
        )
    }

    val Restaurant: ImageVector by lazy {
        symbol(
            name = "Restaurant",
            autoMirror = false,
            pathData =
            "M280-80v-366q-51-14-85.5-56T160-600v-280h80v280h40v-280h80v280h40v-280h80v280" +
                "q0 56-34.5 98T360-446v366h-80Zm400 0v-320H560v-280q0-83 58.5-141.5T760-880v800h-80Z",
        )
    }

    val DirectionsCar: ImageVector by lazy {
        symbol(
            name = "DirectionsCar",
            autoMirror = false,
            pathData =
            "M240-200v40q0 17-11.5 28.5T200-120h-40q-17 0-28.5-11.5T120-160v-320l84-240q6-18 21.5-29" +
                "t34.5-11h440q19 0 34.5 11t21.5 29l84 240v320q0 17-11.5 28.5T800-120h-40q-17 0-28.5-11.5" +
                "T720-160v-40H240Zm-8-360h496l-42-120H274l-42 120Zm-32 80v200-200Zm100 160q25 0 42.5-17.5" +
                "T360-380q0-25-17.5-42.5T300-440q-25 0-42.5 17.5T240-380q0 25 17.5 42.5T300-320Zm360 0" +
                "q25 0 42.5-17.5T720-380q0-25-17.5-42.5T660-440q-25 0-42.5 17.5T600-380q0 25 17.5 42.5" +
                "T660-320Zm-460 40h560v-200H200v200Z",
        )
    }

    val Coffee: ImageVector by lazy {
        symbol(
            name = "Coffee",
            autoMirror = false,
            pathData =
            "M440-240q-117 0-198.5-81.5T160-520v-240q0-33 23.5-56.5T240-840h500q58 0 99 41t41 99" +
                "q0 58-41 99t-99 41h-20v40q0 117-81.5 198.5T440-240ZM240-640h400v-120H240v120Zm200 320" +
                "q83 0 141.5-58.5T640-520v-40H240v40q0 83 58.5 141.5T440-320Zm280-320h20q25 0 42.5-17.5" +
                "T800-700q0-25-17.5-42.5T740-760h-20v120ZM160-120v-80h640v80H160Zm280-440Z",
        )
    }

    val ShoppingCart: ImageVector by lazy {
        symbol(
            name = "ShoppingCart",
            autoMirror = false,
            pathData =
            "M223.5-103.5Q200-127 200-160t23.5-56.5Q247-240 280-240t56.5 23.5Q360-193 360-160" +
                "t-23.5 56.5Q313-80 280-80t-56.5-23.5Zm400 0Q600-127 600-160t23.5-56.5Q647-240 680-240" +
                "t56.5 23.5Q760-193 760-160t-23.5 56.5Q713-80 680-80t-56.5-23.5ZM246-720l96 200h280" +
                "l110-200H246Zm-38-80h590q23 0 35 20.5t1 41.5L692-482q-11 20-29.5 31T622-440H324l-44 80" +
                "h480v80H280q-45 0-68-39.5t-2-78.5l54-98-144-304H40v-80h130l38 80Zm134 280h280-280Z",
        )
    }

    val Savings: ImageVector by lazy {
        symbol(
            name = "Savings",
            autoMirror = false,
            pathData =
            "M668.5-531.5Q680-543 680-560t-11.5-28.5Q657-600 640-600t-28.5 11.5Q600-577 600-560" +
                "t11.5 28.5Q623-520 640-520t28.5-11.5ZM320-600h200v-80H320v80ZM180-120q-34-114-67-227.5" +
                "T80-580q0-92 64-156t156-64h200q29-38 70.5-59t89.5-21q25 0 42.5 17.5T720-820q0 6-1.5 12" +
                "t-3.5 11q-4 11-7.5 22.5T702-751l91 91h87v279l-113 37-67 224H480v-80h-80v80H180Zm60-80h80" +
                "v-80h240v80h80l62-206 98-33v-141h-40L620-720q0-20 2.5-38.5T630-796q-29 8-51 27.5T547-720" +
                "H300q-58 0-99 41t-41 99q0 98 27 191.5T240-200Zm240-298Z",
        )
    }

    val Info: ImageVector by lazy {
        symbol(
            name = "Info",
            autoMirror = false,
            pathData =
            "M440-280h80v-240h-80v240Zm68.5-331.5Q520-623 520-640t-11.5-28.5Q497-680 480-680" +
                "t-28.5 11.5Q440-657 440-640t11.5 28.5Q463-600 480-600t28.5-11.5ZM480-80q-83 0-156-31.5" +
                "T197-197q-54-54-85.5-127T80-480q0-83 31.5-156T197-763q54-54 127-85.5T480-880" +
                "q83 0 156 31.5T763-763q54 54 85.5 127T880-480q0 83-31.5 156T763-197q-54 54-127 85.5" +
                "T480-80Zm0-80q134 0 227-93t93-227q0-134-93-227t-227-93q-134 0-227 93t-93 227" +
                "q0 134 93 227t227 93Zm0-320Z",
        )
    }
}
