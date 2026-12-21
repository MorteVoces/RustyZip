package com.rustyzip.app.ui.theme

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.rustyzip.app.R

enum class SurfaceMode(
    val id: String,
    @StringRes val labelRes: Int
) {
    SYSTEM("system", R.string.surface_mode_system),
    LIGHT("light", R.string.surface_mode_light),
    DARK("dark", R.string.surface_mode_dark),
    AMOLED("amoled", R.string.surface_mode_amoled);

    companion object {
        fun fromId(id: String?): SurfaceMode {
            val normalized = id?.trim()?.lowercase() ?: return SYSTEM
            return when (normalized) {
                "amoled", "amoled_black", "black" -> AMOLED
                "dark" -> DARK
                "light" -> LIGHT
                "system" -> SYSTEM
                else -> entries.firstOrNull {
                    it.id.equals(normalized, ignoreCase = true) ||
                        it.name.equals(normalized, ignoreCase = true)
                } ?: SYSTEM
            }
        }
    }
}

enum class AppThemeOption(
    val id: String,
    @StringRes val labelRes: Int,
    val swatchColor: Color
) {
    RUSTY_COPPER("rusty_copper", R.string.theme_rusty, Color(0xFFC44D1B)),
    WARM_AMBER("warm_amber", R.string.theme_warm_amber, Color(0xFFD97706)),
    STEEL_CYAN("steel_cyan", R.string.theme_steel_cyan, Color(0xFF0284C7)),
    EMERALD_FOREST("emerald_forest", R.string.theme_emerald, Color(0xFF006C4C)),
    ROYAL_VIOLET("royal_violet", R.string.theme_violet, Color(0xFF6750A4)),
    ROSE_QUARTZ("rose_quartz", R.string.theme_rose_quartz, Color(0xFFBE185D)),
    SLATE_MONO("slate_mono", R.string.theme_slate_mono, Color(0xFF475569)),
    MATERIAL_YOU("material_you", R.string.theme_dynamic, Color(0xFF4F86F7));

    companion object {
        fun fromId(id: String?): AppThemeOption {
            val normalized = id?.trim()?.lowercase() ?: return RUSTY_COPPER
            return when (normalized) {
                "midnight_ocean" -> STEEL_CYAN
                "dynamic" -> MATERIAL_YOU
                else -> entries.firstOrNull {
                    it.id.equals(normalized, ignoreCase = true) ||
                        it.name.equals(normalized, ignoreCase = true)
                } ?: RUSTY_COPPER
            }
        }
    }
}

private val RustyDark = darkColorScheme(
    primary = Color(0xFFFFB59D),
    onPrimary = Color(0xFF5D1900),
    primaryContainer = Color(0xFF862A04),
    onPrimaryContainer = Color(0xFFFFDBD0),
    secondary = Color(0xFFE7BDB0),
    onSecondary = Color(0xFF442A21),
    tertiary = Color(0xFFD8C58D),
    background = Color(0xFF1A110F),
    surface = Color(0xFF1A110F),
    surfaceVariant = Color(0xFF2B211E)
)

private val RustyLight = lightColorScheme(
    primary = Color(0xFFC44D1B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDBD0),
    onPrimaryContainer = Color(0xFF3A0B00),
    secondary = Color(0xFF77574D),
    tertiary = Color(0xFF6B5D2F),
    background = Color(0xFFFFF8F6),
    surface = Color(0xFFFFF8F6)
)

private val WarmAmberDark = darkColorScheme(
    primary = Color(0xFFFFCA6A),
    onPrimary = Color(0xFF462B00),
    primaryContainer = Color(0xFF653E00),
    onPrimaryContainer = Color(0xFFFFDEA8),
    secondary = Color(0xFFE0C2A1),
    onSecondary = Color(0xFF3F2D17),
    tertiary = Color(0xFFBCCEA0),
    background = Color(0xFF17130D),
    surface = Color(0xFF17130D),
    surfaceVariant = Color(0xFF28221A)
)

private val WarmAmberLight = lightColorScheme(
    primary = Color(0xFFB45309),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFE4B5),
    onPrimaryContainer = Color(0xFF361D00),
    secondary = Color(0xFF735A40),
    tertiary = Color(0xFF526342),
    background = Color(0xFFFFFBF5),
    surface = Color(0xFFFFFBF5)
)

private val SteelCyanDark = darkColorScheme(
    primary = Color(0xFF8BCEFF),
    onPrimary = Color(0xFF00344F),
    primaryContainer = Color(0xFF004B70),
    onPrimaryContainer = Color(0xFFCAE6FF),
    secondary = Color(0xFFB7C9D9),
    onSecondary = Color(0xFF22323F),
    tertiary = Color(0xFFCFC0E8),
    background = Color(0xFF0F1418),
    surface = Color(0xFF0F1418),
    surfaceVariant = Color(0xFF1D252C)
)

private val SteelCyanLight = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCAE6FF),
    onPrimaryContainer = Color(0xFF001E30),
    secondary = Color(0xFF50606F),
    tertiary = Color(0xFF65587B),
    background = Color(0xFFF6FAFE),
    surface = Color(0xFFF6FAFE)
)

