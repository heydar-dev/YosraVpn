// YosraVpn controller.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.core

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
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

    /** Rebuild routing so newly added/removed domestic-direct domains take effect without reconnect. */
    fun applyDomesticWhitelist(context: Context) {
        if (ConnectionStateStore.state.value != ConnectionState.CONNECTED) return
        val intent = Intent(context, YosraVpnService::class.java)
            .setAction(YosraVpnService.ACTION_APPLY_DOMESTIC_WHITELIST)
        context.startService(intent)
    }
}
