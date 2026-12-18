package com.yosra.vpn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yosra.vpn.engine.pow.PowCoreConfig
import com.yosra.vpn.engine.pow.PowEngineStore
import com.yosra.vpn.ui.theme.YosraColors

/**
 * Carrier flip + saved-IPs + idle bridge check, shown under the
 * protocol/carrier choice. The flip switch only exists in Auto carrier:
 * a manual pin must never be overridden by flipping. Applies from the
 * next connection.
 */
@Composable
internal fun PowCarrierSettingsPanel() {
    val context = LocalContext.current
    val store = PowEngineStore.get(context)
    val settings by store.settings.collectAsStateWithLifecycle()
    val flipApplies = settings.carrierChoice == PowCoreConfig.CHOICE_AUTO

    Column(
        modifier = Modifier.fillMaxWidth().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (flipApplies) {
            Text(
                text = homeText("Carrier flip", "چرخش حامل"),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = YosraColors.TextPrimary,
            )
            CarrierSwitchRow(
                title = homeText("Flip carrier on blackhole", "چرخش حامل هنگام سیاه‌چاله"),
                subtitle = homeText(
                    "Auto carrier only. If the carrier connects but carries no data repeatedly, switch between HTTP/2 and HTTP/3 by itself. Applies next connection.",
                    "فقط در حامل خودکار. اگر حامل وصل شد ولی مکرراً داده رد نکرد، خودش بین HTTP/2 و HTTP/3 بچرخد. از اتصال بعدی.",
                ),
                checked = settings.carrierFlipEnabled,
                enabled = true,
                onCheckedChange = {
                    store.save(store.snapshot().copy(carrierFlipEnabled = it))
                },
            )
        }
        if (settings.carrierChoice == PowCoreConfig.CHOICE_MASQUE_H2) {
            CarrierSwitchRow(
                title = homeText("Saved IPs only", "فقط آی‌پی‌های ذخیره‌شده"),
                subtitle = homeText(
                    "Use saved clean addresses only, no scan. Applies next connection.",
                    "فقط آی‌پی‌های تمیز ذخیره‌شده، بدون اسکن. از اتصال بعدی.",
                ),
                checked = settings.savedIpsOnly,
                enabled = true,
                onCheckedChange = {
                    store.save(store.snapshot().copy(savedIpsOnly = it))
                },
            )
        }
        CarrierSwitchRow(
            title = homeText("Idle tunnel round-trip check", "اثبات تونل در سکون"),
            subtitle = homeText(
                "While idle, prove the tunnel with a real request instead of trusting socket state.",
                "در سکون، تونل را با یک درخواست واقعی ثابت کن، نه با وضعیت سوکت.",
            ),
            checked = settings.idleBridgeCheck,
            enabled = true,
            onCheckedChange = {
                store.save(store.snapshot().copy(idleBridgeCheck = it))
            },
        )
    }
}

@Composable
private fun CarrierSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = YosraColors.TextPrimary)
            Text(subtitle, fontSize = 12.sp, lineHeight = 17.sp, color = YosraColors.TextSecondary)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}
