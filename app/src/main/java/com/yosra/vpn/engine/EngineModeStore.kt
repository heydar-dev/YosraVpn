// YosraVpn engine selection.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.engine

import android.content.Context
import android.os.Build
import com.yosra.vpn.core.ConnectionStateStore
import com.yosra.vpn.engine.tor.TorStatusStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class EngineModeStore private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mutableMode = MutableStateFlow(loadInitialMode())
    val mode: StateFlow<EngineMode> = mutableMode.asStateFlow()

    private fun loadInitialMode(): EngineMode {
        val raw = prefs.getString(KEY_MODE, null)
        val stored = EngineMode.fromStored(raw)
        // EoW needs Android 10+ (official Aether core): a stored EoW
        // selection on Android 7-9 migrates to Xray, a healthy engine,
        // instead of landing on an engine that can never connect.
        val resolved = if (stored.isAvailableOn(Build.VERSION.SDK_INT)) {
            stored
        } else {
            EngineMode.XRAY_CF
        }
        if (raw != null && !raw.equals(resolved.id, ignoreCase = true)) {
            // Persist the Direct -> EoW migration, the Android <10
            // EoW -> Xray migration, and any unknown-id fallback.
            prefs.edit().putString(KEY_MODE, resolved.id).commit()
            if (!resolved.isTor) TorStatusStore.reset()
            if (!resolved.isPow) com.yosra.vpn.engine.pow.PowStatusStore.reset()
        }
        return resolved
    }

    fun snapshot(): EngineMode = mutableMode.value

    @Synchronized
    fun setMode(mode: EngineMode): EngineModeChangeResult {
        if (!mode.isAvailableOn(Build.VERSION.SDK_INT)) {
            return EngineModeChangeResult.UNAVAILABLE_ON_DEVICE
        }
        if (mode == mutableMode.value) return EngineModeChangeResult.APPLIED
        if (!canChangeEngineMode(ConnectionStateStore.state.value)) {
            return EngineModeChangeResult.BLOCKED_WHILE_ACTIVE
        }
        prefs.edit().putString(KEY_MODE, mode.id).apply()
        mutableMode.value = mode
        if (!mode.isTor) TorStatusStore.reset()
        if (!mode.isPow) com.yosra.vpn.engine.pow.PowStatusStore.reset()
        return EngineModeChangeResult.APPLIED
    }

    companion object {
        private const val PREFS = "connection_engine_v1"
        private const val KEY_MODE = "engine_mode"

        @Volatile private var instance: EngineModeStore? = null

        fun get(context: Context): EngineModeStore = instance ?: synchronized(this) {
            instance ?: EngineModeStore(context.applicationContext).also { instance = it }
        }
    }
}
