package io.github.manihq.expenseagent.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.manihq.expenseagent.domain.Category

private val Emerald = Color(0xFF0E7C66)
private val EmeraldLight = Color(0xFF4FD1B0)
private val Indigo = Color(0xFF5B5FEF)
private val IndigoLight = Color(0xFFA5A8FF)

private val LightColors = lightColorScheme(
    primary = Emerald,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFF4E8),
    onPrimaryContainer = Color(0xFF00382C),
    secondary = Indigo,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3E4FF),
    onSecondaryContainer = Color(0xFF1B1D6B),
    background = Color(0xFFF5F7F8),
    onBackground = Color(0xFF14181B),
    surface = Color.White,
    onSurface = Color(0xFF14181B),
    surfaceVariant = Color(0xFFECF0F2),
    onSurfaceVariant = Color(0xFF59636B),
    surfaceContainer = Color(0xFFF0F3F5),
    surfaceContainerHigh = Color(0xFFE8ECEF),
    outline = Color(0xFFC5CDD3),
    outlineVariant = Color(0xFFDDE3E7),
    error = Color(0xFFD93848),
    errorContainer = Color(0xFFFFE1E3),
)

private val DarkColors = darkColorScheme(
    primary = EmeraldLight,
    onPrimary = Color(0xFF00382C),
    primaryContainer = Color(0xFF0B4F41),
    onPrimaryContainer = Color(0xFFCFF4E8),
    secondary = IndigoLight,
    onSecondary = Color(0xFF1B1D6B),
    secondaryContainer = Color(0xFF34378F),
    onSecondaryContainer = Color(0xFFE3E4FF),
    background = Color(0xFF0E1315),
    onBackground = Color(0xFFE4E9EC),
    surface = Color(0xFF151B1E),
    onSurface = Color(0xFFE4E9EC),
    surfaceVariant = Color(0xFF1F272B),
    onSurfaceVariant = Color(0xFFA6B1B8),
    surfaceContainer = Color(0xFF192024),
    surfaceContainerHigh = Color(0xFF222A2F),
    outline = Color(0xFF3A454B),
    outlineVariant = Color(0xFF2A3338),
    error = Color(0xFFFF8A94),
    errorContainer = Color(0xFF5C1A21),
)

private val AppTypography = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(lineHeight = 22.sp),
    )
}

// Expressive leans on larger, softer corners; extraLarge backs hero surfaces and sheets.
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/**
 * Material 3 Expressive theme: brand colours by default, wallpaper-based dynamic colour on
 * Android 12+ when the user opts in, and the expressive (spring-based) motion scheme that
 * every M3 component reads for its animations.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpenseAgentTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = remember(darkTheme, dynamicColor) {
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            darkTheme -> DarkColors
            else -> LightColors
        }
    }
    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}

/** Amber for "near the limit"; not part of the M3 roles, so kept beside the scheme. */
val WarningColor = Color(0xFFF59E0B)

/** Stable accent per category, used for icon tiles and progress bars. */
val Category.color: Color
    get() = when (this) {
        Category.FOOD -> Color(0xFFF59E0B)
        Category.TRANSPORT -> Color(0xFF3B82F6)
        Category.SHOPPING -> Color(0xFFEC4899)
        Category.BILLS -> Color(0xFF8B5CF6)
        Category.ENTERTAINMENT -> Color(0xFFEF4444)
        Category.HEALTH -> Color(0xFF10B981)
        Category.TRAVEL -> Color(0xFF06B6D4)
        Category.WORK -> Color(0xFF6366F1)
        Category.OTHER -> Color(0xFF64748B)
    }

val AmountStyle = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, letterSpacing = 0.sp)
