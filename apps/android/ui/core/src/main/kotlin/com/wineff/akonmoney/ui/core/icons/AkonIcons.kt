package com.wineff.akonmoney.ui.core.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp

private const val ICON_SIZE = 24f
private const val VIEWPORT_SIZE = 960f

internal fun symbol(name: String, autoMirror: Boolean, pathData: String): ImageVector = ImageVector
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

    val FilterAlt: ImageVector by lazy {
        symbol(
            name = "FilterAlt",
            autoMirror = false,
            pathData =
            "M440-160q-17 0-28.5-11.5T400-200v-240L168-736q-15-20-4.5-42t36.5-22h560q26 0 36.5 22t-4.5 42" +
                "L560-440v240q0 17-11.5 28.5T520-160h-80Zm40-308 198-252H282l198 252Zm0 0Z",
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

    val Error: ImageVector by lazy {
        symbol(
            name = "Error",
            autoMirror = false,
            pathData =
            "M480-280q17 0 28.5-11.5T520-320q0-17-11.5-28.5T480-360q-17 0-28.5 11.5T440-320q0 17 11.5 28.5" +
                "T480-280Zm-40-160h80v-240h-80v240Zm40 360q-83 0-156-31.5T197-197q-54-54-85.5-127T80-480" +
                "q0-83 31.5-156T197-763q54-54 127-85.5T480-880q83 0 156 31.5T763-763q54 54 85.5 127T880-480" +
                "q0 83-31.5 156T763-197q-54 54-127 85.5T480-80Zm0-80q134 0 227-93t93-227q0-134-93-227" +
                "t-227-93q-134 0-227 93t-93 227q0 134 93 227t227 93Zm0-320Z",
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

    val Home: ImageVector by lazy {
        symbol(
            name = "Home",
            autoMirror = false,
            pathData =
            "M240-200h120v-240h240v240h120v-360L480-740 240-560v360Zm-80 80v-480l320-240 320 240v480H" +
                "520v-240h-80v240H160Zm320-350Z",
        )
    }

    val HomeFilled: ImageVector by lazy {
        symbol(
            name = "HomeFilled",
            autoMirror = false,
            pathData =
            "M160-120v-480l320-240 320 240v480H560v-280H400v280H160Z",
        )
    }

    val History: ImageVector by lazy {
        symbol(
            name = "History",
            autoMirror = false,
            pathData =
            "M480-120q-138 0-240.5-91.5T122-440h82q14 104 92.5 172T480-200q117 0 198.5-81.5T760-480q0" +
                "-117-81.5-198.5T480-760q-69 0-129 32t-101 88h110v80H120v-240h80v94q51-64 124.5-99T480-84" +
                "0q75 0 140.5 28.5t114 77q48.5 48.5 77 114T840-480q0 75-28.5 140.5t-77 114q-48.5 48.5-114" +
                " 77T480-120Zm112-192L440-464v-216h80v184l128 128-56 56Z",
        )
    }

    val Insights: ImageVector by lazy {
        symbol(
            name = "Insights",
            autoMirror = false,
            pathData =
            "M120-160q-33 0-56.5-23.5T40-240q0-33 23.5-56.5T120-320h10.5q4.5 0 9.5 2l182-182q-2-5-2-9" +
                ".5V-520q0-33 23.5-56.5T400-600q33 0 56.5 23.5T480-520q0 2-2 20l102 102q5-2 9.5-2h21q4.5 " +
                "0 9.5 2l142-142q-2-5-2-9.5V-560q0-33 23.5-56.5T840-640q33 0 56.5 23.5T920-560q0 33-23.5 " +
                "56.5T840-480h-10.5q-4.5 0-9.5-2L678-340q2 5 2 9.5v10.5q0 33-23.5 56.5T600-240q-33 0-56.5" +
                "-23.5T520-320v-10.5q0-4.5 2-9.5L420-442q-5 2-9.5 2H400q-2 0-20-2L198-260q2 5 2 9.5v10.5q" +
                "0 33-23.5 56.5T120-160Zm40-401-25-54-54-25 54-25 25-54 25 54 54 25-54 25-25 54Zm440-39-3" +
                "8-82-82-38 82-38 38-82 38 82 82 38-82 38-38 82Z",
        )
    }

    val MoreHoriz: ImageVector by lazy {
        symbol(
            name = "MoreHoriz",
            autoMirror = false,
            pathData =
            "M240-400q-33 0-56.5-23.5T160-480q0-33 23.5-56.5T240-560q33 0 56.5 23.5T320-480q0 33-23.5" +
                " 56.5T240-400Zm240 0q-33 0-56.5-23.5T400-480q0-33 23.5-56.5T480-560q33 0 56.5 23.5T560-4" +
                "80q0 33-23.5 56.5T480-400Zm240 0q-33 0-56.5-23.5T640-480q0-33 23.5-56.5T720-560q33 0 56." +
                "5 23.5T800-480q0 33-23.5 56.5T720-400Z",
        )
    }

    val Backspace: ImageVector by lazy {
        symbol(
            name = "Backspace",
            autoMirror = true,
            pathData =
            "M360-200q-20 0-37.5-9T294-234L120-480l174-246q11-16 28.5-25t37.5-9h400q33 0 56.5 23.5T84" +
                "0-680v400q0 33-23.5 56.5T760-200H360Zm400-80v-400 400Zm-400 0h400v-400H360L218-480l142 2" +
                "00Zm96-40 104-104 104 104 56-56-104-104 104-104-56-56-104 104-104-104-56 56 104 104-104 " +
                "104 56 56Z",
        )
    }

    val Notes: ImageVector by lazy {
        symbol(
            name = "Notes",
            autoMirror = false,
            pathData =
            "M120-240v-80h480v80H120Zm0-200v-80h720v80H120Zm0-200v-80h720v80H120Z",
        )
    }

    val Restore: ImageVector by lazy {
        symbol(
            name = "Restore",
            autoMirror = false,
            pathData =
            "M480-400q-33 0-56.5-23.5T400-480q0-33 23.5-56.5T480-560q33 0 56.5 23.5T560-480q0 33-23.5" +
                " 56.5T480-400Zm0 280q-139 0-241-91.5T122-440h82q14 104 92.5 172T480-200q117 0 198.5-81.5" +
                "T760-480q0-117-81.5-198.5T480-760q-69 0-129 32t-101 88h110v80H120v-240h80v94q51-64 124.5" +
                "-99T480-840q75 0 140.5 28.5t114 77q48.5 48.5 77 114T840-480q0 75-28.5 140.5t-77 114q-48." +
                "5 48.5-114 77T480-120Z",
        )
    }

    val Event: ImageVector by lazy {
        symbol(
            name = "Event",
            autoMirror = false,
            pathData =
            "M580-240q-42 0-71-29t-29-71q0-42 29-71t71-29q42 0 71 29t29 71q0 42-29 71t-71 29ZM200-80q" +
                "-33 0-56.5-23.5T120-160v-560q0-33 23.5-56.5T200-800h40v-80h80v80h320v-80h80v80h40q33 0 5" +
                "6.5 23.5T840-720v560q0 33-23.5 56.5T760-80H200Zm0-80h560v-400H200v400Zm0-480h560v-80H200" +
                "v80Zm0 0v-80 80Z",
        )
    }

    val Schedule: ImageVector by lazy {
        symbol(
            name = "Schedule",
            autoMirror = false,
            pathData =
            "m612-292 56-56-148-148v-184h-80v216l172 172ZM480-80q-83 0-156-31.5T197-197q-54-54-85.5-1" +
                "27T80-480q0-83 31.5-156T197-763q54-54 127-85.5T480-880q83 0 156 31.5T763-763q54 54 85.5 " +
                "127T880-480q0 83-31.5 156T763-197q-54 54-127 85.5T480-80Zm0-400Zm0 320q133 0 226.5-93.5T" +
                "800-480q0-133-93.5-226.5T480-800q-133 0-226.5 93.5T160-480q0 133 93.5 226.5T480-160Z",
        )
    }

    val OpenInFull: ImageVector by lazy {
        symbol(
            name = "OpenInFull",
            autoMirror = false,
            pathData =
            "M120-120v-320h80v184l504-504H520v-80h320v320h-80v-184L256-200h184v80H120Z",
        )
    }

    val Replay: ImageVector by lazy {
        symbol(
            name = "Replay",
            autoMirror = false,
            pathData =
            "M480-80q-75 0-140.5-28.5t-114-77q-48.5-48.5-77-114T120-440h80q0 117 81.5 198.5T480-160q1" +
                "17 0 198.5-81.5T760-440q0-117-81.5-198.5T480-720h-6l62 62-56 58-160-160 160-160 56 58-62" +
                " 62h6q75 0 140.5 28.5t114 77q48.5 48.5 77 114T840-440q0 75-28.5 140.5t-77 114q-48.5 48.5" +
                "-114 77T480-80Z",
        )
    }

    val ChevronLeft: ImageVector by lazy {
        symbol(
            name = "ChevronLeft",
            autoMirror = true,
            pathData =
            "M560-240 320-480l240-240 56 56-184 184 184 184-56 56Z",
        )
    }

    val ExpandMore: ImageVector by lazy {
        symbol(
            name = "ExpandMore",
            autoMirror = false,
            pathData =
            "M480-345 240-585l56-56 184 184 184-184 56 56-240 240Z",
        )
    }

    val Edit: ImageVector by lazy {
        symbol(
            name = "Edit",
            autoMirror = false,
            pathData =
            "M200-200h57l391-391-57-57-391 391v57Zm-80 80v-170l528-527q12-11 26.5-17t30.5-6q16 0 31 6" +
                "t26 18l55 56q12 11 17.5 26t5.5 30q0 16-5.5 30.5T817-647L290-120H120Zm640-584-56-56 56 56" +
                "Zm-141 85-28-29 57 57-29-28Z",
        )
    }

    val ContentCopy: ImageVector by lazy {
        symbol(
            name = "ContentCopy",
            autoMirror = false,
            pathData =
            "M360-240q-33 0-56.5-23.5T280-320v-480q0-33 23.5-56.5T360-880h360q33 0 56.5 23.5T800-800v" +
                "480q0 33-23.5 56.5T720-240H360Zm0-80h360v-480H360v480ZM200-80q-33 0-56.5-23.5T120-160v-5" +
                "60h80v560h440v80H200Zm160-240v-480 480Z",
        )
    }

    val Delete: ImageVector by lazy {
        symbol(
            name = "Delete",
            autoMirror = false,
            pathData =
            "M280-120q-33 0-56.5-23.5T200-200v-520h-40v-80h200v-40h240v40h200v80h-40v520q0 33-23.5 56" +
                ".5T680-120H280Zm400-600H280v520h400v-520ZM360-280h80v-360h-80v360Zm160 0h80v-360h-80v360" +
                "ZM280-720v520-520Z",
        )
    }

    val ReceiptLong: ImageVector by lazy {
        symbol(
            name = "ReceiptLong",
            autoMirror = false,
            pathData =
            "M240-80q-50 0-85-35t-35-85v-120h120v-560l60 60 60-60 60 60 60-60 60 60 60-60 60 60 60-60" +
                " 60 60 60-60v680q0 50-35 85t-85 35H240Zm480-80q17 0 28.5-11.5T760-200v-560H320v440h360v1" +
                "20q0 17 11.5 28.5T720-160ZM360-600v-80h240v80H360Zm0 120v-80h240v80H360Zm320-120q-17 0-2" +
                "8.5-11.5T640-640q0-17 11.5-28.5T680-680q17 0 28.5 11.5T720-640q0 17-11.5 28.5T680-600Zm0" +
                " 120q-17 0-28.5-11.5T640-520q0-17 11.5-28.5T680-560q17 0 28.5 11.5T720-520q0 17-11.5 28." +
                "5T680-480ZM240-160h360v-80H200v40q0 17 11.5 28.5T240-160Zm-40 0v-80 80Z",
        )
    }

    val MedicalServices: ImageVector by lazy {
        symbol(
            name = "MedicalServices",
            autoMirror = false,
            pathData =
            "M160-80q-33 0-56.5-23.5T80-160v-480q0-33 23.5-56.5T160-720h160v-80q0-33 23.5-56.5T400-88" +
                "0h160q33 0 56.5 23.5T640-800v80h160q33 0 56.5 23.5T880-640v480q0 33-23.5 56.5T800-80H160" +
                "Zm0-80h640v-480H160v480Zm240-560h160v-80H400v80ZM160-160v-480 480Zm280-200v120h80v-120h1" +
                "20v-80H520v-120h-80v120H320v80h120Z",
        )
    }

    val AccountBalance: ImageVector by lazy {
        symbol(
            name = "AccountBalance",
            autoMirror = false,
            pathData =
            "M200-280v-280h80v280h-80Zm240 0v-280h80v280h-80ZM80-120v-80h800v80H80Zm600-160v-280h80v2" +
                "80h-80ZM80-640v-80l400-200 400 200v80H80Zm178-80h444-444Zm0 0h444L480-830 258-720Z",
        )
    }

    val VolunteerActivism: ImageVector by lazy {
        symbol(
            name = "VolunteerActivism",
            autoMirror = false,
            pathData =
            "M640-440 474-602q-31-30-52.5-66.5T400-748q0-55 38.5-93.5T532-880q32 0 60 13.5t48 36.5q20" +
                "-23 48-36.5t60-13.5q55 0 93.5 38.5T880-748q0 43-21 79.5T807-602L640-440Zm0-112 109-107q1" +
                "9-19 35-40.5t16-48.5q0-22-15-37t-37-15q-14 0-26.5 5.5T700-778l-60 72-60-72q-9-11-21.5-16" +
                ".5T532-800q-22 0-37 15t-15 37q0 27 16 48.5t35 40.5l109 107ZM280-220l278 76 238-74q-5-9-1" +
                "4.5-15.5T760-240H558q-27 0-43-2t-33-8l-93-31 22-78 81 27q17 5 40 8t68 4q0-11-6.5-21T578-" +
                "354l-234-86h-64v220ZM40-80v-440h304q7 0 14 1.5t13 3.5l235 87q33 12 53.5 42t20.5 66h80q50" +
                " 0 85 33t35 87v40L560-60l-280-78v58H40Zm80-80h80v-280h-80v280Zm520-546Z",
        )
    }

    val Celebration: ImageVector by lazy {
        symbol(
            name = "Celebration",
            autoMirror = false,
            pathData =
            "M80-80 280-640 640-280ZM212-212 494-312 312-494ZM582-458 540-500 764-724Q796-756 841-756" +
                "Q886-756 918-724L942-700L900-658L876-682Q862-696 841-696Q820-696 806-682ZM422-618 380-66" +
                "0 404-684Q418-698 418-718Q418-738 404-752L378-778L420-820L446-794Q478-762 478-718Q478-67" +
                "4 446-642ZM502-538 460-580 604-724Q618-738 618-759Q618-780 604-794L540-858L582-900L646-8" +
                "36Q678-804 678-759Q678-714 646-682ZM662-378 620-420 684-484Q716-516 761-516Q806-516 838-" +
                "484L902-420L860-378L796-442Q782-456 761-456Q740-456 726-442ZM212-212Z",
        )
    }

    val SyncAlt: ImageVector by lazy {
        symbol(
            name = "SyncAlt",
            autoMirror = false,
            pathData =
            "M280-120 80-320 280-520 337-464 233-360H840V-280H233L337-176ZM680-440 623-496 727-600H12" +
                "0V-680H727L623-784L680-840L880-640Z",
        )
    }

    val Label: ImageVector by lazy {
        symbol(
            name = "Label",
            autoMirror = false,
            pathData =
            "M840-480 666-234q-11 16-28.5 25t-37.5 9H200q-33 0-56.5-23.5T120-280v-400q0-33 23.5-56.5T" +
                "200-760h400q20 0 37.5 9t28.5 25l174 246Zm-98 0L600-680H200v400h400l142-200Zm-542 0v200-4" +
                "00 200Z",
        )
    }

    val SelectAll: ImageVector by lazy {
        symbol(
            name = "SelectAll",
            autoMirror = false,
            pathData =
            "M280-280v-400h400v400H280Zm80-80h240v-240H360v240ZM200-200v80q-33 0-56.5-23.5T120-200h80Zm" +
                "-80-80v-80h80v80h-80Zm0-160v-80h80v80h-80Zm0-160v-80h80v80h-80Zm80-160h-80q0-33 23.5-56.5T" +
                "200-840v80Zm80 640v-80h80v80h-80Zm0-640v-80h80v80h-80Zm160 640v-80h80v80h-80Zm0-640v-80h80" +
                "v80h-80Zm160 640v-80h80v80h-80Zm0-640v-80h80v80h-80Zm160 640v-80h80q0 33-23.5 56.5T760-120" +
                "Zm0-160v-80h80v80h-80Zm0-160v-80h80v80h-80Zm0-160v-80h80v80h-80Zm0-160v-80q33 0 56.5 23.5T" +
                "840-760h-80Z",
        )
    }

    val NewLabel: ImageVector by lazy {
        symbol(
            name = "NewLabel",
            autoMirror = false,
            pathData =
            "M480-160v-80h120l180-240-180-240H160v200H80v-200q0-33 23.5-56.5T160-800h440q19 0 36 8.5t28" +
                " 23.5l216 288-216 288q-11 15-28 23.5t-36 8.5H480Zm-10-320ZM200-120v-120H80v-80h120v-120h80" +
                "v120h120v80H280v120h-80Z",
        )
    }

    val LabelOff: ImageVector by lazy {
        symbol(
            name = "LabelOff",
            autoMirror = false,
            pathData =
            "M0 0zm757-317-57-57 80-106-180-240H354l-80-80h326q19 0 36 8.5t28 23.5l216 288-123 163Zm-59" +
                "7 77h448L160-688v448ZM820-28 661-187q-10 13-24 20t-31 7H160q-33 0-56.5-23.5T80-240v-480q0-" +
                "11 2.5-20.5T90-758l-62-62 56-56L876-84l-56 56ZM567-547Zm-183 83Z",
        )
    }

    val Block: ImageVector by lazy {
        symbol(
            name = "Block",
            autoMirror = false,
            pathData =
            "M324-111.5Q251-143 197-197t-85.5-127Q80-397 80-480t31.5-156Q143-709 197-763t127-85.5Q397-8" +
                "80 480-880t156 31.5Q709-817 763-763t85.5 127Q880-563 880-480t-31.5 156Q817-251 763-197t-12" +
                "7 85.5Q563-80 480-80t-156-31.5ZM480-160q54 0 104-17.5t92-50.5L228-676q-33 42-50.5 92T160-4" +
                "80q0 134 93 227t227 93Zm252-124q33-42 50.5-92T800-480q0-134-93-227t-227-93q-54 0-104 17.5T" +
                "284-732l448 448ZM480-480Z",
        )
    }

    val DateRange: ImageVector by lazy {
        symbol(
            name = "DateRange",
            autoMirror = false,
            pathData =
            "M291.5-411.5Q280-423 280-440t11.5-28.5Q303-480 320-480t28.5 11.5Q360-457 360-440t-11.5 28." +
                "5Q337-400 320-400t-28.5-11.5Zm160 0Q440-423 440-440t11.5-28.5Q463-480 480-480t28.5 11.5Q52" +
                "0-457 520-440t-11.5 28.5Q497-400 480-400t-28.5-11.5Zm160 0Q600-423 600-440t11.5-28.5Q623-4" +
                "80 640-480t28.5 11.5Q680-457 680-440t-11.5 28.5Q657-400 640-400t-28.5-11.5ZM200-80q-33 0-5" +
                "6.5-23.5T120-160v-560q0-33 23.5-56.5T200-800h40v-80h80v80h320v-80h80v80h40q33 0 56.5 23.5T" +
                "840-720v560q0 33-23.5 56.5T760-80H200Zm0-80h560v-400H200v400Zm0-480h560v-80H200v80Zm0 0v-8" +
                "0 80Z",
        )
    }

    val DragHandle: ImageVector by lazy {
        symbol(
            name = "DragHandle",
            autoMirror = false,
            pathData =
            "M160-360v-80h640v80H160Zm0-160v-80h640v80H160Z",
        )
    }

    val CreateNewFolder: ImageVector by lazy {
        symbol(
            name = "CreateNewFolder",
            autoMirror = false,
            pathData =
            "M560-320h80v-80h80v-80h-80v-80h-80v80h-80v80h80v80ZM160-160q-33 0-56.5-23.5T80-240v-480q" +
                "0-33 23.5-56.5T160-800h240l80 80h320q33 0 56.5 23.5T880-640v400q0 33-23.5 56.5T800-160H1" +
                "60Zm0-80h640v-400H447l-80-80H160v480Zm0 0v-480 480Z",
        )
    }

    val Sell: ImageVector by lazy {
        symbol(
            name = "Sell",
            autoMirror = false,
            pathData =
            "M856-390 570-104q-12 12-27 18t-30 6q-15 0-30-6t-27-18L103-457q-11-11-17-25.5T80-513v-287" +
                "q0-33 23.5-56.5T160-880h287q16 0 31 6.5t26 17.5l352 353q12 12 17.5 27t5.5 30q0 15-5.5 29" +
                ".5T856-390ZM513-160l286-286-353-354H160v286l353 354ZM260-640q25 0 42.5-17.5T320-700q0-25" +
                "-17.5-42.5T260-760q-25 0-42.5 17.5T200-700q0 25 17.5 42.5T260-640Zm220 160Z",
        )
    }

    val AccountBalanceWallet: ImageVector by lazy {
        symbol(
            name = "AccountBalanceWallet",
            autoMirror = false,
            pathData =
            "M200-200v-560 560Zm0 80q-33 0-56.5-23.5T120-200v-560q0-33 23.5-56.5T200-840h560q33 0 56." +
                "5 23.5T840-760v100h-80v-100H200v560h560v-100h80v100q0 33-23.5 56.5T760-120H200Zm320-160q" +
                "-33 0-56.5-23.5T440-360v-240q0-33 23.5-56.5T520-680h280q33 0 56.5 23.5T880-600v240q0 33-" +
                "23.5 56.5T800-280H520Zm280-80v-240H520v240h280Zm-117.5-77.5Q700-455 700-480t-17.5-42.5Q6" +
                "65-540 640-540t-42.5 17.5Q580-505 580-480t17.5 42.5Q615-420 640-420t42.5-17.5Z",
        )
    }

    val SettingsBackupRestore: ImageVector by lazy {
        symbol(
            name = "SettingsBackupRestore",
            autoMirror = false,
            pathData =
            "M480-400q-33 0-56.5-23.5T400-480q0-33 23.5-56.5T480-560q33 0 56.5 23.5T560-480q0 33-23.5" +
                " 56.5T480-400Zm0 280q-139 0-241-91.5T122-440h82q14 104 92.5 172T480-200q117 0 198.5-81.5" +
                "T760-480q0-117-81.5-198.5T480-760q-69 0-129 32t-101 88h110v80H120v-240h80v94q51-64 124.5" +
                "-99T480-840q75 0 140.5 28.5t114 77q48.5 48.5 77 114T840-480q0 75-28.5 140.5t-77 114q-48." +
                "5 48.5-114 77T480-120Z",
        )
    }

    val Settings: ImageVector by lazy {
        symbol(
            name = "Settings",
            autoMirror = false,
            pathData =
            "M0 0zm370-80-16-128q-13-5-24.5-12T307-235l-119 50L78-375l103-78q-1-7-1-13.5v-27q0-6.5 1-" +
                "13.5L78-585l110-190 119 50q11-8 23-15t24-12l16-128h220l16 128q13 5 24.5 12t22.5 15l119-5" +
                "0 110 190-103 78q1 7 1 13.5v27q0 6.5-2 13.5l103 78-110 190-118-50q-11 8-23 15t-24 12L590" +
                "-80H370Zm70-80h79l14-106q31-8 57.5-23.5T639-327l99 41 39-68-86-65q5-14 7-29.5t2-31.5q0-1" +
                "6-2-31.5t-7-29.5l86-65-39-68-99 42q-22-23-48.5-38.5T533-694l-13-106h-79l-14 106q-31 8-57" +
                ".5 23.5T321-633l-99-41-39 68 86 64q-5 15-7 30t-2 32q0 16 2 31t7 30l-86 65 39 68 99-42q22" +
                " 23 48.5 38.5T427-266l13 106Zm42-180q58 0 99-41t41-99q0-58-41-99t-99-41q-59 0-99.5 41T34" +
                "2-480q0 58 40.5 99t99.5 41Zm-2-140Z",
        )
    }

    val BugReport: ImageVector by lazy {
        symbol(
            name = "BugReport",
            autoMirror = false,
            pathData =
            "M480-200q66 0 113-47t47-113v-160q0-66-47-113t-113-47q-66 0-113 47t-47 113v160q0 66 47 11" +
                "3t113 47Zm-80-120h160v-80H400v80Zm0-160h160v-80H400v80Zm80 40Zm0 320q-65 0-120.5-32T272-" +
                "240H160v-80h84q-3-20-3.5-40t-.5-40h-80v-80h80q0-20 .5-40t3.5-40h-84v-80h112q14-23 31.5-4" +
                "3t40.5-35l-64-66 56-56 86 86q28-9 57-9t57 9l88-86 56 56-66 66q23 15 41.5 34.5T688-640h11" +
                "2v80h-84q3 20 3.5 40t.5 40h80v80h-80q0 20-.5 40t-3.5 40h84v80H688q-32 56-87.5 88T480-120" +
                "Z",
        )
    }

    val Payments: ImageVector by lazy {
        symbol(
            name = "Payments",
            autoMirror = false,
            pathData =
            "M560-440q-50 0-85-35t-35-85q0-50 35-85t85-35q50 0 85 35t35 85q0 50-35 85t-85 35ZM280-320" +
                "q-33 0-56.5-23.5T200-400v-320q0-33 23.5-56.5T280-800h560q33 0 56.5 23.5T920-720v320q0 33" +
                "-23.5 56.5T840-320H280Zm80-80h400q0-33 23.5-56.5T840-480v-160q-33 0-56.5-23.5T760-720H36" +
                "0q0 33-23.5 56.5T280-640v160q33 0 56.5 23.5T360-400Zm440 240H120q-33 0-56.5-23.5T40-240v" +
                "-440h80v440h680v80ZM280-400v-320 320Z",
        )
    }

    val Folder: ImageVector by lazy {
        symbol(
            name = "Folder",
            autoMirror = false,
            pathData =
            "M160-160q-33 0-56.5-23.5T80-240v-480q0-33 23.5-56.5T160-800h240l80 80h320q33 0 56.5 23.5" +
                "T880-640v400q0 33-23.5 56.5T800-160H160Zm0-80h640v-400H447l-80-80H160v480Zm0 0v-480 480Z",
        )
    }
}
