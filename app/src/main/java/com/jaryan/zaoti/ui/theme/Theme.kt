package com.jaryan.zaoti.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Paper = Color(0xFFF2F0EB)
val Ink = Color(0xFF333333)
val BlueGray = Color(0xFF6A8892)
val SaltYellow = Color(0xFFE9C27B)
val SilverTeal = Color(0xFF9FB6BA)

private val AppColors = lightColorScheme(
    primary = BlueGray,
    onPrimary = Color(0xFFFDFCF8),
    primaryContainer = Color(0xFFDCE6E8),
    onPrimaryContainer = Color(0xFF21363C),

    secondary = SaltYellow,
    onSecondary = Color(0xFF3B2F18),
    secondaryContainer = Color(0xFFF5E7C8),
    onSecondaryContainer = Color(0xFF3B2F18),

    tertiary = SilverTeal,
    onTertiary = Color(0xFF17282B),

    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = Color(0xFFE7E4DC),
    onSurfaceVariant = Color(0xFF5C6163),

    surfaceContainerLowest = Color(0xFFFAF9F5),
    surfaceContainerLow = Paper,
    surfaceContainer = Color(0xFFECE9E2),
    surfaceContainerHigh = Color(0xFFE5E2DA),
    surfaceContainerHighest = Color(0xFFDFDCD3),

    outline = Color(0xFFB5B2A9),
    outlineVariant = Color(0xFFD4D1C8),
    error = Color(0xFFA94442),
    onError = Color(0xFFFFF8F6)
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 24.sp,
        letterSpacing = 2.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        letterSpacing = 4.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 17.sp,
        letterSpacing = 1.sp
    )
)

@Composable
fun ZaotiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AppColors,
        typography = AppTypography,
        content = content
    )
}
