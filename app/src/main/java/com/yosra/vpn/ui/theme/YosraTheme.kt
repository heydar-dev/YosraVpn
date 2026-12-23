package com.yosra.vpn.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import com.yosra.vpn.core.ConnectionState
import com.yosra.vpn.ui.ProvideFixedFontScale

internal data class YosraPalette(
    val neon: Boolean,
    val backgroundTop: Color,
    val backgroundMiddle: Color,
    val backgroundBottom: Color,
    val surface: Color,
    val disconnected: Color,
    val connecting: Color,
    val connected: Color,
    val disconnecting: Color,
    val error: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val cardBorder: Color,
    val divider: Color,
    val buttonCenter: Color,
    val buttonEdge: Color,
    val buttonInnerRing: Color,
    val neonMagenta: Color,
    val neonCyan: Color,
    val neonViolet: Color,
    val settingsSurface: Color,
    val drawerSurface: Color = Color.Unspecified,
    val surfaceOverride: Color = Color.Unspecified,
    val dividerOverride: Color = Color.Unspecified,
)

// YosraVpn identity palette: deep plum night inspired by Yosra's pink
// fairy photo — rose pink accents, lilac wings, a whisper of gold.
private val ClassicPalette = YosraPalette(
    neon = false,
    backgroundTop = Color(0xFF1B0A1E),
    backgroundMiddle = Color(0xFF2A1030),
    backgroundBottom = Color(0xFF3A1538),
    surface = Color(0xFF381A3D),
    disconnected = Color(0xFFF28BB4),
    connecting = Color(0xFFC9A7EB),
    connected = Color(0xFFF7A8C4),
    disconnecting = Color(0xFFE8B84B),
    error = Color(0xFFFF5A6E),
    textPrimary = Color(0xFFFFF5F9),
    textSecondary = Color(0xFFD8B7C9),
    cardBorder = Color(0x33F28BB4),
    divider = Color(0x24FFFFFF),
    buttonCenter = Color(0xFF2E1233),
    buttonEdge = Color(0xFF180818),
    buttonInnerRing = Color(0xFF7A3A63),
    neonMagenta = Color(0xFFE86A9C),
    neonCyan = Color(0xFFF7A8C4),
    neonViolet = Color(0xFFC9A7EB),
    settingsSurface = Color(0xE62A1230),
)

// Aurora variant: violet night with teal and gold light.
private val NeonPalette = YosraPalette(
    neon = true,
    backgroundTop = Color(0xFF0A0618),
    backgroundMiddle = Color(0xFF120A2E),
    backgroundBottom = Color(0xFF1A0F3D),
    surface = Color(0xFF1E1445),
    disconnected = Color(0xFF9D8CFF),
    connecting = Color(0xFF2DD4BF),
    connected = Color(0xFF2EE6A8),
    disconnecting = Color(0xFFE8B84B),
    error = Color(0xFFFF5A7A),
    textPrimary = Color(0xFFF7F4FF),
    textSecondary = Color(0xFFB3A8D8),
    cardBorder = Color(0x667C6FF0),
    divider = Color(0x33FFFFFF),
    buttonCenter = Color(0xFF140B30),
    buttonEdge = Color(0xFF0A0618),
    buttonInnerRing = Color(0xFF3D2A7A),
    neonMagenta = Color(0xFFE8B84B),
    neonCyan = Color(0xFF2DD4BF),
    neonViolet = Color(0xFF9D8CFF),
    settingsSurface = Color(0xE6160D38),
)

private val SolarisPalette = NeonPalette.copy(
    backgroundTop = Color(0xF7050217),
    backgroundMiddle = Color(0xFF070F33),
    backgroundBottom = Color(0xFF0D0E15),
    surface = Color(0xFF10142E),
    disconnected = Color(0xFF90C8F8),
    connecting = Color(0xFF90C8F8),
    connected = Color(0xFFF06808),
    disconnecting = Color(0xFFE86810),
    textSecondary = Color(0xFFA894C4),
    cardBorder = Color(0x66F06808),
    buttonCenter = Color(0xFF12081C),
    buttonEdge = Color(0xFF070F33),
    neonMagenta = Color(0xFFF06808),
    neonCyan = Color(0xFF90C8F8),
    neonViolet = Color(0xFF90C8F8),
    settingsSurface = Color(0xE610142E),
)

internal fun Color.orDefault(default: Color): Color = if (isSpecified) this else default

