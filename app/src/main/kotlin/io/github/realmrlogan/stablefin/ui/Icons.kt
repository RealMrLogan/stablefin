package io.github.realmrlogan.stablefin.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Line icons from the art board. Built on first use, then shared. */
object Icons {
    val Home by icon("M4 11l8-7 8 7v9H4z M10 20v-6h4v6")
    val Library by icon("M4 4h6v7H4zM14 4h6v7h-6zM4 14h6v6H4zM14 14h6v6h-6z")
    val Download by icon("M12 4v11M7 10.5l5 5 5-5M5 20h14")
    val Search by icon("M4.5 11a6.5 6.5 0 1 0 13 0a6.5 6.5 0 1 0 -13 0 M16 16l4.5 4.5")
    val Settings by icon(
        "M4 7h9M19 7h1M4 17h1M11 17h9 M13.3 7a2.7 2.7 0 1 0 5.4 0a2.7 2.7 0 1 0 -5.4 0 M5.3 17a2.7 2.7 0 1 0 5.4 0a2.7 2.7 0 1 0 -5.4 0",
    )
    val Server by icon("M4 5h16v6H4zM4 13h16v6H4zM8 8h.01M8 16h.01")
    val Offline by icon("M12 3v18M12 9l9 5M12 9l-9 5M12 18l3.5 2.5M12 18l-3.5 2.5")
    val Back by icon("M15 5l-7 7 7 7")
    val Play by icon("M8 5l11 7-11 7z", filled = true)
    val Pause by icon("M9 5v14M15 5v14")
    val Close by icon("M6 6l12 12M18 6L6 18")
    val Minus by icon("M5 12h14")
    val Plus by icon("M12 5v14M5 12h14")
    val Check by icon("M5 12.5l4.5 4.5L19 7.5", stroke = 2.6f)
    val Alert by icon("M12 5v9M12 18v1", stroke = 2.6f)
    val Up by icon("M6 14l6-6 6 6")
    val Down by icon("M6 10l6 6 6-6")
    val Retry by icon("M19 12a7 7 0 1 1-2.2-5.1M19 4v4h-4")
    val Trash by icon("M5 7h14M9 7V4h6v3M7 7l1 13h8l1-13")

    val Restart by icon("M6 5v14M19 5L9 12l10 7z")
    val Info by icon("M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0 -18M12 11v5.5M12 7.5v.01")
    val Sound by icon("M4 9.5v5h3.5L12 18.5v-13L7.5 9.5zM15.5 9a4 4 0 0 1 0 6M18 6.5a8 8 0 0 1 0 11")
    val Subtitles by icon("M4 5h16v14H4zM7 11h5M15 11h2M7 15h2M12 15h5")
    val Speed by icon("M5.5 18.5a9 9 0 1 1 13 0M12 14l4-5")
    val Zoom by icon("M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5")
    val Lock by icon("M6 11h12v9H6zM8.5 11V7.5a3.5 3.5 0 0 1 7 0V11")
    val Heart by icon("M12 20L4.6 12.6a4.7 4.7 0 0 1 6.7-6.6l.7.7.7-.7a4.7 4.7 0 0 1 6.7 6.6z")

    private fun icon(path: String, filled: Boolean = false, stroke: Float = 2f) = lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).addPath(
            pathData = addPathNodes(path),
            fill = if (filled) SolidColor(Color.Black) else null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = stroke,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
    }
}
