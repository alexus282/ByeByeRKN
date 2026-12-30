package com.dostup.app.ui

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.dostup.app.R
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.TextStyles
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.defaultTextStyles

/** Vazirmatn font family bundled for crisp Persian typography alongside clean Latin/digit rendering. */
val Vazirmatn = FontFamily(
    Font(R.font.vazirmatn_regular, FontWeight.Normal),
    Font(R.font.vazirmatn_medium, FontWeight.Medium),
    Font(R.font.vazirmatn_semibold, FontWeight.SemiBold),
    Font(R.font.vazirmatn_bold, FontWeight.Bold),
)

private val CenteredTextPlatformStyle = PlatformTextStyle(includeFontPadding = false)
private val CenteredLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.Both,
)
// Vazirmatn's tall Arabic ascent (+2100/-1100) pulls Persian glyphs slightly below geometric box center;
// apply Vazirmatn + optical lift only in Persian (RTL), keeping native Roboto centered in English & Russian.
private val PersianOpticalShift = BaselineShift(0.06f)

private fun TextStyle.applyLocaleTypography(direction: TextDirection): TextStyle {
    val persian = direction == TextDirection.Rtl
    return copy(
        fontFamily = if (persian) Vazirmatn else FontFamily.Default,
        textDirection = direction,
        platformStyle = CenteredTextPlatformStyle,
        lineHeightStyle = CenteredLineHeightStyle,
        baselineShift = if (persian) PersianOpticalShift else BaselineShift.None,
    )
}

private fun TextStyles.withTypography(direction: TextDirection): TextStyles = copy(
    main = main.applyLocaleTypography(direction),
    paragraph = paragraph.applyLocaleTypography(direction),
    body1 = body1.applyLocaleTypography(direction),
    body2 = body2.applyLocaleTypography(direction),
    button = button.applyLocaleTypography(direction),
    footnote1 = footnote1.applyLocaleTypography(direction),
    footnote2 = footnote2.applyLocaleTypography(direction),
    headline1 = headline1.applyLocaleTypography(direction),
    headline2 = headline2.applyLocaleTypography(direction),
    subtitle = subtitle.applyLocaleTypography(direction),
    title1 = title1.applyLocaleTypography(direction),
    title2 = title2.applyLocaleTypography(direction),
    title3 = title3.applyLocaleTypography(direction),
    title4 = title4.applyLocaleTypography(direction),
)

/** Dark palette: AmneziaVPN-like near-black surfaces with ByeByeRKN's own cyan accent. */
object Palette {
    val bgBase = Color(0xFF101012)
    val bgSurface = Color(0xFF18181B)
    val bgSurfaceAlt = Color(0xFF1F1F23)
    val bgSheet = Color(0xFF313136)
    val bgPanel = Color(0xFF3F3F46)
    val textPrimary = Color(0xFFFAFAFA)
    val textSecondary = Color(0xFFE4E4E7)
    val textTertiary = Color(0xFFA1A1AA)
    val textQuaternary = Color(0xFF86868F)
    /** ByeByeRKN brand cyan: connecting arc, accent text and active controls. */
    val brand = Color(0xFF00D5FE)
    val brandDark = Color(0xFF009FC0)
    /** Brand washed onto the dark background, for selected chips and tabs. */
    val brandTint = Color(0xFF0A2A31)
    /** Emerald green for an active, healthy VPN connection. */
    val success = Color(0xFF22D37A)
    val successTint = Color(0xFF0A2E1D)
    val warning = Color(0xFFFBBF24)
    val danger = Color(0xFFF87171)
    /** Text and icon color on top of a focused (filled) TV control. */
    val onFocus = Color(0xFF071A1F)
}

private val colors = darkColorScheme(
    primary = Palette.brand,
    onPrimary = Color(0xFF00191F),
    primaryVariant = Palette.brandDark,
    onPrimaryVariant = Palette.brand,
    disabledPrimary = Color(0xFF0C3640),
    disabledOnPrimary = Color(0xFF4F7C86),
    disabledPrimaryButton = Color(0xFF0C3640),
    disabledOnPrimaryButton = Color(0xFF4F7C86),
    disabledPrimarySlider = Color(0xFF12505E),
    primaryContainer = Palette.brandDark,
    onPrimaryContainer = Color.White,
    secondary = Palette.bgPanel,
    onSecondary = Palette.textPrimary,
    secondaryVariant = Palette.bgSheet,
    onSecondaryVariant = Palette.textSecondary,
    secondaryContainer = Palette.bgSurfaceAlt,
    onSecondaryContainer = Palette.textQuaternary,
    secondaryContainerVariant = Palette.bgSheet,
    onSecondaryContainerVariant = Palette.textTertiary,
    tertiaryContainer = Palette.brandTint,
    onTertiaryContainer = Palette.brand,
    tertiaryContainerVariant = Palette.bgSheet,
    background = Palette.bgBase,
    onBackground = Palette.textPrimary,
    onBackgroundVariant = Palette.textTertiary,
    surface = Palette.bgBase,
    onSurface = Palette.textPrimary,
    surfaceVariant = Palette.bgSurface,
    onSurfaceSecondary = Palette.textSecondary,
    onSurfaceVariantSummary = Palette.textTertiary,
    onSurfaceVariantActions = Palette.textQuaternary,
    disabledOnSurface = Color(0xFF52525B),
    surfaceContainer = Palette.bgSurface,
    onSurfaceContainer = Palette.textPrimary,
    onSurfaceContainerVariant = Palette.textQuaternary,
    surfaceContainerHigh = Palette.bgSurfaceAlt,
    onSurfaceContainerHigh = Palette.textTertiary,
    surfaceContainerHighest = Palette.bgSheet,
    onSurfaceContainerHighest = Palette.textPrimary,
    outline = Palette.bgPanel,
    dividerLine = Palette.bgSheet,
    sliderKeyPointForeground = Palette.brand,
)

@Composable
fun DostupTheme(content: @Composable () -> Unit) {
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextDirection.Rtl else TextDirection.Content
    val textStyles = remember(direction) { defaultTextStyles().withTypography(direction) }
    MiuixTheme(colors = colors, textStyles = textStyles) {
        // Disable Miuix / Android rubber-band stretch overscroll so lists stop cleanly at top and bottom.
        CompositionLocalProvider(LocalOverscrollFactory provides null, content = content)
    }
}
