// YosraVpn EoW exit
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.engine.exit

/** EoW exit provider. Stored ids are unchanged from the legacy Direct exit choice. */
enum class ExitProvider(val id: String) {
    AUTOMATIC("automatic"), VPN_GATE("vpngate"), PSIPHON("psiphon"), RISEUP("riseup");

    val usesOpenVpn get() = this == VPN_GATE || this == RISEUP

    companion object {
        fun stored(id: String?, legacyCountry: String = "") = entries.firstOrNull { it.id == id }
            ?: if (id == null && legacyCountry.isNotBlank()) PSIPHON else AUTOMATIC
    }
}
