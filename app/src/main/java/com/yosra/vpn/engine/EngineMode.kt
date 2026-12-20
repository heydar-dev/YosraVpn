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
    Yosra_POW("yosra_pow");

    val isTor: Boolean get() = this == TOR_WEBTUNNEL
    val isXray: Boolean get() = this == XRAY_CF
    val isPow: Boolean get() = this == Yosra_POW

    fun next(): EngineMode = when (this) {
        XRAY_CF -> TOR_WEBTUNNEL
        TOR_WEBTUNNEL -> Yosra_POW
        Yosra_POW -> XRAY_CF
    }

    fun toggled(): EngineMode = next()

    companion object {
        fun fromStored(raw: String?): EngineMode {
            val key = raw?.trim().orEmpty()
            // Removed Direct engine: its stored selections migrate to EoW.
            if (key.equals("yosra_direct", ignoreCase = true) ||
                key.equals("act_hitch", ignoreCase = true)
            ) return Yosra_POW
            return entries.firstOrNull { it.id.equals(key, ignoreCase = true) } ?: XRAY_CF
        }
    }
}

enum class EngineModeChangeResult {
    APPLIED,
    BLOCKED_WHILE_ACTIVE,
}

fun canChangeEngineMode(state: ConnectionState): Boolean =
    state == ConnectionState.DISCONNECTED || state == ConnectionState.ERROR
