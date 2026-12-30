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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import id.workspace.multiai.R
import id.workspace.multiai.core.AppThemeId

val SlotraFontFamily = FontFamily(
    Font(R.font.plus_jakarta_regular, FontWeight.Normal),
    Font(R.font.plus_jakarta_medium, FontWeight.Medium),
    Font(R.font.plus_jakarta_semibold, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_bold, FontWeight.Bold)
)

data class WorkspacePalette(
    val bg: Color,
    val card: Color,
    val surfaceElevated: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val onAccent: Color,
    val outgoingBubble: Color,
    val outgoingBubbleText: Color,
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
        surfaceElevated = Color(0xFF1A202E),
        border = Color(0x1FFFFFFF),
        textPrimary = Color(0xFFF4F6FA),
        textSecondary = Color(0xFF9AA4B2),
        accent = Color(0xFFA3E635),
        onAccent = Color(0xFF090B10),
        outgoingBubble = Color(0xFF1E3219),
        outgoingBubbleText = Color(0xFFF4F6FA),
        statusOk = Color(0xFF22C55E),
        statusProcess = Color(0xFFF59E0B),
        statusError = Color(0xFFEF4444),
        isLight = false
    )
    AppThemeId.MIDNIGHT_CYAN -> WorkspacePalette(
        bg = Color(0xFF070B14),
        card = Color(0xFF101726),
        surfaceElevated = Color(0xFF172236),
        border = Color(0x1FFFFFFF),
        textPrimary = Color(0xFFF4F6FA),
        textSecondary = Color(0xFF9AA4B2),
        accent = Color(0xFF22D3EE),
        onAccent = Color(0xFF070B14),
        outgoingBubble = Color(0xFF122C3A),
        outgoingBubbleText = Color(0xFFF4F6FA),
        statusOk = Color(0xFF22C55E),
        statusProcess = Color(0xFFF59E0B),
        statusError = Color(0xFFEF4444),
        isLight = false
    )
    AppThemeId.OBSIDIAN_VIOLET -> WorkspacePalette(
        bg = Color(0xFF0B0914),
        card = Color(0xFF151226),
        surfaceElevated = Color(0xFF1F1B36),
        border = Color(0x1FFFFFFF),
        textPrimary = Color(0xFFF4F6FA),
        textSecondary = Color(0xFF9AA4B2),
        accent = Color(0xFFA78BFA),
        onAccent = Color(0xFF0B0914),
        outgoingBubble = Color(0xFF261E42),
        outgoingBubbleText = Color(0xFFF4F6FA),
        statusOk = Color(0xFF22C55E),
        statusProcess = Color(0xFFF59E0B),
        statusError = Color(0xFFEF4444),
        isLight = false
    )
    AppThemeId.EMERALD_SLATE -> WorkspacePalette(
        bg = Color(0xFF08100E),
        card = Color(0xFF111D1A),
        surfaceElevated = Color(0xFF182A25),
        border = Color(0x1FFFFFFF),
        textPrimary = Color(0xFFF4F6FA),
        textSecondary = Color(0xFF9AA4B2),
        accent = Color(0xFF34D399),
        onAccent = Color(0xFF08100E),
        outgoingBubble = Color(0xFF12342A),
        outgoingBubbleText = Color(0xFFF4F6FA),
        statusOk = Color(0xFF22C55E),
        statusProcess = Color(0xFFF59E0B),
        statusError = Color(0xFFEF4444),
        isLight = false
    )
    AppThemeId.AMBER_CARBON -> WorkspacePalette(
        bg = Color(0xFF110D08),
        card = Color(0xFF1C160F),
        surfaceElevated = Color(0xFF282016),
        border = Color(0x1FFFFFFF),
        textPrimary = Color(0xFFF4F6FA),
        textSecondary = Color(0xFF9AA4B2),
        accent = Color(0xFFFBBF24),
        onAccent = Color(0xFF110D08),
        outgoingBubble = Color(0xFF362811),
        outgoingBubbleText = Color(0xFFF4F6FA),
        statusOk = Color(0xFF22C55E),
        statusProcess = Color(0xFFF59E0B),
        statusError = Color(0xFFEF4444),
        isLight = false
    )
    AppThemeId.CLEAN_LIGHT -> WorkspacePalette(
        bg = Color(0xFFF8FAFC),
        card = Color(0xFFFFFFFF),
        surfaceElevated = Color(0xFFF1F5F9),
        border = Color(0xFFCBD5E1),
        textPrimary = Color(0xFF0F172A),
        textSecondary = Color(0xFF475569),
        accent = Color(0xFF2563EB),
        onAccent = Color(0xFFFFFFFF),
        outgoingBubble = Color(0xFFDBEAFE),
        outgoingBubbleText = Color(0xFF0F172A),
        statusOk = Color(0xFF15803D),
        statusProcess = Color(0xFFB45309),
        statusError = Color(0xFFB91C1C),
        isLight = true
    )
}

private val WorkspaceTypography = Typography(
    titleLarge = TextStyle(fontFamily = SlotraFontFamily, fontSize = 22.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontFamily = SlotraFontFamily, fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontFamily = SlotraFontFamily, fontSize = 15.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontFamily = SlotraFontFamily, fontSize = 14.sp, fontWeight = FontWeight.Normal),
    labelMedium = TextStyle(fontFamily = SlotraFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Medium)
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
            surfaceVariant = p.surfaceElevated,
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
            surfaceVariant = p.surfaceElevated,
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
