// YosraVpn Direct Core
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

package com.yosra.vpn.engine.direct

import android.content.Context
import com.yosra.vpn.settings.NetworkGuardStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class DirectEngineStore private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    init {
        if (!prefs.contains(KEY_MASQUE_H2_SNI)) {
            prefs.edit().putString(KEY_MASQUE_H2_SNI, DirectEngineSettings.DEFAULT.masqueH2Sni).apply()
        }
    }

    private val mutable = MutableStateFlow(load())
    val settings: StateFlow<DirectEngineSettings> = mutable.asStateFlow()

    fun snapshot(): DirectEngineSettings =
        mutable.value.copy(iranDirect = NetworkGuardStore.get(appContext).snapshot().iranDirect)

    @Synchronized
    fun save(value: DirectEngineSettings) {
        // validated() forces the legacy carrier/exit flags off; their keys are still written
        // below (neutral values) so older readers and backups never see a missing key.
        val v = value.copy(adaptiveClientHello = true).validated()
        NetworkGuardStore.get(appContext).setIranDirect(v.iranDirect)
        prefs.edit()
            .remove("openRungCellular")
            .putString("openRungCountry", v.openRungCountry)
            .putBoolean("openRung", v.openRung)
            .remove("googleFronting")
            .remove("echEnabled")
            .remove("adaptiveClientHello")
            .remove("wireGuardOverDirect")
            .putBoolean(UNLOCKED_CONNECTION_METHOD, v.wireGuardOverDirect)
            .putString(KEY_MASQUE_H2_SNI, v.masqueH2Sni)
            .remove("scanRangesByLatency")
            .putString("scanMode", v.scanMode.id)
            .putBoolean("strictDns", v.strictDns)
            .putBoolean("learnRoutes", v.learnRoutes)
            .putBoolean("autoSelectDns", v.autoSelectDns)
            .putString("exitProvider", v.exitProvider.id)
            .putString("riseupCountry", v.riseupCountry)
            .putString("gateCountry", v.gateCountry)
            .putInt("gateCacheHours", v.gateCacheHours)
            .putString("exitCountryCode", v.exitCountryCode)
            .putBoolean("fragmentEnabled", v.fragmentEnabled)
            .putString("variant", v.variant)
            .putString("helloLengths", v.helloLengths)
            .putString("helloDelays", v.helloDelays)
            .putInt("helloMaxSplit", v.helloMaxSplit)
            .putBoolean("secondStageEnabled", v.secondStageEnabled)
            .putString("secondLengths", v.secondLengths)
            .putString("secondDelays", v.secondDelays)
            .putInt("secondMaxSplit", v.secondMaxSplit)
            .putBoolean("tcpFragmentEnabled", v.tcpFragmentEnabled)
            .putString("tcpLengths", v.tcpLengths)
            .putString("tcpDelays", v.tcpDelays)
            .putInt("tcpMaxSplit", v.tcpMaxSplit)
            .putBoolean("udpNoise", v.udpNoise)
            .putBoolean("blockQuic", v.blockQuic)
            .putBoolean("ipv6", v.ipv6)
            .putBoolean("iranDirect", v.iranDirect)
            .putString("unfilteredDns", v.unfilteredDns)
            .putString("domesticDns", v.domesticDns)
            .apply()
        mutable.value = v.copy(iranDirect = NetworkGuardStore.get(appContext).snapshot().iranDirect)
    }

    fun resetToDefaults() = save(DirectEngineSettings.DEFAULT)

    private fun load(): DirectEngineSettings {
        val d = DirectEngineSettings.DEFAULT
        // runCatching: a legacy key with an unexpected type must not break loading Direct.
        fun s(k: String, def: String) = runCatching { prefs.getString(k, def) }.getOrNull() ?: def
        fun b(k: String, def: Boolean) = runCatching { prefs.getBoolean(k, def) }.getOrDefault(def)
        fun i(k: String, def: Int) = runCatching { prefs.getInt(k, def) }.getOrDefault(def)
        val iran = runCatching { NetworkGuardStore.get(appContext).snapshot().iranDirect }
            .getOrElse { b("iranDirect", d.iranDirect) }
        return DirectEngineSettings(
            openRungCountry = s("openRungCountry", ""),
            openRung = b("openRung", d.openRung), // read for compat; validated() forces it off
            wireGuardOverDirect = b(UNLOCKED_CONNECTION_METHOD, d.wireGuardOverDirect),
            masqueH2Sni = s(KEY_MASQUE_H2_SNI, d.masqueH2Sni),
            scanMode = DirectScanMode.fromStored(runCatching { prefs.getString("scanMode", null) }.getOrNull(), b("scanRangesByLatency", false)),
            strictDns = b("strictDns", d.strictDns),
            learnRoutes = b("learnRoutes", d.learnRoutes),
            autoSelectDns = b("autoSelectDns", d.autoSelectDns),
            exitProvider = DirectExitProvider.stored(runCatching { prefs.getString("exitProvider", null) }.getOrNull(), s("exitCountryCode", "")), // validated() -> AUTOMATIC
            riseupCountry = s("riseupCountry", ""),
            gateCountry = s("gateCountry", ""),
            gateCacheHours = i("gateCacheHours", 6),
            exitCountryCode = s("exitCountryCode", d.exitCountryCode),
            fragmentEnabled = b("fragmentEnabled", d.fragmentEnabled),
            variant = s("variant", d.variant),
            helloLengths = s("helloLengths", d.helloLengths),
            helloDelays = s("helloDelays", d.helloDelays),
            helloMaxSplit = i("helloMaxSplit", d.helloMaxSplit),
            secondStageEnabled = b("secondStageEnabled", d.secondStageEnabled),
            secondLengths = s("secondLengths", d.secondLengths),
            secondDelays = s("secondDelays", d.secondDelays),
            secondMaxSplit = i("secondMaxSplit", d.secondMaxSplit),
            tcpFragmentEnabled = b("tcpFragmentEnabled", d.tcpFragmentEnabled),
            tcpLengths = s("tcpLengths", d.tcpLengths),
            tcpDelays = s("tcpDelays", d.tcpDelays),
            tcpMaxSplit = i("tcpMaxSplit", d.tcpMaxSplit),
            udpNoise = b("udpNoise", d.udpNoise),
            blockQuic = b("blockQuic", d.blockQuic),
            ipv6 = b("ipv6", d.ipv6),
            iranDirect = iran,
            unfilteredDns = s("unfilteredDns", d.unfilteredDns),
            domesticDns = s("domesticDns", d.domesticDns),
        ).validated()
    }

    companion object {
        private const val PREFS = "engine_direct_v2"
        private const val KEY_MASQUE_H2_SNI = "masqueH2Sni"
        // Only choices made after the connection menu became hidden may override the default.
        private const val UNLOCKED_CONNECTION_METHOD = "unlockedWireGuardOverDirect"
        @Volatile private var instance: DirectEngineStore? = null
        fun get(context: Context): DirectEngineStore = instance ?: synchronized(this) {
            instance ?: DirectEngineStore(context.applicationContext).also { instance = it }
        }
    }
}
