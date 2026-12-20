// YosraVpn EoW exit
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

package com.yosra.vpn.engine.exit

import org.junit.Assert.assertEquals
import org.junit.Test

class GateRelayOrderTest {
    @Test fun relayRepairPrefersAnAlternativeEvenIfFailedRelayWasRemembered() {
        val rows = (1..4).map { GateRelay("192.0.2.$it", 443, "FR", 0, "") }
        assertEquals(rows.drop(1), orderExitRelays(rows, rows.first().id, rows.first().id).take(3))
        assertEquals(rows.last(), orderExitRelays(rows, null, rows.last().id).first())
        assertEquals(rows.take(1), orderExitRelays(rows.take(1), rows.first().id, null))
    }
}
