package com.rpr.rustyphonerar.ui.theme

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
import com.rpr.rustyphonerar.R

enum class AppThemeOption(
    val id: String,
    @StringRes val labelRes: Int,
    val swatchColor: Color
) {
    DYNAMIC("dynamic", R.string.theme_dynamic, Color(0xFF4F86F7)),
    RUSTY_COPPER("rusty_copper", R.string.theme_rusty, Color(0xFFC44D1B)),
    MIDNIGHT_OCEAN("midnight_ocean", R.string.theme_ocean, Color(0xFF006494)),
    EMERALD_FOREST("emerald_forest", R.string.theme_emerald, Color(0xFF006C4C)),
    ROYAL_VIOLET("royal_violet", R.string.theme_violet, Color(0xFF6750A4));

    companion object {
        fun fromId(id: String?): AppThemeOption =
            entries.firstOrNull { it.id == id } ?: RUSTY_COPPER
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

private val OceanDark = darkColorScheme(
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

private val OceanLight = lightColorScheme(
    primary = Color(0xFF006494),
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

@Composable
fun RustyPhoneRarTheme(
    themeOption: AppThemeOption = AppThemeOption.RUSTY_COPPER,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme: ColorScheme = when (themeOption) {
        AppThemeOption.DYNAMIC -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (darkTheme) RustyDark else RustyLight
            }
        }
        AppThemeOption.RUSTY_COPPER -> if (darkTheme) RustyDark else RustyLight
        AppThemeOption.MIDNIGHT_OCEAN -> if (darkTheme) OceanDark else OceanLight
        AppThemeOption.EMERALD_FOREST -> if (darkTheme) EmeraldDark else EmeraldLight
        AppThemeOption.ROYAL_VIOLET -> if (darkTheme) VioletDark else VioletLight
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
