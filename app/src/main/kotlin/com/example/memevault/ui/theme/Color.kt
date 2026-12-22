package com.example.memevault.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.example.memevault.data.M3PaletteSeed

// Semantic accents that harmonize with Material 3 Expressive tonal palettes
val ExpressiveFavoriteAmber = Color(0xFFE09F1F)
val TransparentBackingLight = Color(0xFFF0F0EC)
val TransparentBackingDark = Color(0xFFD2D4D0)

// 1. Sage Expressive (Default fallback on Android < 12)
val SageLightColorScheme: ColorScheme = lightColorScheme(
  primary = Color(0xFF3D6649),
  onPrimary = Color(0xFFFFFFFF),
  primaryContainer = Color(0xFFBFEEC9),
  onPrimaryContainer = Color(0xFF072110),
  secondary = Color(0xFF516354),
  onSecondary = Color(0xFFFFFFFF),
  secondaryContainer = Color(0xFFD6E8D9),
  onSecondaryContainer = Color(0xFF112015),
  tertiary = Color(0xFF3A646F),
  onTertiary = Color(0xFFFFFFFF),
  tertiaryContainer = Color(0xFFBEEAF6),
  onTertiaryContainer = Color(0xFF001F26),
  background = Color(0xFFF7FAF5),
  onBackground = Color(0xFF181D18),
  surface = Color(0xFFF7FAF5),
  onSurface = Color(0xFF181D18),
  surfaceVariant = Color(0xFFDFE6DC),
  onSurfaceVariant = Color(0xFF526155),
  surfaceContainerLowest = Color(0xFFFFFFFF),
  surfaceContainerLow = Color(0xFFF1F5EE),
  surfaceContainer = Color(0xFFE9F0E6),
  surfaceContainerHigh = Color(0xFFDFEAE0),
  surfaceContainerHighest = Color(0xFFD7E3D8),
  outline = Color(0xFF727971),
  outlineVariant = Color(0xFFC2CBC0),
  error = Color(0xFFBA1A1A),
  onError = Color(0xFFFFFFFF)
)

val SageDarkColorScheme: ColorScheme = darkColorScheme(
  primary = Color(0xFFA3D3AE),
  onPrimary = Color(0xFF0C381D),
  primaryContainer = Color(0xFF244E32),
  onPrimaryContainer = Color(0xFFBFEEC9),
  secondary = Color(0xFFB8CCB9),
  onSecondary = Color(0xFF233427),
  secondaryContainer = Color(0xFF2C3B2F),
  onSecondaryContainer = Color(0xFFD6E8D9),
  tertiary = Color(0xFFA2CEDA),
  onTertiary = Color(0xFF023640),
  tertiaryContainer = Color(0xFF214C57),
  onTertiaryContainer = Color(0xFFBEEAF6),
  background = Color(0xFF101411),
  onBackground = Color(0xFFE2E9E1),
  surface = Color(0xFF101411),
  onSurface = Color(0xFFE2E9E1),
  surfaceVariant = Color(0xFF2B332C),
  onSurfaceVariant = Color(0xFF98A89A),
  surfaceContainerLowest = Color(0xFF0B0F0C),
  surfaceContainerLow = Color(0xFF171D18),
  surfaceContainer = Color(0xFF1F2620),
  surfaceContainerHigh = Color(0xFF28312A),
  surfaceContainerHighest = Color(0xFF323C34),
  outline = Color(0xFF8B9389),
  outlineVariant = Color(0xFF3F4940),
  error = Color(0xFFFFB4AB),
  onError = Color(0xFF690005)
)

// 2. Indigo Expressive
val IndigoLightColorScheme: ColorScheme = lightColorScheme(
  primary = Color(0xFF475896),
  onPrimary = Color(0xFFFFFFFF),
  primaryContainer = Color(0xFFDBE1FF),
  onPrimaryContainer = Color(0xFF00174D),
  secondary = Color(0xFF595E72),
  onSecondary = Color(0xFFFFFFFF),
  secondaryContainer = Color(0xFFDFE2F4),
  onSecondaryContainer = Color(0xFF171B2C),
  tertiary = Color(0xFF745471),
  onTertiary = Color(0xFFFFFFFF),
  tertiaryContainer = Color(0xFFFFD7F8),
  onTertiaryContainer = Color(0xFF2B122B),
  background = Color(0xFFF8F9FF),
  onBackground = Color(0xFF191B23),
  surface = Color(0xFFF8F9FF),
  onSurface = Color(0xFF191B23),
  surfaceVariant = Color(0xFFE2E4F0),
  onSurfaceVariant = Color(0xFF585E72),
  surfaceContainerLowest = Color(0xFFFFFFFF),
  surfaceContainerLow = Color(0xFFF2F3FC),
  surfaceContainer = Color(0xFFECEEFB),
  surfaceContainerHigh = Color(0xFFE1E4F6),
  surfaceContainerHighest = Color(0xFFD8DCEF),
  outline = Color(0xFF757680),
  outlineVariant = Color(0xFFC5C6D0),
  error = Color(0xFFBA1A1A),
  onError = Color(0xFFFFFFFF)
)

