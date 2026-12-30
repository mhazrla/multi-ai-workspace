package id.workspace.multiai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import id.workspace.multiai.core.AppThemeId

data class WorkspacePalette(
    val bg: Color,
    val card: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val onAccent: Color,
    val statusOk: Color,
    val statusProcess: Color,
    val statusError: Color,
    val isLight: Boolean
)

val LocalWorkspacePalette = staticCompositionLocalOf { paletteFor(AppThemeId.DARK_LIME) }

fun paletteFor(id: AppThemeId): WorkspacePalette = when (id) {
    AppThemeId.DARK_LIME -> WorkspacePalette(
        bg = Color(0xFF090B10),
        card = Color(0xFF121620),
        border = Color(0x1FFFFFFF),
        textPrimary = Color(0xFFF4F6FA),
        textSecondary = Color(0xFF9AA4B2),
        accent = Color(0xFFA3E635),
        onAccent = Color(0xFF090B10),
        statusOk = Color(0xFF22C55E),
        statusProcess = Color(0xFFF59E0B),
        statusError = Color(0xFFEF4444),
        isLight = false
    )
    AppThemeId.MIDNIGHT_CYAN -> WorkspacePalette(
        bg = Color(0xFF070B14),
        card = Color(0xFF101726),
        border = Color(0x1FFFFFFF),
        textPrimary = Color(0xFFF4F6FA),
        textSecondary = Color(0xFF9AA4B2),
        accent = Color(0xFF22D3EE),
        onAccent = Color(0xFF070B14),
        statusOk = Color(0xFF22C55E),
        statusProcess = Color(0xFFF59E0B),
        statusError = Color(0xFFEF4444),
        isLight = false
    )
    AppThemeId.OBSIDIAN_VIOLET -> WorkspacePalette(
        bg = Color(0xFF0B0914),
        card = Color(0xFF151226),
        border = Color(0x1FFFFFFF),
        textPrimary = Color(0xFFF4F6FA),
        textSecondary = Color(0xFF9AA4B2),
        accent = Color(0xFFA78BFA),
        onAccent = Color(0xFF0B0914),
        statusOk = Color(0xFF22C55E),
        statusProcess = Color(0xFFF59E0B),
        statusError = Color(0xFFEF4444),
        isLight = false
    )
    AppThemeId.EMERALD_SLATE -> WorkspacePalette(
        bg = Color(0xFF08100E),
        card = Color(0xFF111D1A),
        border = Color(0x1FFFFFFF),
        textPrimary = Color(0xFFF4F6FA),
        textSecondary = Color(0xFF9AA4B2),
        accent = Color(0xFF34D399),
        onAccent = Color(0xFF08100E),
        statusOk = Color(0xFF22C55E),
        statusProcess = Color(0xFFF59E0B),
        statusError = Color(0xFFEF4444),
        isLight = false
    )
    AppThemeId.AMBER_CARBON -> WorkspacePalette(
        bg = Color(0xFF110D08),
        card = Color(0xFF1C160F),
        border = Color(0x1FFFFFFF),
        textPrimary = Color(0xFFF4F6FA),
        textSecondary = Color(0xFF9AA4B2),
        accent = Color(0xFFFBBF24),
        onAccent = Color(0xFF110D08),
        statusOk = Color(0xFF22C55E),
        statusProcess = Color(0xFFF59E0B),
        statusError = Color(0xFFEF4444),
        isLight = false
    )
    AppThemeId.CLEAN_LIGHT -> WorkspacePalette(
        bg = Color(0xFFF8FAFC),
        card = Color(0xFFFFFFFF),
        border = Color(0xFFCBD5E1),
        textPrimary = Color(0xFF0F172A),
        textSecondary = Color(0xFF475569),
        accent = Color(0xFF2563EB),
        onAccent = Color(0xFFFFFFFF),
        statusOk = Color(0xFF15803D),
        statusProcess = Color(0xFFB45309),
        statusError = Color(0xFFB91C1C),
        isLight = true
    )
}

private val WorkspaceTypography = Typography(
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun WorkspaceTheme(
    themeId: AppThemeId,
    content: @Composable () -> Unit
) {
    val p = paletteFor(themeId)
    val colorScheme = if (p.isLight) {
        lightColorScheme(
            primary = p.accent,
            onPrimary = p.onAccent,
            background = p.bg,
            onBackground = p.textPrimary,
            surface = p.card,
            onSurface = p.textPrimary,
            surfaceVariant = p.card,
            onSurfaceVariant = p.textSecondary,
            outline = p.border,
            error = p.statusError
        )
    } else {
        darkColorScheme(
            primary = p.accent,
            onPrimary = p.onAccent,
            background = p.bg,
            onBackground = p.textPrimary,
            surface = p.card,
            onSurface = p.textPrimary,
            surfaceVariant = p.card,
            onSurfaceVariant = p.textSecondary,
            outline = p.border,
            error = p.statusError
        )
    }

    CompositionLocalProvider(LocalWorkspacePalette provides p) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = WorkspaceTypography,
            content = content
        )
    }
}
