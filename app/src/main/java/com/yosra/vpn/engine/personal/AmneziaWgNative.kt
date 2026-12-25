package com.yosra.vpn.engine.personal

import androidx.annotation.Keep

/** JNI bridge to libamneziawg.so (amneziawg-go device on the TUN fd). */
@Keep
object AmneziaWgNative {
    init {
        System.loadLibrary("amneziawg")
    }

    /** Returns 0 on success, a negative stage code on failure. */
    @JvmStatic
    external fun nativeStart(fd: Int, configJson: String): Int

    @JvmStatic
    external fun nativeStop()

    /** Detail for the last nativeStart failure stage (never contains keys). */
    @JvmStatic
    external fun nativeLastError(): String

    /** Last handshake unix seconds, 0 while the peer has not answered. */
    @JvmStatic
    external fun nativeHandshakeSec(): Long

    /** [rxBytes, txBytes]. */
    @JvmStatic
    external fun nativeStats(): LongArray
}
