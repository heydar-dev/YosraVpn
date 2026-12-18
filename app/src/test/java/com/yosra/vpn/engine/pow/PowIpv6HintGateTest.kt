package com.yosra.vpn.engine.pow

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowIpv6HintGateTest {
    @Test
    fun ipv6HintOnlyWhenUserExplicitlyChoseIpv6() {
        // Default is Auto: the recipe decides, the user did not ask for IPv6.
        assertFalse(PowEngineSettings().masqueUsesIpv6())
        assertFalse(PowEngineSettings(masqueIpVersion = "auto").masqueUsesIpv6())
        assertFalse(PowEngineSettings(masqueIpVersion = "v4").masqueUsesIpv6())
        assertFalse(PowEngineSettings(masqueIpVersion = "junk").validated().masqueUsesIpv6())
        assertTrue(PowEngineSettings(masqueIpVersion = "v6").masqueUsesIpv6())
        assertTrue(PowEngineSettings(masqueIpVersion = "both").masqueUsesIpv6())
        assertTrue(PowEngineSettings(masqueIpVersion = " V6 ").masqueUsesIpv6())
    }
}
