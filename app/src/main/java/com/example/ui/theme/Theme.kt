package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

data class IosColors(
    val background: Color,
    val card: Color,
    val secondaryFill: Color,
    val separator: Color,
    val labelPrimary: Color,
    val labelSecondary: Color,
    val blue: Color,
    val green: Color,
    val red: Color,
    val orange: Color,
    val isDark: Boolean,
    val backgroundElevated: Color = DarkBackgroundElevated,
    val cardTop: Color = DarkCardTop,
    val cardBottom: Color = DarkCardBottom,
    val specularTop: Color = DarkSpecularTop,
    val specularBottom: Color = DarkSpecularBottom,
    val blueDeep: Color = IosBlueDeep,
    val champagne: Color = ChampagneGold
)

val LocalIosColors = staticCompositionLocalOf {
    IosColors(
        background = DarkBackground,
        card = DarkCard,
        secondaryFill = DarkSecondaryFill,
        separator = DarkSeparator,
        labelPrimary = DarkLabelPrimary,
        labelSecondary = DarkLabelSecondary,
        blue = IosBlue,
        green = IosGreen,
        red = IosRed,
        orange = IosOrange,
        isDark = true,
        backgroundElevated = DarkBackgroundElevated,
        cardTop = DarkCardTop,
        cardBottom = DarkCardBottom,
        specularTop = DarkSpecularTop,
        specularBottom = DarkSpecularBottom,
        blueDeep = IosBlueDeep,
        champagne = ChampagneGold
    )
}

private val LightColorScheme = lightColorScheme(
    primary = IosBlueLight,
    onPrimary = Color.White,
    secondary = IosGreenLight,
    onSecondary = Color.White,
    tertiary = IosIndigo,
    background = LightBackground,
    onBackground = LightLabelPrimary,
    surface = LightCard,
    onSurface = LightLabelPrimary,
    surfaceVariant = LightSecondaryFill,
    onSurfaceVariant = LightLabelSecondary,
    outline = LightSeparator,
    error = IosRedLight,
    onError = Color.White
)

private val DarkColorScheme = darkColorScheme(
    primary = IosBlue,
    onPrimary = Color.White,
    secondary = IosGreen,
    onSecondary = Color.Black,
    tertiary = IosIndigo,
    background = DarkBackground,
    onBackground = DarkLabelPrimary,
    surface = DarkCard,
    onSurface = DarkLabelPrimary,
    surfaceVariant = DarkSecondaryFill,
    onSurfaceVariant = DarkLabelSecondary,
    outline = DarkSeparator,
    error = IosRed,
    onError = Color.White
)

private val NameDropShapes = Shapes(
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(34.dp)
)

@Composable
fun NameDropTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val iosColors = if (darkTheme) {
        IosColors(
            background = DarkBackground,
            card = DarkCard,
            secondaryFill = DarkSecondaryFill,
            separator = DarkSeparator,
            labelPrimary = DarkLabelPrimary,
            labelSecondary = DarkLabelSecondary,
            blue = IosBlue,
            green = IosGreen,
            red = IosRed,
            orange = IosOrange,
            isDark = true,
            backgroundElevated = DarkBackgroundElevated,
            cardTop = DarkCardTop,
            cardBottom = DarkCardBottom,
            specularTop = DarkSpecularTop,
            specularBottom = DarkSpecularBottom,
            blueDeep = IosBlueDeep,
            champagne = ChampagneGold
        )
    } else {
        IosColors(
            background = LightBackground,
            card = LightCard,
            secondaryFill = LightSecondaryFill,
            separator = LightSeparator,
            labelPrimary = LightLabelPrimary,
            labelSecondary = LightLabelSecondary,
            blue = IosBlueLight,
            green = IosGreenLight,
            red = IosRedLight,
            orange = IosOrange,
            isDark = false,
            backgroundElevated = LightBackgroundElevated,
            cardTop = LightCard,
            cardBottom = LightCardBottom,
            specularTop = Color(0xFFFFFFFF),
            specularBottom = Color(0xFFE0E5F0),
            blueDeep = IosBlueDeep,
            champagne = ChampagneGold
        )
    }

    CompositionLocalProvider(LocalIosColors provides iosColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
            typography = NameDropTypography,
            shapes = NameDropShapes,
            content = content
        )
    }
}
