package com.yosra.vpn.mci

import com.yosra.vpn.ai.AiRoutePlan
import com.yosra.vpn.profiles.ProxyProfile
import com.yosra.vpn.settings.AdvancedSettingsData


internal object MciNativeXrayConfig {
    fun build(
        edge: MciEdge = MciConfig.PRIMARY_EDGE,
        settings: AdvancedSettingsData = AdvancedSettingsData.DEFAULT,
        profile: ProxyProfile = ProxyProfile.ADVANCED_SETTINGS_TEMPLATE,
        runtimeOptions: MciXrayRuntimeOptions = MciXrayRuntimeOptions.DEFAULT,
        aiRoute: AiRoutePlan? = null,
        socksTunPort: Int? = null,
    ): String = MciXrayConfigBuilder.build(
        edge,
        settings,
        profile,
        nativeTun = true,
        runtimeOptions = runtimeOptions,
        aiRoute = aiRoute,
        socksTunPort = socksTunPort,
    )
}
