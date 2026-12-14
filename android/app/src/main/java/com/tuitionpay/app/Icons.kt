package com.tuitionpay.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * Line icons matching the approved prototype's SVG symbol set
 * (24x24, stroke 2, round caps/joins). No emoji anywhere in the app.
 */
private fun lineIcon(name: String, vararg paths: String, strokeWidth: Float = 2f): ImageVector {
    val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    paths.forEach { d ->
        b.addPath(
            PathParser().parsePathString(d).toNodes(),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        )
    }
    return b.build()
}

object Ic {
    val Home = lineIcon("home", "M3 10.5 12 3l9 7.5", "M5 9.5V21h14V9.5", "M9.5 21v-6h5v6")
    val Users = lineIcon("users",
        "M5.5 8a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0",
        "M2.5 20c.8-3.4 3.4-5.2 6.5-5.2s5.7 1.8 6.5 5.2",
        "M16 5a3.5 3.5 0 0 1 0 6.6M18.5 15.2c1.6.8 2.7 2.4 3 4.8")
    val Wallet = lineIcon("wallet",
        "M3 7a2 2 0 0 1 2-2h13a1 1 0 0 1 1 1v2",
        "M3 7v11a2 2 0 0 0 2 2h15a1 1 0 0 0 1-1v-8a1 1 0 0 0-1-1H5a2 2 0 0 1-2-2Z",
        "M15.5 15h2")
    val Receipt = lineIcon("receipt",
        "M5 3.5h14V21l-2.3-1.6L14.3 21l-2.3-1.6L9.7 21l-2.4-1.6L5 21V3.5Z",
        "M8.5 8h7M8.5 12h7")
    val Grid = lineIcon("grid",
        "M5.5 3.5h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2h-3a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2Z",
        "M15.5 3.5h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2h-3a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2Z",
        "M5.5 13.5h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2h-3a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2Z",
        "M15.5 13.5h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2h-3a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2Z")
    val Bell = lineIcon("bell",
        "M18 9a6 6 0 1 0-12 0c0 6-2.5 7-2.5 7h17S18 15 18 9", "M10 20a2.2 2.2 0 0 0 4 0")
    val Search = lineIcon("search", "M4 11a7 7 0 1 0 14 0a7 7 0 1 0-14 0", "m20.5 20.5-4.6-4.6")
    val Plus = lineIcon("plus", "M12 5v14M5 12h14", strokeWidth = 2.4f)
    val ChevR = lineIcon("chevR", "m9 5 7 7-7 7", strokeWidth = 2.2f)
    val ChevL = lineIcon("chevL", "m15 5-7 7 7 7", strokeWidth = 2.2f)
    val Eye = lineIcon("eye",
        "M2.5 12S6 5 12 5s9.5 7 9.5 7-3.5 7-9.5 7-9.5-7-9.5-7Z",
        "M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0")
    val Lock = lineIcon("lock",
        "M7 10.5h10a2.5 2.5 0 0 1 2.5 2.5v5A2.5 2.5 0 0 1 17 20.5H7A2.5 2.5 0 0 1 4.5 18v-5A2.5 2.5 0 0 1 7 10.5Z",
        "M8 10.5V8a4 4 0 0 1 8 0v2.5")
    val Mail = lineIcon("mail",
        "M5.5 5.5h13A2.5 2.5 0 0 1 21 8v8a2.5 2.5 0 0 1-2.5 2.5h-13A2.5 2.5 0 0 1 3 16V8a2.5 2.5 0 0 1 2.5-2.5Z",
        "m3.5 7 8.5 6 8.5-6")
    val Phone = lineIcon("phone",
        "M5 3.5h4l1.5 5-2.3 1.7a13 13 0 0 0 5.6 5.6l1.7-2.3 5 1.5v4a2 2 0 0 1-2.2 2A17.5 17.5 0 0 1 3 5.7 2 2 0 0 1 5 3.5Z")
    val Download = lineIcon("download", "M12 4v11m0 0 4.5-4.5M12 15 7.5 10.5", "M4 19.5h16")
    val Share = lineIcon("share",
        "M3 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0",
        "M15 5.5a3 3 0 1 0 6 0a3 3 0 1 0-6 0",
        "M15 18.5a3 3 0 1 0 6 0a3 3 0 1 0-6 0",
        "m8.7 10.6 6.6-3.7M8.7 13.4l6.6 3.7")
    val Check = lineIcon("check", "m4.5 12.5 5 5 10-11", strokeWidth = 2.6f)
    val CheckCircle = lineIcon("checkCircle",
        "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0", "m8.5 12.2 2.6 2.6 4.9-5.6")
    val Clock = lineIcon("clock", "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0", "M12 7.5V12l3 2")
    val Sliders = lineIcon("sliders",
        "M4 7h9M17 7h3M4 17h3M11 17h9",
        "M12.8 7a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0",
        "M6.8 17a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0-4.4 0")
    val Shield = lineIcon("shield",
        "M12 3 5 5.8v5.4c0 4.6 3 7.7 7 9.3 4-1.6 7-4.7 7-9.3V5.8L12 3Z",
        "m9 11.8 2.2 2.2L15.5 9.7")
    val Logout = lineIcon("logout",
        "M14 4h4a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-4", "m10 8-4 4 4 4M6 12h11")
    val Book = lineIcon("book",
        "M12 6c-1.8-1.6-4.2-2.3-8-2.3v14.6c3.8 0 6.2.7 8 2.3 1.8-1.6 4.2-2.3 8-2.3V3.7c-3.8 0-6.2.7-8 2.3Z",
        "M12 6v14.6")
    val Msg = lineIcon("msg",
        "M21 11.5a8.5 8.5 0 0 1-12.4 7.5L3 21l2-5.4A8.5 8.5 0 1 1 21 11.5Z")
    val Edit = lineIcon("edit",
        "M16.8 4.2a2.3 2.3 0 0 1 3.3 3.3L8.5 19.1 4 20.5l1.4-4.5L16.8 4.2Z")
    val Alert = lineIcon("alert", "M12 4 2.8 20h18.4L12 4Z", "M12 10v4.5M12 17.4h.01")
    val Moon = lineIcon("moon", "M20 14.5A8.5 8.5 0 1 1 9.5 4a7 7 0 0 0 10.5 10.5Z")
    val Globe = lineIcon("globe",
        "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0",
        "M3.5 12h17M12 3.5c2.4 2.3 3.6 5.2 3.6 8.5s-1.2 6.2-3.6 8.5c-2.4-2.3-3.6-5.2-3.6-8.5S9.6 5.8 12 3.5Z")
    val Db = lineIcon("db",
        "M4.5 5.5c0-1.5 3.4-2.8 7.5-2.8s7.5 1.3 7.5 2.8-3.4 2.8-7.5 2.8-7.5-1.3-7.5-2.8Z",
        "M4.5 5.5v13c0 1.5 3.4 2.8 7.5 2.8s7.5-1.3 7.5-2.8v-13",
        "M4.5 12c0 1.5 3.4 2.8 7.5 2.8s7.5-1.3 7.5-2.8")
    val Mega = lineIcon("mega", "m3 11 14-5v12L3 13v-2Z", "M7 13.5V18a2 2 0 0 0 4 0v-3.2")
    val Refresh = lineIcon("refresh", "M20 12a8 8 0 1 1-2.3-5.6M20 3.5V8h-4.5")
    val Cash = lineIcon("cash",
        "M5 6h14a2.5 2.5 0 0 1 2.5 2.5v7A2.5 2.5 0 0 1 19 18H5a2.5 2.5 0 0 1-2.5-2.5v-7A2.5 2.5 0 0 1 5 6Z",
        "M9.2 12a2.8 2.8 0 1 0 5.6 0a2.8 2.8 0 1 0-5.6 0", "M6 9.5h.01M18 14.5h.01")
    val Bank = lineIcon("bank", "m3 9 9-5.5L21 9", "M4.5 9.5V18M9.5 9.5V18M14.5 9.5V18M19.5 9.5V18M3 20.5h18")
    val Qr = lineIcon("qr",
        "M5 3.5h3.5A1.5 1.5 0 0 1 10 5v3.5A1.5 1.5 0 0 1 8.5 10H5A1.5 1.5 0 0 1 3.5 8.5V5A1.5 1.5 0 0 1 5 3.5Z",
        "M15 3.5h3.5A1.5 1.5 0 0 1 20 5v3.5A1.5 1.5 0 0 1 18.5 10H15A1.5 1.5 0 0 1 13.5 8.5V5A1.5 1.5 0 0 1 15 3.5Z",
        "M5 13.5h3.5A1.5 1.5 0 0 1 10 15v3.5A1.5 1.5 0 0 1 8.5 20H5A1.5 1.5 0 0 1 3.5 18.5V15A1.5 1.5 0 0 1 5 13.5Z",
        "M13.5 13.5h3v3h-3zM20.5 16.5v4h-4")
    val Card = lineIcon("card",
        "M5.5 5.5h13A2.5 2.5 0 0 1 21 8v8a2.5 2.5 0 0 1-2.5 2.5h-13A2.5 2.5 0 0 1 3 16V8a2.5 2.5 0 0 1 2.5-2.5Z",
        "M3 10h18M6.5 15h4")
    val Camera = lineIcon("camera",
        "M4 8h3l2-2.5h6L17 8h3a1.5 1.5 0 0 1 1.5 1.5V18A1.5 1.5 0 0 1 20 19.5H4A1.5 1.5 0 0 1 2.5 18V9.5A1.5 1.5 0 0 1 4 8Z",
        "M8.5 13.5a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0")
    val Image = lineIcon("image",
        "M5.5 4.5h13A2.5 2.5 0 0 1 21 7v10a2.5 2.5 0 0 1-2.5 2.5h-13A2.5 2.5 0 0 1 3 17V7a2.5 2.5 0 0 1 2.5-2.5Z",
        "M7.5 9a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0-3.2 0",
        "m21 15.5-4.5-4.5L7 20.5")
    val List = lineIcon("list", "M9 6h11M9 12h11M9 18h11M4.5 6h.01M4.5 12h.01M4.5 18h.01")
    val File = lineIcon("file",
        "M7 3.5h7l4.5 4.5V19a1.5 1.5 0 0 1-1.5 1.5H7A1.5 1.5 0 0 1 5.5 19V5A1.5 1.5 0 0 1 7 3.5Z",
        "M14 3.5V8h4.5M8.5 13h7M8.5 16.5h7")
    val Chart = lineIcon("chart", "M4 20h17", "M7 20v-6M12 20V6M17 20v-9")
    val Trash = lineIcon("trash",
        "M4 7h16M9.5 7V4.5h5V7M6.5 7l1 13h9l1-13M10 11v5M14 11v5")
    val X = lineIcon("x", "m6 6 12 12M18 6 6 18")
    val Calendar = lineIcon("calendar",
        "M5.5 5h13A2.5 2.5 0 0 1 21 7.5V19A2.5 2.5 0 0 1 18.5 21.5h-13A2.5 2.5 0 0 1 3 19V7.5A2.5 2.5 0 0 1 5.5 5Z",
        "M3 10h18M8 3v4M16 3v4")
    val Info = lineIcon("info",
        "M3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0-17 0", "M12 11v5.5M12 7.6h.01")
    val Cap = lineIcon("cap",
        "m12 4 10 4.5-10 4.5L2 8.5 12 4Z",
        "M6 11v4.5c0 1.7 2.7 3 6 3s6-1.3 6-3V11M22 8.5V15")
    val Star = lineIcon("star",
        "m12 3.5 2.6 5.3 5.9.9-4.3 4.1 1 5.8-5.2-2.7-5.2 2.7 1-5.8L3.5 9.7l5.9-.9L12 3.5Z")
    val Server = lineIcon("server",
        "M5.5 4h13A2.5 2.5 0 0 1 21 6.5v3A2.5 2.5 0 0 1 18.5 12h-13A2.5 2.5 0 0 1 3 9.5v-3A2.5 2.5 0 0 1 5.5 4Z",
        "M5.5 12h13A2.5 2.5 0 0 1 21 14.5v3A2.5 2.5 0 0 1 18.5 20h-13A2.5 2.5 0 0 1 3 17.5v-3A2.5 2.5 0 0 1 5.5 12Z",
        "M6.5 8h.01M6.5 16h.01")
}