val IndigoDarkColorScheme: ColorScheme = darkColorScheme(
  primary = Color(0xFFB4C4FF),
  onPrimary = Color(0xFF142864),
  primaryContainer = Color(0xFF2E407C),
  onPrimaryContainer = Color(0xFFDBE1FF),
  secondary = Color(0xFFC1C5DD),
  onSecondary = Color(0xFF2B3042),
  secondaryContainer = Color(0xFF32374B),
  onSecondaryContainer = Color(0xFFDFE2F4),
  tertiary = Color(0xFFE2BADC),
  onTertiary = Color(0xFF422741),
  tertiaryContainer = Color(0xFF5A3D58),
  onTertiaryContainer = Color(0xFFFFD7F8),
  background = Color(0xFF11131B),
  onBackground = Color(0xFFE3E5F0),
  surface = Color(0xFF11131B),
  onSurface = Color(0xFFE3E5F0),
  surfaceVariant = Color(0xFF2A2D3A),
  onSurfaceVariant = Color(0xFF9EA4BA),
  surfaceContainerLowest = Color(0xFF0C0E15),
  surfaceContainerLow = Color(0xFF191B24),
  surfaceContainer = Color(0xFF212430),
  surfaceContainerHigh = Color(0xFF2B2E3D),
  surfaceContainerHighest = Color(0xFF35394A),
  outline = Color(0xFF8F909A),
  outlineVariant = Color(0xFF45464F),
  error = Color(0xFFFFB4AB),
  onError = Color(0xFF690005)
)

// 3. Terracotta Expressive
val TerracottaLightColorScheme: ColorScheme = lightColorScheme(
  primary = Color(0xFF964932),
  onPrimary = Color(0xFFFFFFFF),
  primaryContainer = Color(0xFFFFDBD0),
  onPrimaryContainer = Color(0xFF3A0B01),
  secondary = Color(0xFF77574D),
  onSecondary = Color(0xFFFFFFFF),
  secondaryContainer = Color(0xFFF5DDD5),
  onSecondaryContainer = Color(0xFF2C150E),
  tertiary = Color(0xFF6B5D2F),
  onTertiary = Color(0xFFFFFFFF),
  tertiaryContainer = Color(0xFFF5E1A7),
  onTertiaryContainer = Color(0xFF231B00),
  background = Color(0xFFFFF8F5),
  onBackground = Color(0xFF221A17),
  surface = Color(0xFFFFF8F5),
  onSurface = Color(0xFF221A17),
  surfaceVariant = Color(0xFFF0DFD8),
  onSurfaceVariant = Color(0xFF6F5B54),
  surfaceContainerLowest = Color(0xFFFFFFFF),
  surfaceContainerLow = Color(0xFFFCF1EC),
  surfaceContainer = Color(0xFFF7ECE6),
  surfaceContainerHigh = Color(0xFFEFE0D8),
  surfaceContainerHighest = Color(0xFFE7D6CE),
  outline = Color(0xFF85736D),
  outlineVariant = Color(0xFFD8C2BA),
  error = Color(0xFFBA1A1A),
  onError = Color(0xFFFFFFFF)
)

