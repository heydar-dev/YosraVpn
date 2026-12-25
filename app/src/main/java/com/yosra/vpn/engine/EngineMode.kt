// YosraVpn engine selection.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.engine

import com.yosra.vpn.core.ConnectionState

enum class EngineMode(val id: String) {
    XRAY_CF("xray_cf"),
    TOR_WEBTUNNEL("tor_webtunnel"),
    Yosra_POW("yosra_pow"),
    OPENVPN("openvpn"),
    WIREGUARD("wireguard");

    val isTor: Boolean get() = this == TOR_WEBTUNNEL
    val isXray: Boolean get() = this == XRAY_CF
    val isPow: Boolean get() = this == Yosra_POW
    val isOpenVpn: Boolean get() = this == OPENVPN
    val isWireGuard: Boolean get() = this == WIREGUARD
    val isPersonal: Boolean get() = isOpenVpn || isWireGuard

    /**
     * EoW runs the official Aether core, which needs Android 10+
     * (API 29). On Android 7-9 EoW is unavailable and Xray/Tor remain.
     */
    fun isAvailableOn(sdkInt: Int): Boolean = !isPow || sdkInt >= EOW_MIN_SDK

    fun next(): EngineMode = when (this) {
        XRAY_CF -> TOR_WEBTUNNEL
        TOR_WEBTUNNEL -> Yosra_POW
        Yosra_POW -> OPENVPN
        OPENVPN -> XRAY_CF
        WIREGUARD -> OPENVPN
    }

    fun toggled(): EngineMode = next()

    companion object {
        /** Minimum Android API for EoW (official Aether core): Android 10. */
        const val EOW_MIN_SDK = 29

        fun fromStored(raw: String?): EngineMode {
            val key = raw?.trim().orEmpty()
            // Removed Direct engine: its stored selections migrate to EoW.
            if (key.equals("yosra_direct", ignoreCase = true) ||
                key.equals("act_hitch", ignoreCase = true)
            ) return Yosra_POW
            // WireGuard/OpenVPN tabs removed: whole section is Proton now.
            if (key.equals("wireguard", ignoreCase = true)) return OPENVPN
            return entries.firstOrNull { it.id.equals(key, ignoreCase = true) } ?: XRAY_CF
        }
    }
}

enum class EngineModeChangeResult {
    APPLIED,
    BLOCKED_WHILE_ACTIVE,

    /** EoW selected on Android 7-9, where the official core cannot run. */
    UNAVAILABLE_ON_DEVICE,
}

fun canChangeEngineMode(state: ConnectionState): Boolean =
    state == ConnectionState.DISCONNECTED || state == ConnectionState.ERROR
