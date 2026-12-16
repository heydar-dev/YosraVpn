// Yosra Direct integration additions.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.core

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.yosra.vpn.engine.direct.DirectExitProvider
import com.yosra.vpn.engine.direct.DirectEngineStore
import com.yosra.vpn.settings.NetworkGuardStore
import com.yosra.vpn.vpn.YosraVpnService

object VpnController {
    fun start(context: Context) {
        val intent = Intent(context, YosraVpnService::class.java).setAction(YosraVpnService.ACTION_CONNECT)
        ContextCompat.startForegroundService(context, intent)
    }

    fun stop(context: Context) {
        val intent = Intent(context, YosraVpnService::class.java).setAction(YosraVpnService.ACTION_DISCONNECT)
        context.startService(intent)
    }

    fun close(context: Context) {
        val intent = Intent(context, YosraVpnService::class.java).setAction(YosraVpnService.ACTION_CLOSE)
        context.startService(intent)
    }

    fun switchProfile(context: Context) {
        val intent = Intent(context, YosraVpnService::class.java).setAction(YosraVpnService.ACTION_SWITCH_PROFILE)
        context.startService(intent)
    }

    fun applyTorExit(context: Context) {
        val state = ConnectionStateStore.state.value
        if (state != ConnectionState.CONNECTED && state != ConnectionState.CONNECTING) return
        val intent = Intent(context, YosraVpnService::class.java).setAction(YosraVpnService.ACTION_APPLY_TOR_EXIT)
        context.startService(intent)
    }

    fun applyPowExit(context: Context) {
        val state = ConnectionStateStore.state.value
        if (state != ConnectionState.CONNECTED && state != ConnectionState.CONNECTING) return
        val intent = Intent(context, YosraVpnService::class.java).setAction(YosraVpnService.ACTION_APPLY_POW_EXIT)
        context.startService(intent)
    }

    fun selectDirectExit(context: Context, countryCode: String) {
        updateDirectExit(context) { current ->
            if (current.openRung) current.copy(openRungCountry = countryCode) else when (current.exitProvider) {
                DirectExitProvider.RISEUP -> current.copy(riseupCountry = countryCode)
                DirectExitProvider.VPN_GATE -> current.copy(gateCountry = countryCode)
                DirectExitProvider.PSIPHON -> current.copy(exitCountryCode = countryCode)
                DirectExitProvider.AUTOMATIC -> current
            }
        }
    }

    fun selectDirectProvider(context: Context, provider: DirectExitProvider) =
        updateDirectExit(context) { it.copy(exitProvider = provider, wireGuardOverDirect = true) }

    private fun updateDirectExit(context: Context, change: (com.yosra.vpn.engine.direct.DirectEngineSettings) -> com.yosra.vpn.engine.direct.DirectEngineSettings) {
        val store = DirectEngineStore.get(context)
        val current = store.snapshot()
        val next = change(current).validated()
        if (next == current) return
        store.save(next)
        val state = ConnectionStateStore.state.value
        if (state != ConnectionState.CONNECTED && state != ConnectionState.CONNECTING) return
        val intent = Intent(context, YosraVpnService::class.java).setAction(YosraVpnService.ACTION_APPLY_DIRECT_EXIT)
        context.startService(intent)
    }

    fun applyNetworkGuard(context: Context) {
        val state = ConnectionStateStore.state.value
        val live = state == ConnectionState.CONNECTED ||
            state == ConnectionState.CONNECTING ||
            state == ConnectionState.DISCONNECTING ||
            NetworkGuardStore.blocking.value
        if (!live) return
        val intent = Intent(context, YosraVpnService::class.java).setAction(YosraVpnService.ACTION_APPLY_NETWORK_GUARD)
        context.startService(intent)
    }

    /** Rebuild routing so newly added/removed direct domains take effect without reconnect. */
    fun applyDirectWhitelist(context: Context) {
        if (ConnectionStateStore.state.value != ConnectionState.CONNECTED) return
        val intent = Intent(context, YosraVpnService::class.java)
            .setAction(YosraVpnService.ACTION_APPLY_DIRECT_WHITELIST)
        context.startService(intent)
    }
}