val TerracottaDarkColorScheme: ColorScheme = darkColorScheme(
  primary = Color(0xFFFFB59E),
  onPrimary = Color(0xFF5A1C0A),
  primaryContainer = Color(0xFF78321D),
  onPrimaryContainer = Color(0xFFFFDBD0),
  secondary = Color(0xFFE7BDB0),
  onSecondary = Color(0xFF442A21),
  secondaryContainer = Color(0xFF442B24),
  onSecondaryContainer = Color(0xFFF5DDD5),
  tertiary = Color(0xFFD8C58D),
  onTertiary = Color(0xFF3A2F05),
  tertiaryContainer = Color(0xFF52461A),
  onTertiaryContainer = Color(0xFFF5E1A7),
  background = Color(0xFF191210),
  onBackground = Color(0xFFEFE0DC),
  surface = Color(0xFF191210),
  onSurface = Color(0xFFEFE0DC),
  surfaceVariant = Color(0xFF382B26),
  onSurfaceVariant = Color(0xFFB79F98),
  surfaceContainerLowest = Color(0xFF130D0B),
  surfaceContainerLow = Color(0xFF221917),
  surfaceContainer = Color(0xFF2B201D),
  surfaceContainerHigh = Color(0xFF362925),
  surfaceContainerHighest = Color(0xFF423430),
  outline = Color(0xFFA08C86),
  outlineVariant = Color(0xFF53433E),
  error = Color(0xFFFFB4AB),
  onError = Color(0xFF690005)
)

// 4. Rose Expressive
val RoseLightColorScheme: ColorScheme = lightColorScheme(
  primary = Color(0xFF8A4660),
  onPrimary = Color(0xFFFFFFFF),
  primaryContainer = Color(0xFFFFD9E4),
  onPrimaryContainer = Color(0xFF39071D),
  secondary = Color(0xFF74565F),
  onSecondary = Color(0xFFFFFFFF),
  secondaryContainer = Color(0xFFF3DCE4),
  onSecondaryContainer = Color(0xFF2B151D),
  tertiary = Color(0xFF7C5635),
  onTertiary = Color(0xFFFFFFFF),
  tertiaryContainer = Color(0xFFFFDCC1),
  onTertiaryContainer = Color(0xFF2E1500),
  background = Color(0xFFFFF8F9),
  onBackground = Color(0xFF21191C),
  surface = Color(0xFFFFF8F9),
  onSurface = Color(0xFF21191C),
  surfaceVariant = Color(0xFFF0DFE5),
  onSurfaceVariant = Color(0xFF6C5960),
  surfaceContainerLowest = Color(0xFFFFFFFF),
  surfaceContainerLow = Color(0xFFFCF0F4),
  surfaceContainer = Color(0xFFF6EAEF),
  surfaceContainerHigh = Color(0xFFEDE0E6),
  surfaceContainerHighest = Color(0xFFE5D7DD),
  outline = Color(0xFF837378),
  outlineVariant = Color(0xFFD5C2C7),
  error = Color(0xFFBA1A1A),
  onError = Color(0xFFFFFFFF)
)

val RoseDarkColorScheme: ColorScheme = darkColorScheme(
  primary = Color(0xFFFEB0CB),
  onPrimary = Color(0xFF531732),
  primaryContainer = Color(0xFF6F2F48),
  onPrimaryContainer = Color(0xFFFFD9E4),
  secondary = Color(0xFFE2BDC8),
  onSecondary = Color(0xFF422931),
  secondaryContainer = Color(0xFF432B34),
  onSecondaryContainer = Color(0xFFF3DCE4),
  tertiary = Color(0xFFEFBD94),
  onTertiary = Color(0xFF48290C),
  tertiaryContainer = Color(0xFF613F20),
  onTertiaryContainer = Color(0xFFFFDCC1),
  background = Color(0xFF181214),
  onBackground = Color(0xFFEFE0E4),
  surface = Color(0xFF181214),
  onSurface = Color(0xFFEFE0E4),
  surfaceVariant = Color(0xFF372A2F),
  onSurfaceVariant = Color(0xFFB49DA5),
  surfaceContainerLowest = Color(0xFF120D0F),
  surfaceContainerLow = Color(0xFF21191C),
  surfaceContainer = Color(0xFF2A2024),
  surfaceContainerHigh = Color(0xFF35292E),
  surfaceContainerHighest = Color(0xFF413439),
  outline = Color(0xFF9E8C92),
  outlineVariant = Color(0xFF514348),
  error = Color(0xFFFFB4AB),
  onError = Color(0xFF690005)
)

fun staticColorSchemeFor(seed: M3PaletteSeed, isDark: Boolean): ColorScheme = when (seed) {
  M3PaletteSeed.DYNAMIC, M3PaletteSeed.SAGE -> if (isDark) SageDarkColorScheme else SageLightColorScheme
  M3PaletteSeed.INDIGO -> if (isDark) IndigoDarkColorScheme else IndigoLightColorScheme
  M3PaletteSeed.TERRACOTTA -> if (isDark) TerracottaDarkColorScheme else TerracottaLightColorScheme
  M3PaletteSeed.ROSE -> if (isDark) RoseDarkColorScheme else RoseLightColorScheme
}