internal fun paletteFor(theme: AppTheme, tokens: NeonTokens? = styleTokens(theme)): YosraPalette {
    val base = when (theme) {
        AppTheme.CLASSIC -> ClassicPalette
        AppTheme.NEON -> NeonPalette
        AppTheme.SOLARIS -> SolarisPalette
    }
    val custom = tokens?.pageColors ?: return base
    return base.copy(
        backgroundTop = custom.pageTop.orDefault(base.backgroundTop),
        backgroundMiddle = custom.pageMiddle.orDefault(base.backgroundMiddle),
        backgroundBottom = custom.pageBottom.orDefault(base.backgroundBottom),
        surface = custom.pageSurface.orDefault(base.surface),
        surfaceOverride = custom.pageSurface,
        settingsSurface = custom.settingsSurface.orDefault(base.settingsSurface),
        drawerSurface = custom.drawerSurface,
        textPrimary = custom.pageText.orDefault(base.textPrimary),
        textSecondary = custom.pageMutedText.orDefault(base.textSecondary),
        cardBorder = custom.pageBorder.orDefault(base.cardBorder),
        divider = custom.pageDivider.orDefault(base.divider),
        dividerOverride = custom.pageDivider,
        disconnected = custom.idleAccent.orDefault(base.disconnected),
        connecting = custom.connectingAccent.orDefault(base.connecting),
        connected = custom.connectedAccent.orDefault(base.connected),
        disconnecting = custom.disconnectingAccent.orDefault(base.disconnecting),
        error = custom.errorAccent.orDefault(base.error),
        neonMagenta = custom.pageAccent.orDefault(base.neonMagenta),
        neonCyan = custom.secondaryAccent.orDefault(base.neonCyan),
        neonViolet = custom.tertiaryAccent.orDefault(base.neonViolet),
    )
}

internal object YosraThemeState {
    var theme by mutableStateOf(AppTheme.CLASSIC)
    val palette by derivedStateOf(structuralEqualityPolicy()) { paletteFor(theme) }
    val isNeon: Boolean get() = palette.neon
}

object YosraColors {
    val BackgroundTop: Color get() = YosraThemeState.palette.backgroundTop
    val BackgroundMiddle: Color get() = YosraThemeState.palette.backgroundMiddle
    val BackgroundBottom: Color get() = YosraThemeState.palette.backgroundBottom
    val Surface: Color get() = YosraThemeState.palette.surface
    val SurfaceOverride: Color get() = YosraThemeState.palette.surfaceOverride
    val DividerOverride: Color get() = YosraThemeState.palette.dividerOverride
    val SettingsSurface: Color get() = YosraThemeState.palette.settingsSurface
    val DrawerSurface: Color get() = YosraThemeState.palette.drawerSurface
    val DisconnectedBlue: Color get() = YosraThemeState.palette.disconnected
    val ConnectingCyan: Color get() = YosraThemeState.palette.connecting
    val ConnectedGreen: Color get() = YosraThemeState.palette.connected
    val DisconnectingAmber: Color get() = YosraThemeState.palette.disconnecting
    val ErrorRed: Color get() = YosraThemeState.palette.error
    // Scan/gateway outcome colours stay literally green/red in
    // every theme: palette.connected is rose pink in Classic and
    // orange in Solaris, which made accepted IPs look light red
    // next to rejected ones (run-105 report).
    val ScanAcceptedGreen: Color = Color(0xFF2EE6A8)
    val ScanRejectedRed: Color = Color(0xFFFF5A6E)
    val TextPrimary: Color get() = YosraThemeState.palette.textPrimary
    val TextSecondary: Color get() = YosraThemeState.palette.textSecondary
    val CardBorder: Color get() = YosraThemeState.palette.cardBorder
    val Divider: Color get() = YosraThemeState.palette.divider
    val ButtonCenter: Color get() = YosraThemeState.palette.buttonCenter
    val ButtonEdge: Color get() = YosraThemeState.palette.buttonEdge
    val ButtonInnerRing: Color get() = YosraThemeState.palette.buttonInnerRing
    val NeonMagenta: Color get() = YosraThemeState.palette.neonMagenta
    val NeonCyan: Color get() = YosraThemeState.palette.neonCyan
    val NeonViolet: Color get() = YosraThemeState.palette.neonViolet
}

data class UiStateColors(val accent: Color)

fun colorsFor(state: ConnectionState): UiStateColors = when (state) {
    ConnectionState.DISCONNECTED -> UiStateColors(YosraColors.DisconnectedBlue)
    ConnectionState.CONNECTING -> UiStateColors(YosraColors.ConnectingCyan)
    ConnectionState.CONNECTED -> UiStateColors(YosraColors.ConnectedGreen)
    ConnectionState.DISCONNECTING -> UiStateColors(YosraColors.DisconnectingAmber)
    ConnectionState.ERROR -> UiStateColors(YosraColors.ErrorRed)
}

@Composable
fun YosraVpnTheme(content: @Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    remember(context) { AppThemeStore.get(context) }
    val palette = YosraThemeState.palette
    val scheme = darkColorScheme(
        primary = palette.connected,
        secondary = palette.disconnected,
        background = palette.backgroundTop,
        surface = palette.surface,
        onPrimary = palette.backgroundTop,
        onBackground = palette.textPrimary,
        onSurface = palette.textPrimary,
        onSurfaceVariant = palette.textSecondary,
        surfaceVariant = palette.settingsSurface,
        surfaceContainer = palette.surface,
        surfaceContainerHigh = palette.surface,
        outline = palette.cardBorder,
        outlineVariant = palette.divider,
        error = palette.error,
    )
    ProvideFixedFontScale {
        MaterialTheme(
            colorScheme = scheme,
            typography = YosraTypography,
            content = content,
        )
    }
}

/** YosraVpn type scale: tighter display weights, airy labels. */
private val YosraTypography = Typography(
    displayLarge = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 40.sp, letterSpacing = (-0.5).sp),
    headlineLarge = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, letterSpacing = (-0.3).sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 24.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = 0.2.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, letterSpacing = 0.3.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 0.6.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 0.8.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 1.0.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 1.6.sp),
)
