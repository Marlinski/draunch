@file:OptIn(ExperimentalTextApi::class)

package org.marlinski.draunch

import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import java.util.Locale

private fun interTight(w: Int, weight: FontWeight) =
    Font(R.font.inter_tight, weight, variationSettings = FontVariation.Settings(FontVariation.weight(w)))

val InterTight = FontFamily(
    interTight(200, FontWeight.ExtraLight),
    interTight(300, FontWeight.Light),
    interTight(400, FontWeight.Normal),
    interTight(500, FontWeight.Medium),
    interTight(600, FontWeight.SemiBold),
)

object Ink {
    val Main = Color(0xFFF4F5F8)
    val Soft = Color(0xFFD2D5DE)
    val Mute = Color(0xFF9DA3B2)
    val Glass = Color(0xA6121419)
    val GlassEdge = Color(0x14FFFFFF)
    val Scrim = Color(0xB3080A0E)
    val Ok = Color(0xFF4ADE80)
    val Bad = Color(0xFFFF5C5C)
}

private val legible = Shadow(Color(0x73000000), Offset(0f, 1.5f), 10f)

fun text(size: TextUnit, weight: FontWeight = FontWeight.Normal, color: Color = Ink.Main, tracking: TextUnit = 0.sp) =
    TextStyle(fontFamily = InterTight, fontSize = size, fontWeight = weight, color = color, letterSpacing = tracking, shadow = legible)

/** The accent comes from the wallpaper, so the arc and palette belong to the photo behind them. */
val LocalAccent = staticCompositionLocalOf { Color(0xFFFF6A3D) }

@Composable
fun DraunchTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val accent = remember { dynamicDarkColorScheme(ctx).primary }
    CompositionLocalProvider(LocalAccent provides accent, content = content)
}

val french: Boolean get() = Locale.getDefault().language == "fr"
fun tr(en: String, fr: String) = if (french) fr else en
