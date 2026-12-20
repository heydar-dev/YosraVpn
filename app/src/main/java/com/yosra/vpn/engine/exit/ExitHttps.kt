// YosraVpn EoW exit
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.engine.exit

import java.net.Proxy
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** HTTPS through an explicit proxy (the EoW carrier SOCKS, or NO_PROXY for directories). */
internal suspend fun <T> withExitHttps(url: URL, proxy: Proxy, read: (HttpsURLConnection) -> T): T =
    withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            val conn = url.openConnection(proxy) as HttpsURLConnection
            continuation.invokeOnCancellation { conn.disconnect() }
            try {
                if (continuation.isActive) continuation.resume(read(conn))
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resumeWithException(e)
            } finally {
                conn.disconnect()
            }
        }
    }
