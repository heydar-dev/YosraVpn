package com.yosra.vpn.engine.pow

/**
 * Temporary handshake-helper Psiphon for the foreign WARP exit. psi.Start is a
 * singleton per process, so the helper needs its own process (:yosrapow3, see
 * the manifest), separate from the exit Psiphon (:yosrapow) and tunnel 2
 * (:yosrapow2). It lives only while the MASQUE HTTP/3 handshake runs.
 */
class PowPsiphonHandshakeService : PowPsiphonService()
