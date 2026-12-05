package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.*
import com.example.R

private val DarkPalette = darkColorScheme(
    primary = Color(0xFF3898FF), onPrimary = Color(0xFF0A0F18), primaryContainer = Color(0xFF11335E), onPrimaryContainer = Color(0xFFF1F5F9),
    secondary = Color(0xFF2DD4BF), onSecondary = Color(0xFF0A0F18), secondaryContainer = Color(0xFF0D3B38), onSecondaryContainer = Color(0xFF2DD4BF),
    tertiary = Color(0xFFFFB020), onTertiary = Color(0xFF0A0F18), tertiaryContainer = Color(0xFF432C08), onTertiaryContainer = Color(0xFFFFB020),
    error = Color(0xFFFF5A65), onError = Color(0xFF0A0F18), errorContainer = Color(0xFF47161E), onErrorContainer = Color(0xFFFF5A65),
    background = Color(0xFF0A0F18), onBackground = Color(0xFFF1F5F9), surface = Color(0xFF121A28), onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF192335), onSurfaceVariant = Color(0xFF94A3B8), outline = Color(0xFF28354C)
)

private val LightPalette = lightColorScheme(
    primary = Color(0xFF0A6CFF), onPrimary = Color.White, primaryContainer = Color(0xFFDCEBFF), onPrimaryContainer = Color(0xFF0F172A),
    secondary = Color(0xFF0F766E), onSecondary = Color.White, secondaryContainer = Color(0xFFCCFBF1), onSecondaryContainer = Color(0xFF0F766E),
    tertiary = Color(0xFFB45309), onTertiary = Color.White, tertiaryContainer = Color(0xFFFEF3C7), onTertiaryContainer = Color(0xFFB45309),
    error = Color(0xFFDC2626), onError = Color.White, errorContainer = Color(0xFFFEE2E2), onErrorContainer = Color(0xFFDC2626),
    background = Color(0xFFF2F6FC), onBackground = Color(0xFF0F172A), surface = Color.White, onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE7EEF9), onSurfaceVariant = Color(0xFF475569), outline = Color(0xFFCBD5E1)
)

val SpaceGroteskFamily = FontFamily(Font(R.font.space_grotesk, FontWeight.Normal), Font(R.font.space_grotesk, FontWeight.Medium), Font(R.font.space_grotesk, FontWeight.Bold))
val JetBrainsMonoFamily = FontFamily(Font(R.font.jetbrains_mono, FontWeight.Normal), Font(R.font.jetbrains_mono, FontWeight.Medium))

private fun ts(f: FontFamily, w: FontWeight, s: Int, lh: Int, ls: Float = 0f) =
    TextStyle(fontFamily = f, fontWeight = w, fontSize = s.sp, lineHeight = lh.sp, letterSpacing = ls.sp)

val StarShieldTypography = Typography(
    headlineLarge = ts(SpaceGroteskFamily, FontWeight.Bold, 28, 34, -0.5f),
    headlineSmall = ts(SpaceGroteskFamily, FontWeight.Bold, 20, 26, -0.2f),
    titleLarge = ts(SpaceGroteskFamily, FontWeight.Bold, 18, 24),
    titleMedium = ts(SpaceGroteskFamily, FontWeight.Medium, 16, 22),
    titleSmall = ts(SpaceGroteskFamily, FontWeight.Medium, 14, 20),
    bodyLarge = ts(FontFamily.Default, FontWeight.Normal, 15, 22),
    bodyMedium = ts(FontFamily.Default, FontWeight.Normal, 13, 19),
    bodySmall = ts(JetBrainsMonoFamily, FontWeight.Normal, 11, 16),
    labelMedium = ts(SpaceGroteskFamily, FontWeight.Medium, 12, 16, 0.2f),
    labelSmall = ts(JetBrainsMonoFamily, FontWeight.Medium, 10, 14)
)

val StarShieldShapes = Shapes(RoundedCornerShape(10.dp), RoundedCornerShape(16.dp), RoundedCornerShape(22.dp), RoundedCornerShape(28.dp))

@Composable
fun StarShieldTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    MaterialTheme(if (darkTheme) DarkPalette else LightPalette, StarShieldShapes, StarShieldTypography, content)
