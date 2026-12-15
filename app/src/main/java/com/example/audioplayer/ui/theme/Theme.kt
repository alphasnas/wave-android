package com.example.audioplayer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val MusicoletLikeLight = lightColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFF0288D1),
    onPrimary = androidx.compose.ui.graphics.Color.White,
    primaryContainer = androidx.compose.ui.graphics.Color(0xFFD6F0FF),
    onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFF002D44),
    secondary = androidx.compose.ui.graphics.Color(0xFF0288D1),
    onSecondary = androidx.compose.ui.graphics.Color.White,
    background = androidx.compose.ui.graphics.Color(0xFFFAFAFA),
    surface = androidx.compose.ui.graphics.Color(0xFFFAFAFA),
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFFF0F0F0),
    onSurface = androidx.compose.ui.graphics.Color(0xFF1B1B1B),
    onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF616161),
    surfaceContainer = androidx.compose.ui.graphics.Color(0xFFF0F0F0),
    surfaceContainerHigh = androidx.compose.ui.graphics.Color(0xFFE8E8E8),
    outline = androidx.compose.ui.graphics.Color(0xFFBDBDBD)
)

private val MusicoletLikeDark = darkColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFF8AD8FF),
    onPrimary = androidx.compose.ui.graphics.Color(0xFF002B43),
    primaryContainer = androidx.compose.ui.graphics.Color(0xFF004B73),
    onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFFD6F0FF),
    secondary = androidx.compose.ui.graphics.Color(0xFF8AD8FF),
    onSecondary = androidx.compose.ui.graphics.Color(0xFF002B43),
    background = androidx.compose.ui.graphics.Color(0xFF181818),
    surface = androidx.compose.ui.graphics.Color(0xFF181818),
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFF323232),
    onSurface = androidx.compose.ui.graphics.Color.White,
    onSurfaceVariant = androidx.compose.ui.graphics.Color(0xB2FFFFFF),
    surfaceContainer = androidx.compose.ui.graphics.Color(0xFF323232),
    surfaceContainerHigh = androidx.compose.ui.graphics.Color(0xFF3A3A3A),
    outline = androidx.compose.ui.graphics.Color(0xFF666666)
)

@Composable
fun AudioPlayerTheme(
    darkTheme: Boolean = androidx.compose.foundation.isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) MusicoletLikeDark else MusicoletLikeLight,
        typography = androidx.compose.material3.Typography(
            bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
            bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
            titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium),
            titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
            labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
        ),
        content = content
    )
}
