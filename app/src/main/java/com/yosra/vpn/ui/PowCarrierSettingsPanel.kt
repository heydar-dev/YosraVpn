package com.yosra.vpn.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yosra.vpn.engine.pow.PowCoreConfig
import com.yosra.vpn.engine.pow.PowEngineStore
import com.yosra.vpn.ui.theme.YosraColors

/**
 * Carrier flip + idle bridge check, shown under the
 * protocol/carrier choice. The flip switch only exists in Auto carrier:
 * a manual pin must never be overridden by flipping. Applies from the
 * next connection. Rows use the shared [PowSwitchRow] so their icon
 * tile, padding and typography match the default settings rows.
 */
@Composable
internal fun PowCarrierSettingsPanel() {
    val context = LocalContext.current
    val store = PowEngineStore.get(context)
    val settings by store.settings.collectAsStateWithLifecycle()
    val accent = YosraColors.DisconnectedBlue
    val flipApplies = settings.carrierChoice == PowCoreConfig.CHOICE_AUTO

    Column(modifier = Modifier.fillMaxWidth()) {
        if (flipApplies) {
            PowSwitchRow(
                icon = Icons.Outlined.SwapHoriz,
                title = homeText("Flip carrier on blackhole", "چرخش حامل هنگام سیاه‌چاله"),
                subtitle = homeText(
                    "Auto carrier only. If the carrier connects but carries no data repeatedly, switch between HTTP/2 and HTTP/3 by itself. Applies next connection.",
                    "فقط در حامل خودکار. اگر حامل وصل شد ولی مکرراً داده رد نکرد، خودش بین HTTP/2 و HTTP/3 بچرخد. از اتصال بعدی.",
                ),
                checked = settings.carrierFlipEnabled,
                accent = accent,
                onCheckedChange = {
                    store.save(store.snapshot().copy(carrierFlipEnabled = it))
                },
            )
            PowRowDivider()
        }
        PowSwitchRow(
            icon = Icons.Outlined.CheckCircle,
            title = homeText("Idle tunnel round-trip check", "اثبات تونل در سکون"),
            subtitle = homeText(
                "While idle, prove the tunnel with a real request instead of trusting socket state.",
                "در سکون، تونل را با یک درخواست واقعی ثابت کن، نه با وضعیت سوکت.",
            ),
            checked = settings.idleBridgeCheck,
            accent = accent,
            onCheckedChange = {
                store.save(store.snapshot().copy(idleBridgeCheck = it))
            },
        )
    }
}
