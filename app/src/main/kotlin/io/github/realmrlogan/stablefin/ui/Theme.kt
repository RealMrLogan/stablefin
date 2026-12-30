package io.github.realmrlogan.stablefin.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.realmrlogan.stablefin.R

/** Every color, text style and measure in the app. Names come from the design's style sheet. */
object Tide {
    val Deep = Color(0xFF0D1618)
    val Hull = Color(0xFF162427)
    val Deck = Color(0xFF203438)
    val Rope = Color(0xFF38525A)
    val Loaded = Color(0xFF7C9499)
    val Foam = Color(0xFFEDF3F1)
    val Mist = Color(0xFFA3B8B8)
    val Buoy = Color(0xFFFFC93C)
    val OnBuoy = Color(0xFF1F1700)
    val Harbor = Color(0xFF6FE0C0)
    val OnHarbor = Color(0xFF06281F)
    val Flare = Color(0xFFFF9A80)
    val OnFlare = Color(0xFF3A0E02)

    val ControlRadius = 8.dp
    val PanelRadius = 10.dp
    val PosterRadius = 6.dp
    val ControlHeight = 48.dp
    val MainActionHeight = 56.dp
}

private val Barlow = FontFamily(
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
)

private val Condensed = FontFamily(
    Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_condensed_bold, FontWeight.Bold),
)

object Type {
    /** Tabular figures keep changing numbers from shifting. */
    private const val TABULAR = "tnum"

    private fun condensed(size: TextUnit, weight: FontWeight, line: TextUnit = size) = TextStyle(
        fontFamily = Condensed,
        fontWeight = weight,
        fontSize = size,
        lineHeight = line,
        fontFeatureSettings = TABULAR,
    )

    private fun body(size: TextUnit, weight: FontWeight, line: TextUnit = size * 1.25) = TextStyle(
        fontFamily = Barlow,
        fontWeight = weight,
        fontSize = size,
        lineHeight = line,
        fontFeatureSettings = TABULAR,
    )

    val Size = condensed(76.sp, FontWeight.Bold)
    val PhoneSize = condensed(64.sp, FontWeight.Bold)
    val Hero = condensed(56.sp, FontWeight.Bold)
    val Feature = condensed(38.sp, FontWeight.Bold)
    val Screen = condensed(34.sp, FontWeight.SemiBold, 42.sp)
    val PhoneScreen = condensed(28.sp, FontWeight.SemiBold, 35.sp)
    val Panel = condensed(28.sp, FontWeight.Bold)
    val Section = condensed(22.sp, FontWeight.SemiBold, 28.sp)

    val Lead = body(20.sp, FontWeight.SemiBold)
    val Row = body(18.sp, FontWeight.SemiBold)
    val Button = body(17.sp, FontWeight.SemiBold)
    val Strong = body(16.sp, FontWeight.SemiBold)
    val Body = body(16.sp, FontWeight.Medium)
    val Reading = body(18.sp, FontWeight.Medium, 28.sp)
    val Label = body(15.sp, FontWeight.Medium)
    val Small = body(14.sp, FontWeight.Medium)
}

private val scheme = darkColorScheme(
    primary = Tide.Buoy,
    onPrimary = Tide.OnBuoy,
    background = Tide.Deep,
    onBackground = Tide.Foam,
    surface = Tide.Hull,
    onSurface = Tide.Foam,
    surfaceVariant = Tide.Deck,
    onSurfaceVariant = Tide.Mist,
    surfaceContainer = Tide.Deck,
    outline = Tide.Rope,
    error = Tide.Flare,
    onError = Tide.OnFlare,
)

@Composable
fun StablefinTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = Typography(bodyLarge = Type.Body), content = content)
}
