package com.yosra.vpn.ui

import com.yosra.vpn.ui.theme.AppTheme
import com.yosra.vpn.ui.theme.YosraColors
import com.yosra.vpn.ui.theme.YosraThemeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DrawerThemeColorTest {
    @Test
    fun drawerColorsFollowTheLiveThemePaletteForEveryTheme() {
        val previous = YosraThemeState.theme
        try {
            for (theme in AppTheme.entries) {
                YosraThemeState.theme = theme
                val actual = mapOf(
                    "blue" to DrawerBlue,
                    "text" to DrawerText,
                    "muted" to DrawerMuted,
                    "divider" to DrawerDivider,
                )
                val palette = mapOf(
                    "blue" to YosraColors.DisconnectedBlue,
                    "text" to YosraColors.TextPrimary,
                    "muted" to YosraColors.TextSecondary,
                    "divider" to YosraColors.Divider,
                )
                println(
                    "$theme DrawerBlue=${actual.getValue("blue")} " +
                        "DrawerText=${actual.getValue("text")} " +
                        "DrawerMuted=${actual.getValue("muted")} " +
                        "DrawerDivider=${actual.getValue("divider")}",
                )
                assertEquals(palette, actual)
            }
        } finally {
            YosraThemeState.theme = previous
        }
    }

    @Test
    fun classicDrawerTextEqualsClassicMainMenuTint() {
        val previous = YosraThemeState.theme
        try {
            YosraThemeState.theme = AppTheme.CLASSIC
            assertEquals(YosraColors.TextPrimary, DrawerText)
            assertEquals(YosraColors.DisconnectedBlue, DrawerBlue)
            assertEquals(YosraColors.TextSecondary, DrawerMuted)
            assertEquals(YosraColors.Divider, DrawerDivider)
            assertNotEquals(DrawerText, YosraColors.TextSecondary)
        } finally {
            YosraThemeState.theme = previous
        }
    }
}
