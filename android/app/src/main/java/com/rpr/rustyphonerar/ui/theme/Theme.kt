package com.rpr.rustyphonerar.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val RustPrimary = Color(0xFFC44D1B)
private val RustOnPrimary = Color(0xFFFFFFFF)
private val RustPrimaryContainer = Color(0xFFFFDBD0)
private val RustOnPrimaryContainer = Color(0xFF3A0B00)
private val RustSecondary = Color(0xFF77574D)
private val RustTertiary = Color(0xFF6B5D2F)

private val DarkColorScheme = darkColorScheme(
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

private val LightColorScheme = lightColorScheme(
    primary = RustPrimary,
    onPrimary = RustOnPrimary,
    primaryContainer = RustPrimaryContainer,
    onPrimaryContainer = RustOnPrimaryContainer,
    secondary = RustSecondary,
    tertiary = RustTertiary,
    background = Color(0xFFFFF8F6),
    surface = Color(0xFFFFF8F6)
)

@Composable
fun RustyPhoneRarTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
