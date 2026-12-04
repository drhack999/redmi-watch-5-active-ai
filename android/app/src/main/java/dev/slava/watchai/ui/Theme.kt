package dev.slava.watchai.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object OledColors {
    val BgBase = Color(0xFF09090B)
    val BgGlow = Color(0xFF16161C)
    val GlassCard = Color(0xC7111114)
    val GlassCardElevated = Color(0xE018181D)
    val BorderHairline = Color(0x14FFFFFF)
    val BorderActive = Color(0x3838BDF8)

    val TextPrimary = Color(0xFFF4F4F5)
    val TextSecondary = Color(0xFFA1A1AA)
    val TextMuted = Color(0xFF71717A)

    val AccentCyan = Color(0xFF38BDF8)
    val AccentViolet = Color(0xFFA78BFA)
    val AccentEmerald = Color(0xFF34D399)
    val AccentAmber = Color(0xFFFBBF24)
    val AccentRose = Color(0xFFFB7185)
}

private val WatchAiDarkScheme = darkColorScheme(
    primary = OledColors.AccentCyan,
    onPrimary = OledColors.BgBase,
    secondary = OledColors.AccentViolet,
    tertiary = OledColors.AccentEmerald,
    background = OledColors.BgBase,
    surface = Color(0xFF111114),
    surfaceVariant = Color(0xFF18181D),
    onBackground = OledColors.TextPrimary,
    onSurface = OledColors.TextPrimary,
    onSurfaceVariant = OledColors.TextSecondary,
    outline = OledColors.BorderHairline,
    error = OledColors.AccentRose
)

val MonoTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontFeatureSettings = "tnum"
)

@Composable
fun WatchAiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WatchAiDarkScheme,
        content = content
    )
}

@Composable
fun OledRootBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier = modifier.background(
            Brush.verticalGradient(
                colors = listOf(OledColors.BgGlow, OledColors.BgBase, OledColors.BgBase)
            )
        ),
        content = content
    )
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    borderColor: Color = OledColors.BorderHairline,
    backgroundColor: Color = OledColors.GlassCard,
    contentPadding: Dp = 16.dp,
    content: @Composable BoxScope.() -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(modifier = Modifier.padding(contentPadding), content = content)
    }
}
