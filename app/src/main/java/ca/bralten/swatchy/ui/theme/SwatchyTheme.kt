package ca.bralten.swatchy.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Neutral studio-instrument palette so UI chrome never introduces chromatic adaptation bias
private val SwatchyDarkColorScheme = darkColorScheme(
    primary = Color(0xFFE4E4E7),
    onPrimary = Color(0xFF141416),
    primaryContainer = Color(0xFF2C2C32),
    onPrimaryContainer = Color(0xFFF4F4F6),
    secondary = Color(0xFFA1A1AA),
    onSecondary = Color(0xFF141416),
    secondaryContainer = Color(0xFF232328),
    onSecondaryContainer = Color(0xFFE4E4E7),
    tertiary = Color(0xFFF59E0B), // Neutral amber only for Lost Card / high-sigma warnings
    onTertiary = Color(0xFF1A1200),
    background = Color(0xFF121214),
    onBackground = Color(0xFFF4F4F6),
    surface = Color(0xFF1A1A1E),
    onSurface = Color(0xFFF4F4F6),
    surfaceVariant = Color(0xFF242429),
    onSurfaceVariant = Color(0xFFB4B4BE),
    outline = Color(0xFF3A3A44),
    error = Color(0xFFEF4444),
    onError = Color.White
)

private val SwatchyTypography = Typography(
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        letterSpacing = 0.1.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        fontFamily = FontFamily.SansSerif
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp
    )
)

@Composable
fun SwatchyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SwatchyDarkColorScheme,
        typography = SwatchyTypography,
        content = content
    )
}
