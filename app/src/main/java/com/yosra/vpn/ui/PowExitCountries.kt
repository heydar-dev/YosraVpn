// YosraVpn EoW exit
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yosra.vpn.engine.exit.ExitProvider
import com.yosra.vpn.engine.exit.GateDirectory
import com.yosra.vpn.engine.exit.RiseupDirectory
import com.yosra.vpn.engine.pow.PowRegions

@Composable
internal fun exitProviderName(provider: ExitProvider): String = when (provider) {
    ExitProvider.AUTOMATIC -> homeText("Automatic", "خودکار")
    ExitProvider.PSIPHON -> homeText("Psiphon", "سایفون")
    ExitProvider.RISEUP -> homeText("RiseupVPN", "رایزآپ VPN")
    ExitProvider.VPN_GATE -> "VPN Gate"
}

/** Live EoW exit-country list; opening it refreshes the provider directory. */
@Composable
internal fun exitCountries(provider: ExitProvider): List<String> = when (provider) {
    ExitProvider.AUTOMATIC -> emptyList()
    ExitProvider.PSIPHON -> remember { PowRegions.options(emptyList()) }
    ExitProvider.RISEUP -> {
        val ctx = LocalContext.current
        LaunchedEffect(ctx) { RiseupDirectory.loadCountries(ctx); RiseupDirectory.refreshCountries(ctx) }
        val countries by RiseupDirectory.countries.collectAsStateWithLifecycle()
        countries
    }
    ExitProvider.VPN_GATE -> {
        val ctx = LocalContext.current
        LaunchedEffect(ctx) { GateDirectory.loadCountries(ctx); GateDirectory.refreshCountries(ctx) }
        val countries by GateDirectory.countries.collectAsStateWithLifecycle()
        countries
    }
}
