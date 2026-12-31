package app.talkslate.tts.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The app's own icons, drawn with one line width on a 24 by 24 grid. */
object Icons {
    val Mic = icon(box(9f, 3f, 6f, 11f, 3f) + "M5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v3M9 21h6")
    val Speak = icon("M4 9.5v5h3.5L12 18.5v-13L7.5 9.5zM15.5 9a4.2 4.2 0 0 1 0 6M18.3 6.5a8 8 0 0 1 0 11")
    val Voices = icon(ring(10f, 8f, 3.6f) + "M3.5 20c.6-4 3-6 6.5-6s5.9 2 6.5 6M17.5 6.5a4 4 0 0 1 0 4.5M20 4.5a7.5 7.5 0 0 1 0 8.5")
    val Reader = icon("M12 6.5C10 5 7 4.5 3.5 4.7v13.5c3.5-.2 6.5.3 8.5 1.8 2-1.5 5-2 8.5-1.8V4.7C17 4.5 14 5 12 6.5zM12 6.5V20")
    val Settings = icon(
        ring(12f, 12f, 3.2f) +
            "M12 2.8v3M12 18.2v3M2.8 12h3M18.2 12h3M5.5 5.5l2.1 2.1M16.4 16.4l2.1 2.1M18.5 5.5l-2.1 2.1M7.6 16.4l-2.1 2.1",
    )
    val Play = icon("M8 5.5v13l10.500-6.5z", filled = true)
    val Pause = icon(box(7f, 6f, 3f, 12f, 1f) + box(14f, 6f, 3f, 12f, 1f), filled = true)
    val Stop = icon(box(6.5f, 6.5f, 11f, 11f, 1.5f), filled = true)
    val Previous = icon("M17.5 6.5v11L9.5 12zM6.5 6.5v11", filled = true)
    val Next = icon("M6.5 6.5v11l8-5.5zM17.5 6.5v11", filled = true)
    val Download = icon("M12 4v11M7.5 11l4.5 4.5 4.5-4.5M5 20h14")
    val Plus = icon("M12 5v14M5 12h14")
    val Down = icon("M6 9.5l6 6 6-6")
    val Right = icon("M9.5 6l6 6-6 6")
    val Back = icon("M19 12H5M11 6l-6 6 6 6")
    val Apps = icon(
        box(4f, 4f, 6.5f, 6.5f, 1.5f) + box(13.5f, 4f, 6.5f, 6.5f, 1.5f) +
            box(4f, 13.5f, 6.5f, 6.5f, 1.5f) + box(13.5f, 13.5f, 6.5f, 6.5f, 1.5f),
    )
    val Phone = icon(box(6.5f, 3f, 11f, 18f, 2.5f) + "M11 18h2")
    val Palette = icon(
        "M12 3.5a8.5 8.5 0 1 0 0 17c1.5 0 2-1 1.5-2.2-.6-1.5.3-2.8 2-2.8h2c1.800 0 3-1.2 3-3.2 0-5-3.8-8.8-8.5-8.800z" +
            ring(8f, 10f, 1f) + ring(12.5f, 7.5f, 1f) + ring(16.5f, 10.5f, 1f),
    )
    val Text = icon("M4 6h16M4 11h16M4 16h9M16 18l2 2 3.5-4")
    val Info = icon(ring(12f, 12f, 8.5f) + "M12 11v5.5M12 7.5v.3")
    val Box = icon("M4 8l8-4.5L20 8v8.5L12 21l-8-4.5zM4 8l8 4.5L20 8M12 12.5V21")
    val File = icon("M6 3.5h8l4 4v13H6zM14 3.5v4h4")
    val Check = icon("M5.5 12.5l4.5 4.5 9-10", width = 2.8f)
    val Paste = icon(box(5f, 5f, 14f, 16f, 2f) + "M9 5V3.5h6V5M9 11h6M9 15h4")
    val Clear = icon("M6.5 6.5l11 11M17.5 6.5l-11 11")
    val Wave = icon("M4 12h1.5M8 8v8M11.5 5v14M15 8.5v7M18.5 11v2")
    val More = icon(ring(12f, 5.5f, 1f) + ring(12f, 12f, 1f) + ring(12f, 18.5f, 1f), filled = true)
    val TextSize = icon("M3.5 18l4-11 4 11M5 14h5M14 18l3-8 3 8M15.1 15.5h3.800")

    private fun icon(path: String, filled: Boolean = false, width: Float = 1.8f): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes(path),
                fill = if (filled) SolidColor(Color.Black) else null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()

    private fun ring(x: Float, y: Float, r: Float) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"

    private fun box(x: Float, y: Float, w: Float, h: Float, r: Float) =
        "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r ${r}v${h - 2 * r}a$r $r 0 0 1 ${-r} ${r}" +
            "h${-(w - 2 * r)}a$r $r 0 0 1 ${-r} ${-r}v${-(h - 2 * r)}a$r $r 0 0 1 $r ${-r}z"
}
