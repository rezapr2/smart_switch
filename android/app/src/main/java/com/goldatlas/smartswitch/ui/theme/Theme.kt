package com.goldatlas.smartswitch.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.goldatlas.smartswitch.R

object Palette {
    val Orange = Color(0xFFEA5422)
    val OrangeLight = Color(0xFFFF8A3D)
    val OrangeSoft = Color(0xFFFFE8DE)
    val Ink = Color(0xFF161616)
    val InkSoft = Color(0xFF8E8E93)
    val Background = Color(0xFFF2F2F2)
    val Card = Color(0xFFFFFFFF)
    val Fill = Color(0xFFF4F4F4)
    val Track = Color(0xFFE4E4E4)
    val NavPill = Color(0xFF1E1E1E)
    val NavItem = Color(0xFF3A3A3A)
    val Online = Color(0xFF2DBE6C)
    val Warning = Color(0xFFE8A317)
}

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun jakarta(weight: Int) = Font(
    R.font.plus_jakarta_sans,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Jakarta = FontFamily(jakarta(400), jakarta(500), jakarta(600), jakarta(700), jakarta(800))

private val AppTypography = Typography().let { base ->
    fun TextStyle.j() = copy(fontFamily = Jakarta)
    Typography(
        displayLarge = base.displayLarge.j(),
        displayMedium = base.displayMedium.j(),
        displaySmall = base.displaySmall.j(),
        headlineLarge = base.headlineLarge.j().copy(fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.5).sp),
        headlineMedium = base.headlineMedium.j().copy(fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.3).sp),
        headlineSmall = base.headlineSmall.j().copy(fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.j().copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
        titleMedium = base.titleMedium.j().copy(fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.j().copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = base.bodyLarge.j(),
        bodyMedium = base.bodyMedium.j(),
        bodySmall = base.bodySmall.j(),
        labelLarge = base.labelLarge.j().copy(fontWeight = FontWeight.SemiBold),
        labelMedium = base.labelMedium.j(),
        labelSmall = base.labelSmall.j(),
    )
}

private val AppColors = lightColorScheme(
    primary = Palette.Orange,
    onPrimary = Color.White,
    primaryContainer = Palette.OrangeSoft,
    onPrimaryContainer = Palette.Orange,
    secondary = Palette.Ink,
    onSecondary = Color.White,
    background = Palette.Background,
    onBackground = Palette.Ink,
    surface = Palette.Card,
    onSurface = Palette.Ink,
    surfaceVariant = Palette.Fill,
    onSurfaceVariant = Palette.InkSoft,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Palette.Fill,
    outline = Palette.Track,
    outlineVariant = Palette.Track,
    error = Color(0xFFD93025),
)

@Composable
fun SmartSwitchTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AppColors,
        typography = AppTypography,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(10.dp),
            small = RoundedCornerShape(14.dp),
            medium = RoundedCornerShape(20.dp),
            large = RoundedCornerShape(28.dp),
            extraLarge = RoundedCornerShape(32.dp),
        ),
        content = content,
    )
}
