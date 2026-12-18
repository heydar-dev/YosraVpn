package com.yosra.vpn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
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
import com.yosra.vpn.engine.pow.PowEngineSettings
import com.yosra.vpn.engine.pow.PowEngineStore
import com.yosra.vpn.ui.theme.YosraColors

/**
 * MASQUE carrier settings (auto / pinned H2 / pinned H3, blackhole flip,
 * idle bridge round-trip check). Self-contained panel; embed it in the
 * PoW settings screen. Applies from the next connection.
 */
@Composable
internal fun PowCarrierSettingsPanel() {
    val context = LocalContext.current
    val store = PowEngineStore.get(context)
    val settings by store.settings.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier.fillMaxWidth().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = homeText("MASQUE carrier", "حامل MASQUE"),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = YosraColors.TextPrimary,
        )
        Text(
            text = homeText(
                "Auto tries both HTTP/2 and HTTP/3 equally and flips when one connects but carries no data. Applies next connection.",
                "خودکار هر دو مسیر HTTP/2 و HTTP/3 را برابر امتحان می‌کند و اگر یکی وصل شد ولی داده رد نکرد، به دیگری می‌چرخد. از اتصال بعدی.",
            ),
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = YosraColors.TextSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                PowEngineSettings.CARRIER_AUTO to homeText("Auto", "خودکار"),
                PowEngineSettings.CARRIER_H2 to "HTTP/2",
                PowEngineSettings.CARRIER_H3 to "HTTP/3",
            ).forEach { (value, label) ->
                FilterChip(
                    selected = settings.masqueCarrierMode == value,
                    onClick = {
                        store.save(store.snapshot().copy(masqueCarrierMode = value))
                    },
                    label = { Text(label, color = YosraColors.TextPrimary) },
                )
            }
        }
        CarrierSwitchRow(
            title = homeText("Flip carrier on blackhole", "چرخش حامل هنگام سیاه‌چاله"),
            subtitle = homeText(
                "In Auto, switch H2/H3 after repeated connect-but-no-data deaths.",
                "در حالت خودکار، بعد از مرگ‌های مکررِ وصل‌ولی‌بی‌داده، بین H2 و H3 بچرخ.",
            ),
            checked = settings.carrierFlipEnabled,
            enabled = settings.masqueCarrierMode == PowEngineSettings.CARRIER_AUTO,
            onCheckedChange = {
                store.save(store.snapshot().copy(carrierFlipEnabled = it))
            },
        )
        CarrierSwitchRow(
            title = homeText("Chained exit behind WARP", "خروجی زنجیره‌ای پشت WARP"),
            subtitle = homeText(
                "Xray Auto only: WARP comes up first and the exit config dials through it, so the carrier sees only WARP. Slower to connect. Applies next connection.",
                "فقط Xray خودکار: اول WARP بالا می‌آید و کانفیگ خروجی از داخل آن وصل می‌شود تا اپراتور فقط WARP را ببیند. اتصال کندتر می‌شود. از اتصال بعدی.",
            ),
            checked = settings.chainExitBehindWarp,
            enabled = true,
            onCheckedChange = {
                store.save(store.snapshot().copy(chainExitBehindWarp = it))
            },
        )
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
