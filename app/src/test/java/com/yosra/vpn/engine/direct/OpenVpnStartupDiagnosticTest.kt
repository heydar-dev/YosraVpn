// YosraVpn Direct Core
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

package com.yosra.vpn.engine.direct

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenVpnStartupDiagnosticTest {
    @Test fun localPreflightKeepsTheSpecificError() {
        val diagnostic = OpenVpnStartupDiagnostic()
        val reason = "Options error: Temporary directory (--tmp-dir) fails with '/tmp': Permission denied (errno=13)"
        diagnostic.record(reason)
        diagnostic.record("Options error: Please correct these errors.")
        diagnostic.record("Exiting due to fatal error")
        val error = diagnostic.exitError()
        assertTrue(error is OpenVpnLocalOptionsException)
        assertEquals(reason, error.message)
    }

    @Test fun relayErrorRemainsRetryable() {
        val diagnostic = OpenVpnStartupDiagnostic()
        diagnostic.record("TLS Error: TLS handshake failed")
        diagnostic.record("Exiting due to fatal error")
        assertFalse(diagnostic.exitError() is OpenVpnLocalOptionsException)
        assertEquals("TLS Error: TLS handshake failed", diagnostic.detail)
    }
}