private val EmeraldDark = darkColorScheme(
    primary = Color(0xFF6CDBAC),
    onPrimary = Color(0xFF003826),
    primaryContainer = Color(0xFF005138),
    onPrimaryContainer = Color(0xFF89F8C7),
    secondary = Color(0xFFB3CCC0),
    onSecondary = Color(0xFF1F352C),
    tertiary = Color(0xFFA6CCE0),
    background = Color(0xFF0F1512),
    surface = Color(0xFF0F1512),
    surfaceVariant = Color(0xFF1E2722)
)

private val EmeraldLight = lightColorScheme(
    primary = Color(0xFF006C4C),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF89F8C7),
    onPrimaryContainer = Color(0xFF002114),
    secondary = Color(0xFF4D6357),
    tertiary = Color(0xFF3D6373),
    background = Color(0xFFF5FBF6),
    surface = Color(0xFFF5FBF6)
)

private val VioletDark = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryContainer = Color(0xFF4F378B),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFFCCC2DC),
    onSecondary = Color(0xFF332D41),
    tertiary = Color(0xFFEFB8C8),
    background = Color(0xFF141218),
    surface = Color(0xFF141218),
    surfaceVariant = Color(0xFF24202B)
)

private val VioletLight = lightColorScheme(
    primary = Color(0xFF6750A4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    secondary = Color(0xFF625B71),
    tertiary = Color(0xFF7D5260),
    background = Color(0xFFFEF7FF),
    surface = Color(0xFFFEF7FF)
)

private val RoseQuartzDark = darkColorScheme(
    primary = Color(0xFFFFB0CB),
    onPrimary = Color(0xFF5E1133),
    primaryContainer = Color(0xFF7C294A),
    onPrimaryContainer = Color(0xFFFFD9E4),
    secondary = Color(0xFFE3BDC8),
    onSecondary = Color(0xFF422931),
    tertiary = Color(0xFFF0BC95),
    background = Color(0xFF181114),
    surface = Color(0xFF181114),
    surfaceVariant = Color(0xFF2A1F24)
)

private val RoseQuartzLight = lightColorScheme(
    primary = Color(0xFFBE185D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFD9E4),
    onPrimaryContainer = Color(0xFF3D001E),
    secondary = Color(0xFF755660),
    tertiary = Color(0xFF7E5636),
    background = Color(0xFFFFF8F9),
    surface = Color(0xFFFFF8F9)
)

private val SlateMonoDark = darkColorScheme(
    primary = Color(0xFFCBD5E1),
    onPrimary = Color(0xFF1E293B),
    primaryContainer = Color(0xFF334155),
    onPrimaryContainer = Color(0xFFE2E8F0),
    secondary = Color(0xFF94A3B8),
    onSecondary = Color(0xFF1E293B),
    tertiary = Color(0xFFA5B4FC),
    background = Color(0xFF111317),
    surface = Color(0xFF111317),
    surfaceVariant = Color(0xFF1F242C)
)

private val SlateMonoLight = lightColorScheme(
    primary = Color(0xFF475569),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE2E8F0),
    onPrimaryContainer = Color(0xFF0F172A),
    secondary = Color(0xFF64748B),
    tertiary = Color(0xFF4F46E5),
    background = Color(0xFFF8FAFC),
    surface = Color(0xFFF8FAFC)
)

private fun ColorScheme.asAmoledBlack(): ColorScheme = copy(
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0D0E11),
    surfaceContainer = Color(0xFF121419),
    surfaceContainerHigh = Color(0xFF181B22),
    surfaceContainerHighest = Color(0xFF20242D),
    surfaceVariant = Color(0xFF16181E)
)

@Composable
fun RustyZipTheme(
    themeOption: AppThemeOption = AppThemeOption.RUSTY_COPPER,
    surfaceMode: SurfaceMode = SurfaceMode.SYSTEM,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val useDark = when (surfaceMode) {
        SurfaceMode.SYSTEM -> darkTheme
        SurfaceMode.LIGHT -> false
        SurfaceMode.DARK, SurfaceMode.AMOLED -> true
    }

    val baseScheme: ColorScheme = when (themeOption) {
        AppThemeOption.MATERIAL_YOU -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (useDark) RustyDark else RustyLight
            }
        }
        AppThemeOption.RUSTY_COPPER -> if (useDark) RustyDark else RustyLight
        AppThemeOption.WARM_AMBER -> if (useDark) WarmAmberDark else WarmAmberLight
        AppThemeOption.STEEL_CYAN -> if (useDark) SteelCyanDark else SteelCyanLight
        AppThemeOption.EMERALD_FOREST -> if (useDark) EmeraldDark else EmeraldLight
        AppThemeOption.ROYAL_VIOLET -> if (useDark) VioletDark else VioletLight
        AppThemeOption.ROSE_QUARTZ -> if (useDark) RoseQuartzDark else RoseQuartzLight
        AppThemeOption.SLATE_MONO -> if (useDark) SlateMonoDark else SlateMonoLight
    }

    val colorScheme = if (surfaceMode == SurfaceMode.AMOLED) {
        baseScheme.asAmoledBlack()
    } else {
        baseScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
