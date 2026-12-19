// YosraVpn Direct Core
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

package com.yosra.vpn.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yosra.vpn.core.ConnectionState
import com.yosra.vpn.core.ConnectionStateStore
import com.yosra.vpn.engine.direct.DirectExitProvider
import com.yosra.vpn.engine.direct.RiseupDirectory
import com.yosra.vpn.engine.direct.GateDirectory
import com.yosra.vpn.engine.direct.DirectEngineSettings
import com.yosra.vpn.engine.direct.DirectEngineStore
import com.yosra.vpn.engine.direct.DirectPhase
import com.yosra.vpn.engine.direct.DirectStatusStore
import com.yosra.vpn.engine.direct.OpenRungDirectory
import com.yosra.vpn.engine.pow.PowRegions
import com.yosra.vpn.ui.theme.YosraColors

@Composable
internal fun DirectSettingsScreen(onBack: () -> Unit, @Suppress("UNUSED_PARAMETER") unlocked: Boolean, onUnlock: () -> Unit) {
    val accent = DirectAccent
    val context = LocalContext.current
    val store = remember(context) { DirectEngineStore.get(context) }
    val battery = remember(context) { com.yosra.vpn.settings.BatterySettingsStore.get(context) }
    val power by battery.settings.collectAsStateWithLifecycle()
    val s by store.settings.collectAsStateWithLifecycle()
    val status by DirectStatusStore.status.collectAsStateWithLifecycle()
    val connectionState by ConnectionStateStore.state.collectAsStateWithLifecycle()
    val automaticDnsAddress = status.selectedDnsUrl.takeIf {
        s.autoSelectDns && connectionState == ConnectionState.CONNECTED && status.phase == DirectPhase.CONNECTED
    }
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    val unlockTaps = remember { FiveTapSequence() }
    fun save(value: DirectEngineSettings) = store.save(value)

    PowDirectional {
        ToolPageScaffold(
            accent = accent,
            textStyle = homeLocalizedTextStyle().copy(textAlign = TextAlign.Start),
            header = {
                PowCompactHeader(
                    accent = accent,
                    onBack = onBack,
                    title = homeText("Direct settings", "تنظیمات دایرکت"),
                    subtitle = homeText("Engine 4", "موتور ۴"),
                    icon = Icons.Outlined.Bolt,
                )
            },
        ) {
            item {
                DirectConnectionCard(
                    settings = s,
                    dnsSummary = status.selectedDnsLabel?.takeIf { automaticDnsAddress != null }
                        ?.let { label ->
                            status.selectedDnsLatencyMs?.let { ms ->
                                homeText("$label · $ms ms", "$label · $ms میلی‌ثانیه")
                            }
                        },
                    onAutoDnsChange = { save(s.copy(autoSelectDns = it)) },
                )
            }
            item {
                PowCard {
                    val actionLabel = if (advancedOpen) homeText("Collapse", "جمع کردن") else homeText("Expand", "باز کردن")
                    val arrowRotation by animateFloatAsState(
                        targetValue = if (advancedOpen) 180f else 0f,
                        animationSpec = tween(270),
                        label = "directAdvancedArrow",
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .clickable(role = Role.Button, onClickLabel = actionLabel) { advancedOpen = !advancedOpen }
                            .padding(horizontal = PowPad, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(PowGap),
                    ) {
                        PowIconTile(Icons.Outlined.Tune, YosraColors.TextSecondary)
                        Text(
                            homeText("Advanced settings", "تنظیمات پیشرفته"),
                            modifier = Modifier.weight(1f),
                            color = YosraColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Icon(
                            Icons.Outlined.ExpandMore,
                            null,
                            tint = if (advancedOpen) accent else YosraColors.TextSecondary,
                            modifier = Modifier.size(20.dp).rotate(arrowRotation),
                        )
                    }
                }
            }
            item {
                AnimatedVisibility(
                    visible = advancedOpen,
                    enter = expandVertically(expandFrom = Alignment.Top, animationSpec = tween(320)) +
                        fadeIn(animationSpec = tween(220, delayMillis = 45)),
                    exit = shrinkVertically(shrinkTowards = Alignment.Top, animationSpec = tween(240)) +
                        fadeOut(animationSpec = tween(140)),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        PowCard {
                            PowSwitchRow(Icons.Outlined.NetworkCheck, homeText("Balanced background checks", "پایش متعادل در پس‌زمینه"),
                                homeText("Space out checks during screen-off idle.", "در بیکاری با صفحهٔ خاموش، فاصلهٔ آزمون‌ها بیشتر می‌شود."),
                                power.lightDirectChecks, DirectAccent) { battery.save(power.copy(lightDirectChecks = it)) }
                            PowRowDivider()
                            PowSwitchRow(Icons.Outlined.Speed, homeText("Learn routes on this network", "یادگیری مسیر روی این شبکه"),
                                homeText("Reuse a recently verified route at the next connection.", "در اتصال بعدی، مسیر موفق اخیر زودتر امتحان می‌شود."),
                                s.learnRoutes, DirectAccent) { save(s.copy(learnRoutes = it)) }
                            if (!s.autoSelectDns) {
                                PowRowDivider()
                                PowSwitchRow(Icons.Outlined.Public, homeText("Disable foreign DNS fallbacks", "غیرفعال کردن DNS جایگزین خارجی"),
                                    homeText("Disable automatic foreign DNS fallbacks.", "جایگزین‌های خودکار DNS خارجی غیرفعال می‌شوند."),
                                    s.strictDns, DirectAccent) { save(s.copy(strictDns = it)) }
                            }
                            var cleared by remember { mutableStateOf(false) }
                            PowButton(text = if (cleared) homeText("Network history cleared", "سابقهٔ شبکه پاک شد")
                                else homeText("Forget this network’s routes", "پاک‌کردن سابقهٔ مسیرهای این شبکه"),
                                enabled = !cleared, accent = accent, filled = false, modifier = Modifier.fillMaxWidth()) {
                                val memory = com.yosra.vpn.engine.direct.DirectPathMemory(context)
                                memory.network()?.let { key ->
                                    memory.forget(key)
                                    com.yosra.vpn.engine.direct.DirectH2Profiles.forgetDirect(context, key)
                                    cleared = true
                                }
                            }
                        }
                        DirectNetworkSettings(s, ::save)
                        PowCard {
                            Column(Modifier.padding(PowPad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                DirectField(
                                    label = homeText("DNS for international sites", "DNS سایت‌های خارجی"),
                                    value = automaticDnsAddress ?: s.unfilteredDns,
                                    modifier = Modifier.fillMaxWidth(),
                                    readOnly = automaticDnsAddress != null,
                                ) { save(s.copy(unfilteredDns = it)) }
                                DirectField(homeText("DNS for domestic sites", "DNS سایت‌های داخلی"), s.domesticDns, Modifier.fillMaxWidth()) { save(s.copy(domesticDns = it)) }
                                PowHint(homeText("Advanced changes apply on the next connection.", "تنظیمات پیشرفته از اتصال بعدی اعمال می‌شوند."))
                            }
                        }
                        PowButton(
                            text = homeText("Reset settings", "بازنشانی تنظیمات"),
                            enabled = true,
                            accent = accent,
                            filled = false,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            store.resetToDefaults()
                        }
                    }
                }
            }
            item {
                Spacer(
                    Modifier.fillMaxWidth().height(64.dp).pointerInput(unlockTaps) {
                        detectTapGestures {
                            if (unlockTaps.tap(SystemClock.elapsedRealtime())) {
                                onUnlock()
                            }
                        }
                    },
                )
            }
        }
    }
}

internal val DirectAccent = Color(0xFFFFC46B)

@Composable
private fun DirectConnectionCard(
    settings: DirectEngineSettings,
    dnsSummary: String?,
    onAutoDnsChange: (Boolean) -> Unit,
) {
    PowCard {
        Column(Modifier.padding(PowPad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(PowGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PowIconTile(Icons.Outlined.Bolt, DirectAccent)
                Text(
                    homeText(
                        "Direct connection · SNI/ClientHello shaping · no carrier",
                        "اتصال مستقیم · دست‌کاری SNI/ClientHello · بدون حامل",
                    ),
                    modifier = Modifier.weight(1f),
                    color = YosraColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            PowHint(
                homeText(
                    "Direct connects straight to sites and only shapes the TLS ClientHello/SNI " +
                        "to pass filtering. Your public IP and country do not change; " +
                        "for a country exit, use EoW.",
                    "دایرکت مستقیم به سایت‌ها وصل می‌شود و فقط ClientHello/SNI را برای عبور از " +
                        "فیلترینگ دست‌کاری می‌کند. آی‌پی و کشور شما عوض نمی‌شود؛ " +
                        "برای خروجی کشوری از EoW استفاده کنید.",
                ),
            )
        }
        PowRowDivider()
        PowSwitchRow(
            icon = Icons.Outlined.Public,
            title = homeText("Choose DNS automatically", "انتخاب خودکار DNS"),
            subtitle = dnsSummary ?: homeText(
                "Prefers a recent resolver and verifies its answers.",
                "پاسخ DNS موفق اخیر را بررسی می‌کند و در صورت نیاز سرویس دیگری را می‌آزماید.",
            ),
            checked = settings.autoSelectDns,
            accent = DirectAccent,
            onCheckedChange = onAutoDnsChange,
        )
    }
}

@Composable
private fun DirectNetworkSettings(s: DirectEngineSettings, save: (DirectEngineSettings) -> Unit) {
    PowCard {
        PowSwitchRow(Icons.Outlined.Speed, homeText("Split other packets", "تقسیم بسته‌های دیگر"), "", s.tcpFragmentEnabled, DirectAccent) {
            save(s.copy(tcpFragmentEnabled = it))
        }
        if (s.tcpFragmentEnabled) {
            DirectPacketFields(s.tcpLengths, s.tcpDelays, s.tcpMaxSplit,
                { save(s.copy(tcpLengths = it)) }, { save(s.copy(tcpDelays = it)) }, { save(s.copy(tcpMaxSplit = it)) })
        }
        PowRowDivider()
        PowSwitchRow(Icons.Outlined.Bolt, homeText("Send extra packets", "ارسال بسته‌های کمکی"), "", s.udpNoise, DirectAccent) {
            save(s.copy(udpNoise = it))
        }
        PowRowDivider()
        PowSwitchRow(Icons.Outlined.Shield, homeText("Browser compatibility", "سازگاری مرورگرها"), "", s.blockQuic, DirectAccent) {
            save(s.copy(blockQuic = it))
        }
        PowRowDivider()
        PowSwitchRow(Icons.Outlined.Public, homeText("IPv6 support", "پشتیبانی از IPv6"), "", s.ipv6, DirectAccent) {
            save(s.copy(ipv6 = it))
        }
    }
}

@Composable
private fun DirectPacketFields(
    lengths: String,
    delays: String,
    limit: Int,
    onLengthsChange: (String) -> Unit,
    onDelaysChange: (String) -> Unit,
    onLimitChange: (Int) -> Unit,
) {
    Row(Modifier.padding(PowPad), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DirectField(homeText("Size", "اندازه"), lengths, Modifier.weight(1f), onChange = onLengthsChange)
        DirectField(homeText("Delay (ms)", "مکث"), delays, Modifier.weight(1f), onChange = onDelaysChange)
        DirectNumber(homeText("Max parts", "سقف بخش‌ها"), limit, Modifier.weight(1f), onLimitChange)
    }
}

@Composable
private fun DirectField(
    label: String,
    value: String,
    modifier: Modifier,
    readOnly: Boolean = false,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier,
        readOnly = readOnly,
        label = { Text(label, fontSize = 11.sp) },
        singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            focusedBorderColor = DirectAccent,
        ),
    )
}

@Composable
private fun DirectNumber(label: String, value: Int, modifier: Modifier, onChange: (Int) -> Unit) {
    OutlinedTextField(
        value = value.toString(),
        onValueChange = { raw -> raw.filter(Char::isDigit).take(4).toIntOrNull()?.let(onChange) },
        modifier = modifier,
        label = { Text(label, fontSize = 11.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            focusedBorderColor = DirectAccent,
        ),
    )
}

// Legacy country-exit helpers retained for EoW/HomeMetricDialogs; Direct settings no longer use them.
@Composable
internal fun directProviderName(provider: DirectExitProvider): String = when (provider) {
    DirectExitProvider.AUTOMATIC -> homeText("Automatic", "خودکار")
    DirectExitProvider.PSIPHON -> homeText("Psiphon", "سایفون")
    DirectExitProvider.RISEUP -> homeText("RiseupVPN", "رایزآپ VPN")
    DirectExitProvider.VPN_GATE -> "VPN Gate"
}

@Composable
internal fun directCountries(provider: DirectExitProvider, openRung: Boolean = false, active: Boolean = true): List<String> {
    if (openRung) {
        val ctx = LocalContext.current
        androidx.compose.runtime.LaunchedEffect(ctx, active) {
            if (active) OpenRungDirectory.refresh(ctx)
        }
        val countries by OpenRungDirectory.countries.collectAsStateWithLifecycle()
        return countries
    }
    return when (provider) {
        DirectExitProvider.AUTOMATIC -> emptyList()
        DirectExitProvider.PSIPHON -> remember { PowRegions.options(emptyList()) }
        DirectExitProvider.RISEUP -> {
            val ctx = LocalContext.current
            androidx.compose.runtime.LaunchedEffect(ctx) { RiseupDirectory.loadCountries(ctx); RiseupDirectory.refreshCountries(ctx) }
            val countries by RiseupDirectory.countries.collectAsStateWithLifecycle()
            countries
        }
        DirectExitProvider.VPN_GATE -> {
            val ctx = LocalContext.current
            androidx.compose.runtime.LaunchedEffect(ctx) { GateDirectory.loadCountries(ctx); GateDirectory.refreshCountries(ctx) }
            val countries by GateDirectory.countries.collectAsStateWithLifecycle()
            countries
        }
    }
}
