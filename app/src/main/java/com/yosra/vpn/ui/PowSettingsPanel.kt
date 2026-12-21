package com.yosra.vpn.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.AltRoute
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material3.LinearProgressIndicator
import com.yosra.vpn.engine.pow.CatalogStep
import com.yosra.vpn.engine.pow.PowServerCatalog
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import com.yosra.vpn.engine.pow.MtuAutoScanner
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.outlined.Search
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.rotate
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yosra.vpn.engine.pow.PowNative
import com.yosra.vpn.engine.pow.PowCoreConfig
import com.yosra.vpn.engine.pow.PowEngineSettings
import com.yosra.vpn.engine.pow.PowEngineStore
import com.yosra.vpn.engine.pow.PowIdentityStatus
import com.yosra.vpn.engine.pow.PowLearnedPathSnapshot
import com.yosra.vpn.engine.pow.PowPathMemory
import com.yosra.vpn.engine.exit.ExitProvider
import com.yosra.vpn.engine.exit.GateDirectory
import com.yosra.vpn.engine.exit.RiseupDirectory
import com.yosra.vpn.engine.pow.PowPhase
import com.yosra.vpn.engine.pow.PowRegions
import java.util.Locale
import com.yosra.vpn.engine.pow.PowStatusStore
import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource
import com.yosra.vpn.ui.theme.YosraColors
import com.yosra.vpn.ui.theme.orDefault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class PowMenuChoice(val id: String, val title: String, val hint: String = "", val icon: ImageVector? = null)

/** One radius everywhere on this screen; pills are capsules. */
internal val PowShape = RoundedCornerShape(12.dp)
internal val PowTileShape = RoundedCornerShape(9.dp)
internal val PowPad = 12.dp
internal val PowGap = 10.dp
internal val PowHintSize = 13.sp
internal val PowHintLine = 19.sp
internal val PowBorder = Color.White.copy(alpha = 0.08f)
internal val PowSheetColor get() = YosraColors.SurfaceOverride.orDefault(Color(0xFF101C29))
internal val PowCardBrush get() = ToolCardBrush

@Composable
internal fun PowSettingsScreen(onBack: () -> Unit, onOpenCountries: () -> Unit = {}) {
    val accent = YosraColors.DisconnectedBlue
    var pathVisible by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    ToolPageScaffold(
        accent = accent,
        verticalSpacing = PowGap,
        header = { PowCompactHeader(accent = accent, onBack = onBack) },
    ) {
        item { PowLivePathButton(accent = accent, onClick = { pathVisible = true }) }
        item { PowSettingsPanel(onOpenCountries = onOpenCountries) }
    }
    PowLivePathDialog(visible = pathVisible, onDismissRequest = { pathVisible = false })
}

@Composable
internal fun PowCompactHeader(
    accent: Color,
    onBack: () -> Unit,
    title: String = homeText("Yosra EoW", "خروجی روی وارپ"),
    subtitle: String = homeText("Connection settings", "تنظیمات اتصال"),
    icon: ImageVector = Icons.Outlined.Hub,
) {
    val backLabel = homeText("Back to settings", "برگشت به تنظیمات")
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Color(0x99101C29))
                .border(1.dp, PowBorder, CircleShape)
                .clickable(onClick = onBack)
                .openDrawerOnDpadLeft(onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = backLabel,
                tint = YosraColors.TextPrimary,
                modifier = Modifier.size(22.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(accent.copy(alpha = 0.14f), PowShape)
                .border(1.dp, accent.copy(alpha = 0.30f), PowShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = YosraColors.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Start,
                maxLines = 1,
            )
            Text(
                subtitle,
                color = YosraColors.TextSecondary,
                fontSize = 11.sp,
                textAlign = TextAlign.Start,
                maxLines = 1,
            )
        }
    }
}

/**
 * Lays the panel out right-to-left in Persian so labels, chevrons and switches sit
 * where a Persian reader expects them, and aligns every paragraph to its start.
 */
@Composable
internal fun PowDirectional(content: @Composable () -> Unit) {
    val persian = LocalHomePersian.current
    CompositionLocalProvider(
        LocalLayoutDirection provides if (persian) LayoutDirection.Rtl else LayoutDirection.Ltr,
        LocalTextStyle provides LocalTextStyle.current.copy(textAlign = TextAlign.Start),
        content = content,
    )
}

@Composable
private fun PowSettingsPanel(onOpenCountries: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { PowEngineStore.get(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    val lastConnect by store.lastConnect.collectAsStateWithLifecycle()
    val powStatus by PowStatusStore.status.collectAsStateWithLifecycle()
    val sessionUp = powStatus.phase == PowPhase.CONNECTED
    val cleanPeers = remember(settings.carrierChoice, sessionUp) {
        PowCoreConfig.cleanH2Peers(context)
    }
    val accent = YosraColors.DisconnectedBlue
    val persian = LocalHomePersian.current
    val carriers = listOf(
        PowMenuChoice(
            PowCoreConfig.CHOICE_AUTO,
            homeText("Automatic", "خودکار"),
            homeText(
                "MASQUE HTTP/3 (the fastest mode) is tried first; HTTP/2 is used only if HTTP/3 fails or carries nothing.",
                "اول MASQUE HTTP/3 (سریع‌ترین حالت) امتحان می‌شود؛ HTTP/2 فقط وقتی به کار می‌رود که HTTP/3 وصل نشود یا داده رد نکند.",
            ), icon = Icons.Outlined.Radar,
        ),
        PowMenuChoice(
            PowCoreConfig.CHOICE_MASQUE_H2,
            homeLtr("MASQUE · HTTP/2"),
            homeText(
                "Only the carrier is fixed. IP type and fragment stay in their own settings; saved IPs are tried first, then the scan continues.",
                "فقط حامل ثابت می‌شود؛ نوع IP و تکه‌کردن در تنظیمات خودشان می‌مانند و اول آی‌پی‌های ذخیره‌شده امتحان می‌شوند، بعد اسکن ادامه پیدا می‌کند.",
            ), icon = Icons.Outlined.SettingsEthernet,
        ),
        PowMenuChoice(
            PowCoreConfig.CHOICE_MASQUE_H3,
            homeLtr("MASQUE · HTTP/3"),
            homeText("MASQUE over QUIC/UDP only.", "فقط MASQUE روی QUIC/UDP."), icon = Icons.Outlined.Bolt,
        ),
        PowMenuChoice(
            PowCoreConfig.CHOICE_MASQUE_H3_OVER_H2,
            homeLtr(PowCoreConfig.H3_NEW_METHOD_LABEL),
            homeText(
                "A new MASQUE connection method for HTTP/3.",
                "روش جدید MASQUE برای اتصال HTTP/3.",
            ), icon = Icons.AutoMirrored.Outlined.AltRoute,
        ),
        PowMenuChoice(
            PowCoreConfig.CHOICE_WIREGUARD,
            homeLtr("WireGuard"),
            homeText(
                "Plain WireGuard WARP. IP type comes from the IP setting below.",
                "WARP با WireGuard ساده؛ نوع IP از تنظیم IP پایین می‌آید.",
            ), icon = Icons.Outlined.Shield,
        ),
        PowMenuChoice(
            PowCoreConfig.CHOICE_WOW,
            homeText("WARP-in-WARP", "WARP داخل WARP"),
            homeText(
                "WARP inside WARP. IP type comes from the IP setting below.",
                "WARP داخل WARP؛ نوع IP از تنظیم IP پایین می‌آید.",
            ), icon = Icons.Outlined.Layers,
        ),
    )
    val scans = listOf(
        PowMenuChoice(
            PowCoreConfig.SCAN_TURBO,
            homeText("Fast", "سریع"),
            homeText("Short scan, quickest connect.", "اسکن کوتاه و اتصال سریع‌تر."), icon = Icons.Outlined.Bolt,
        ),
        PowMenuChoice(
            PowCoreConfig.SCAN_BALANCED,
            homeText("Balanced", "متعادل"),
            homeText("A balance of speed and coverage.", "تعادل بین سرعت و تعداد آی‌پی‌های بررسی‌شده."), icon = Icons.Outlined.Speed,
        ),
        PowMenuChoice(
            PowCoreConfig.SCAN_THOROUGH,
            homeText("Thorough", "دقیق"),
            homeText("Checks more addresses, takes longer.", "آی‌پی‌های بیشتری بررسی می‌شود و زمان بیشتری می‌برد."), icon = Icons.Outlined.Search,
        ),
    )
    val exits = listOf(
        PowMenuChoice(
            PowEngineSettings.EXIT_CHAIN,
            homeLtr("WARP → Psiphon"),
            homeText(
                "Default. Traffic goes through WARP, then exits via Psiphon. Works best with WireGuard or MASQUE HTTP/2.",
                "پیش‌فرض. ترافیک از WARP وارد Psiphon می‌شود. با WireGuard یا MASQUE HTTP/2 بهتر کار می‌کند.",
            ), icon = Icons.AutoMirrored.Outlined.AltRoute,
        ),
        PowMenuChoice(
            PowEngineSettings.EXIT_RISEUP,
            homeLtr("WARP → RiseupVPN"),
            homeText(
                "Traffic goes through WARP, then exits via a RiseupVPN gateway in the country below.",
                "ترافیک از WARP وارد درگاه RiseupVPN در کشور پایین می‌شود و از آنجا خارج می‌شود.",
            ), icon = Icons.Outlined.Hub,
        ),
        PowMenuChoice(
            PowEngineSettings.EXIT_VPNGATE,
            homeLtr("WARP → VPN Gate"),
            homeText(
                "Traffic goes through WARP, then exits via a volunteer VPN Gate relay. Volunteer relays log connections.",
                "ترافیک از WARP وارد سرور داوطلب VPN Gate می‌شود. سرورهای داوطلب اطلاعات اتصال را ثبت می‌کنند.",
            ), icon = Icons.Outlined.Public,
        ),
        PowMenuChoice(
            PowEngineSettings.EXIT_WARP,
            homeText("WARP only (no exit)", "فقط WARP (بدون خروجی)"),
            homeText(
                "Traffic exits straight through WARP. No exit service on top.",
                "ترافیک مستقیم از WARP خارج می‌شود و هیچ سرویس خروجی روی آن نیست.",
            ), icon = Icons.Outlined.Shield,
        ),
        PowMenuChoice(
            PowEngineSettings.EXIT_PSIPHON,
            homeText("Psiphon only (no WARP)", "فقط Psiphon (بدون WARP)"),
            homeText(
                "Psiphon connects on its own; WARP is never started. Lighter on battery, harder through DPI.",
                "Psiphon بدون WARP وصل می‌شود. مصرف باتری کمتر، ولی عبور از DPI سخت‌تر.",
            ), icon = Icons.Outlined.Route,
        ),
    )
    val fetches = listOf(
        PowMenuChoice(
            PowCoreConfig.KEY_AUTO,
            homeText("Automatic", "خودکار"),
            homeText(
                "First the three OOB methods, one at a time (disoob-byte0-ttl1, then oob-insni+5-ttl1, then oob-byte0-nottl). Only if all three fail: relay, ECH, split ClientHello and the current network together; the first ready route sends the request.",
                "اول سه روش OOB یکی‌یکی امتحان می‌شود (disoob-byte0-ttl1، بعد oob-insni+5-ttl1، بعد oob-byte0-nottl). فقط اگر هر سه ناموفق باشند، رله، ECH، تکه‌کردن ClientHello و شبکه فعلی با هم امتحان می‌شوند و اولین مسیر آماده درخواست را می‌فرستد.",
            ), icon = Icons.Outlined.Radar,
        ),
        PowMenuChoice(
            PowCoreConfig.KEY_OOB,
            homeText("OOB only", "فقط OOB"),
            homeText(
                "Only the OOB desync (Android: oob-byte0-nottl first, then ttl1 variants; TLS 1.2 then 1.3). Winning method tried first next time. No relay, ECH or split hello.",
                "فقط روش OOB، یکی‌یکی: disoob-byte0-ttl1، بعد oob-insni+5-ttl1، بعد oob-byte0-nottl (اول TLS 1.3، بعد TLS 1.2). روش برنده برای درخواست بعدی اول امتحان می‌شود. بدون رله، ECH یا تکه‌کردن ClientHello.",
            ), icon = Icons.Outlined.VisibilityOff,
        ),
        PowMenuChoice(
            PowCoreConfig.KEY_ECH,
            homeLtr("ECH"),
            homeText(
                "Only ECH on a clean Cloudflare edge. No split hello and no direct route.",
                "فقط ECH روی آی‌پی تمیز Cloudflare؛ بدون تکه‌کردن ClientHello و بدون مسیر مستقیم.",
            ), icon = Icons.Outlined.Lock,
        ),
        PowMenuChoice(
            PowCoreConfig.KEY_FRAGMENT,
            homeText("Split ClientHello", "تکه‌کردن ClientHello"),
            homeText(
                "Only split ClientHello on a clean Cloudflare edge. No ECH and no direct route.",
                "فقط ClientHello تکه‌تکه روی آی‌پی تمیز Cloudflare؛ بدون ECH و بدون مسیر مستقیم.",
            ), icon = Icons.Outlined.ContentCut,
        ),
        PowMenuChoice(
            PowCoreConfig.KEY_EXTERNAL,
            homeText("Current network", "از شبکه فعلی"),
            homeText(
                "Uses this network as-is (or another VPN you already turned on). No edge probe.",
                "از همین شبکه (یا VPN دیگری که روشن کرده‌ای) مستقیم می‌رود؛ آی‌پی تمیز اسکن نمی‌شود.",
            ), icon = Icons.Outlined.Wifi,
        ),
    )
    val usesCleanH2 = settings.carrierChoice in setOf(
        PowCoreConfig.CHOICE_AUTO,
        PowCoreConfig.CHOICE_MASQUE_H2,
    )

    PowDirectional {
        Column(verticalArrangement = Arrangement.spacedBy(PowGap)) {
            if (!PowNative.available) {
                Text(
                    homeText(PowNative.unavailableReason, "این گوشی از خروجی روی وارپ (EoW) پشتیبانی نمی‌کند."),
                    color = YosraColors.ErrorRed,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(YosraColors.ErrorRed.copy(alpha = 0.08f), PowShape)
                        .border(1.dp, YosraColors.ErrorRed.copy(alpha = 0.24f), PowShape)
                        .padding(PowPad),
                )
            }
            PowStatusCard(
                phase = powStatus.phase,
                progress = powStatus.progressPercent,
                described = lastConnect.describe(),
                cleanPeers = if (usesCleanH2) cleanPeers else null,
            )
            PowCard {
                PowPickerRow(
                    icon = Icons.Outlined.Route,
                    label = homeText("Carrier type", "نوع حامل"),
                    sheetTitle = homeText("Carrier type", "نوع حامل"),
                    choices = carriers,
                    selectedId = settings.carrierChoice,
                    unlistedTitle = homeText("Saved choice", "انتخاب ذخیره‌شده"),
                    accent = accent,
                    onSelect = { store.save(settings.copy(carrierChoice = it)) },
                )
                PowRowDivider()
                PowPickerRow(
                    icon = Icons.Outlined.Public,
                    label = homeText("Exit", "خروجی"),
                    sheetTitle = homeText("Exit", "خروجی"),
                    choices = exits,
                    selectedId = settings.exitMode,
                    accent = accent,
                    onSelect = { store.save(settings.copy(exitMode = it)) },
                )
                if (settings.exitMode != PowEngineSettings.EXIT_WARP) {
                    PowRowDivider()
                    PowCatalogRow(accent, settings.exitMode)
                    val nameLocale = if (persian) Locale("fa") else Locale.ENGLISH
                    val providerName = when (settings.exitMode) {
                        PowEngineSettings.EXIT_RISEUP -> homeLtr("RiseupVPN")
                        PowEngineSettings.EXIT_VPNGATE -> homeLtr("VPN Gate")
                        else -> homeText("Psiphon", "سایفون")
                    }
                    PowRowDivider()
                    PowCountryNavRow(
                        label = homeText("Exit country", "کشور خروجی"),
                        subtitle = providerName,
                        value = settings.requestedExitCountry.takeIf { it.isNotBlank() }
                            ?.let { PowRegions.name(it, nameLocale) }
                            ?: homeText("Automatic", "خودکار"),
                        accent = accent,
                        onClick = onOpenCountries,
                    )
                }
            }
            PowAdvancedCard(store = store, settings = settings, exits = exits, scans = scans, fetches = fetches, accent = accent)
        }
    }
}

/** «تنظیمات پیشرفته»: collapsible card with the HTTP/2 speed and tunnel options. */
@Composable
private fun PowAdvancedCard(
    store: PowEngineStore,
    settings: PowEngineSettings,
    exits: List<PowMenuChoice>,
    scans: List<PowMenuChoice>,
    fetches: List<PowMenuChoice>,
    accent: Color,
) {
    var expanded by remember { mutableStateOf(false) }
    val chevron by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(260),
        label = "powAdvancedChevron",
    )
    val obfuscations = listOf(
        PowMenuChoice(
            PowEngineSettings.H2_OBFS_UNCHANGED,
            homeText("Unchanged", "بدون تغییر"),
            homeText("Same obfuscation as other methods.", "همان مبهم‌سازی بقیه روش‌ها."), icon = Icons.Outlined.Tune,
        ),
        PowMenuChoice(
            "light",
            homeText("Light", "سبک"),
            homeText("Less overhead; HTTP/2 already hides in TLS.", "سربار کمتر؛ HTTP/2 خودش داخل TLS پنهان است."), icon = Icons.Outlined.Bolt,
        ),
        PowMenuChoice(
            "off",
            homeText("Off", "خاموش"),
            homeText("Fastest, least CPU. Use if the link is stable.", "سریع‌ترین و کم‌مصرف‌ترین؛ اگر اتصال پایدار است."), icon = Icons.Outlined.Block,
        ),
    )
    val fragments = listOf(
        PowMenuChoice(
            PowEngineSettings.H2_FRAG_AUTO,
            homeText("Auto", "خودکار"),
            homeText("Turns on by itself when DPI is suspected.", "اگه DPI حس بشه خودش روشن می‌شه."), icon = Icons.Outlined.Radar,
        ),
        PowMenuChoice(
            PowEngineSettings.H2_FRAG_ON,
            homeText("On", "روشن"),
            homeText("Always split the ClientHello. A bit slower.", "همیشه ClientHello تکه می‌شه. کمی کندتر."), icon = Icons.Outlined.ContentCut,
        ),
        PowMenuChoice(
            PowEngineSettings.H2_FRAG_OFF,
            homeText("Off", "خاموش"),
            homeText("Never split. Fastest.", "هیچ‌وقت تکه نمی‌شه. سریع‌ترین."), icon = Icons.Outlined.Block,
        ),
    )
    val fingerprints = listOf(
        PowMenuChoice(
            PowEngineSettings.H2_FP_DEFAULT,
            homeText("Default", "پیش‌فرض"),
            homeText("The one it always used", "همونی که تا حالا بود"), icon = Icons.Outlined.Fingerprint,
        ),
        PowMenuChoice("chrome", homeText("Chrome", "کروم"), homeText("Looks like Chrome", "شبیه مرورگر کروم"), icon = Icons.Outlined.Language),
        PowMenuChoice("firefox", homeText("Firefox", "فایرفاکس"), homeText("Looks like Firefox", "شبیه مرورگر فایرفاکس"), icon = Icons.Outlined.Explore),
        PowMenuChoice("safari", homeText("Safari / iPhone", "سافاری / آیفون"), homeText("Looks like an iPhone", "شبیه گوشی آیفون"), icon = Icons.Outlined.PhoneIphone),
        PowMenuChoice("android", homeText("Android", "اندروید"), homeText("Looks like an Android app", "شبیه برنامه‌های اندروید"), icon = Icons.Outlined.PhoneAndroid),
        PowMenuChoice("random", homeText("Random", "تصادفی"), homeText("Picks one each time", "هر بار خودش یکی رو برمی‌داره"), icon = Icons.Outlined.Shuffle),
    )
    val ipVersions = listOf(
        PowMenuChoice(
            PowEngineSettings.MASQUE_IP_AUTO,
            homeText("Auto", "خودکار"),
            homeText("Same as before; the app decides", "مثل قبل، خود برنامه انتخاب می‌کنه"), icon = Icons.Outlined.Radar,
        ),
        PowMenuChoice("v4", homeLtr("IPv4"), homeText("Regular addresses", "آدرس‌های معمولی"), icon = Icons.Outlined.Public),
        PowMenuChoice("v6", homeLtr("IPv6"), homeText("If your internet has no IPv6, it uses IPv4", "اگه اینترنتت IPv6 نداشت، با IPv4 وصل می‌شه"), icon = Icons.Outlined.Dns),
        PowMenuChoice("both", homeText("Both", "هر دو"), homeText("Tries both", "هر دو رو امتحان می‌کنه"), icon = Icons.Outlined.Hub),
    )
    val mtus = listOf(
        PowMenuChoice("1280", homeLtr("1280"), homeText("Safest on every network.", "امن‌ترین روی همه شبکه‌ها."), icon = Icons.Outlined.Shield),
        PowMenuChoice("1350", homeLtr("1350"), homeText("Bigger packets, less overhead.", "بسته‌های بزرگ‌تر، سربار کمتر."), icon = Icons.Outlined.Speed),
        PowMenuChoice(
            PowEngineSettings.TUN_MTU_DEFAULT.toString(),
            homeLtr(PowEngineSettings.TUN_MTU_DEFAULT.toString()),
            homeText("Default tunnel MTU.", "MTU پیش‌فرض تونل."), icon = Icons.Outlined.Tune,
        ),
    ).let { list ->
        val id = settings.tunMtu.toString()
        if (list.none { it.id == id }) {
            list + PowMenuChoice(id, homeLtr(id), homeText("Custom value", "مقدار دلخواه"), icon = Icons.Outlined.Edit)
        } else {
            list
        }
    }
    val validateSecs = PowEngineSettings.MASQUE_VALIDATE_CHOICES.map { secs -> PowMenuChoice(secs.toString(), homeLtr("$secs s"), if (secs == PowEngineSettings.MASQUE_VALIDATE_DEFAULT_SECS) homeText("Default", "پیش‌فرض") else "", icon = Icons.Outlined.CheckCircle) }
    val keepaliveSecs = PowEngineSettings.H2_KEEPALIVE_CHOICES.map { secs -> PowMenuChoice(secs.toString(), homeLtr("$secs s"), if (secs == PowEngineSettings.H2_KEEPALIVE_DEFAULT_SECS) homeText("Default", "پیش‌فرض") else "", icon = Icons.Outlined.Sync) }
    val keepaliveTimeoutSecs = PowEngineSettings.H2_KEEPALIVE_TIMEOUT_CHOICES.map { secs -> PowMenuChoice(secs.toString(), homeLtr("$secs s"), if (secs == PowEngineSettings.H2_KEEPALIVE_TIMEOUT_DEFAULT_SECS) homeText("Default", "پیش‌فرض") else "", icon = Icons.Outlined.Timer) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(PowShape)
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, if (expanded) accent.copy(alpha = 0.35f) else YosraColors.Divider.copy(alpha = 0.45f), PowShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 66.dp)
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PowIconTile(Icons.Outlined.Tune, accent)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    homeText("Advanced settings", "تنظیمات پیشرفته"),
                    color = YosraColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 22.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    homeText("Carrier tuning, speed, MTU, tunnels, logs", "تنظیم حامل، سرعت، MTU، تونل، لاگ"),
                    color = YosraColors.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = if (expanded) accent else YosraColors.TextSecondary,
                modifier = Modifier
                    .size(22.dp)
                    .rotate(chevron),
            )
        }
        PowExpandBody(visible = expanded) {
                PowCarrierSettingsPanel()
                PowRowDivider()
                PowSwitchRow(
                    icon = Icons.Outlined.Call,
                    title = homeText("STUN opener", "بازکننده STUN"),
                    subtitle = homeText(
                        "Before MASQUE HTTP/3, send a short call-like UDP (STUN) opener so the path looks like a voice call. Off by default; applies next connection.",
                        "قبل از MASQUE HTTP/3 یک بازکنندهٔ کوتاه UDP شبیه تماس (STUN) می‌فرستد تا مسیر شبیه تماس صوتی دیده شود. پیش‌فرض خاموش است؛ از اتصال بعدی اعمال می‌شود.",
                    ),
                    checked = settings.masqueStunOpener,
                    accent = accent,
                    onCheckedChange = { store.save(settings.copy(masqueStunOpener = it)) },
                )
                PowRowDivider()
                PowBufferPickerRow(
                    icon = Icons.Outlined.Speed,
                    label = homeText("Transfer buffer", "بافر انتقال"),
                    sheetTitle = homeText("Transfer buffer", "بافر انتقال"),
                    selectedKb = settings.tunTcpBufferKb,
                    accent = accent,
                    onSelectKb = { store.save(settings.copy(tunTcpBufferKb = it)) },
                )
                PowRowDivider()
                PowSwitchRow(
                    icon = Icons.Outlined.Speed,
                    title = homeText("Rank gateways by speed", "رتبه‌بندی گیت‌وی بر اساس سرعت"),
                    subtitle = homeText(
                        "Short download sample on 2-3 healthy gateways, fastest wins. Cached per network. On by default; applies next connection.",
                        "نمونهٔ دانلود کوتاه روی ۲ تا ۳ گیت‌وی سالم؛ سریع‌ترین انتخاب می‌شود و برای هر شبکه ذخیره می‌شود. پیش‌فرض روشن است؛ از اتصال بعدی اعمال می‌شود.",
                    ),
                    checked = settings.gatewayThroughputRanking,
                    accent = accent,
                    onCheckedChange = { store.save(settings.copy(gatewayThroughputRanking = it)) },
                )
                PowRowDivider()
                PowSwitchRow(
                    icon = Icons.Outlined.Hub,
                    title = homeText("Parallel carriers", "حامل‌های موازی"),
                    subtitle = homeText(
                        "3 independent MASQUE carriers; each service stays on one carrier, services spread across them. Off by default; applies next connection.",
                        "۳ حامل مستقل MASQUE؛ هر سرویس روی یک حامل می‌ماند و سرویس‌ها بینشان پخش می‌شوند. پیش‌فرض خاموش است؛ از اتصال بعدی اعمال می‌شود.",
                    ),
                    checked = settings.parallelMasqueCarriers,
                    accent = accent,
                    onCheckedChange = { store.save(settings.copy(parallelMasqueCarriers = it)) },
                )
                PowRowDivider()
                PowPickerRow(
                    icon = Icons.Outlined.Radar,
                    label = homeText("Search mode", "حالت جستجو"),
                    sheetTitle = homeText("Search mode", "حالت جستجو"),
                    choices = scans,
                    selectedId = settings.scanMode,
                    accent = accent,
                    onSelect = { store.save(settings.copy(scanMode = it)) },
                )
                if (settings.usesGateExit) {
                    val provider = if (settings.exitMode == PowEngineSettings.EXIT_RISEUP) {
                        ExitProvider.RISEUP
                    } else {
                        ExitProvider.VPN_GATE
                    }
                    if (provider == ExitProvider.VPN_GATE) {
                        PowRowDivider()
                        PowPickerRow(
                            icon = Icons.Outlined.Refresh,
                            label = homeText("Refresh server list", "تازه‌سازی فهرست سرورها"),
                            sheetTitle = homeText("Refresh server list", "تازه‌سازی فهرست سرورها"),
                            subtitle = homeText(
                                "On connection. Volunteer relays log connections.",
                                "هنگام اتصال. سرورهای داوطلب اطلاعات اتصال را ثبت می‌کنند.",
                            ),
                            choices = PowEngineSettings.GATE_CACHE_CHOICES.map {
                                PowMenuChoice(it.toString(), homeText("$it h", "$it ساعت"), icon = Icons.Outlined.Refresh)
                            },
                            selectedId = settings.gateCacheHours.toString(),
                            accent = accent,
                            onSelect = { store.save(settings.copy(gateCacheHours = it.toInt())) },
                        )
                    }
                }
                PowRowDivider()
                PowSwitchRow(
                    icon = Icons.Outlined.Bolt,
                    title = homeText("Optimized mode", "حالت بهینه"),
                    subtitle = homeText("Lighter checks, less battery", "بررسی‌های سبک‌تر؛ باتری کمتر مصرف می‌شه"),
                    checked = settings.optimizedMode,
                    accent = accent,
                    onCheckedChange = { store.save(settings.copy(optimizedMode = it)) },
                )
                PowRowDivider()
                PowSwitchRow(
                    icon = Icons.Outlined.Speed,
                    title = homeText("HTTP/3 tuning", "بهینه‌سازی HTTP/3"),
                    subtitle = homeText(
                        "Smoother packet pacing, suits Irancell",
                        "ارسال منظم‌تر داده؛ روی ایرانسل بهتر جواب می‌ده",
                    ),
                    checked = settings.quicTuned,
                    accent = accent,
                    onCheckedChange = { store.save(settings.copy(quicTuned = it)) },
                )
                PowRowDivider()
            PowPickerRow(
                icon = Icons.Outlined.Route,
                label = homeText("Psiphon connection strategy", "روش اتصال سایفون"),
                sheetTitle = homeText("Psiphon connection strategy", "روش اتصال سایفون"),
                subtitle = homeText("Choose how the inner tunnel connects. Applies next connection.", "روش برقراری تونل داخلی سایفون را انتخاب کنید. از اتصال بعدی اعمال می‌شود."),
                choices = listOf(
                    PowMenuChoice("auto", homeText("Auto", "خودکار"), homeText("Automatically tries methods until one connects.", "روش‌ها را خودکار امتحان می‌کند تا یکی وصل شود"), Icons.Outlined.Radar),
                    PowMenuChoice("A", homeText("Method A", "روش A"), homeText("Fronted Meek through a CDN.", "اتصال با Fronted Meek از طریق CDN"), Icons.Outlined.Public),
                    PowMenuChoice("F", homeText("Method F", "روش F"), homeText("Standard Psiphon protocols.", "پروتکل‌های استاندارد سایفون"), Icons.Outlined.Route),
                    PowMenuChoice("U", homeLtr("Unfronted Meek"), homeText("Meek directly to a Psiphon server.", "اتصال Meek به سرور سایفون بدون Fronting"), Icons.Outlined.Hub),
                    PowMenuChoice("S", homeLtr("Shadowsocks"), homeText("Use only Shadowsocks-OSSH.", "فقط اتصال بر پایهٔ Shadowsocks"), Icons.Outlined.Shield),
                ),
                selectedId = settings.psiphonStrategy,
                accent = accent,
                onSelect = { store.save(settings.copy(psiphonStrategy = it)) },
            )
            if (settings.psiphonStrategy != "auto") {
                PowRowDivider()
                PowSwitchRow(
                    icon = Icons.AutoMirrored.Outlined.AltRoute,
                    title = homeText(
                        "Try other methods if chosen fails",
                        "اگه روش انتخابی وصل نشد، بقیه رو امتحان کن",
                    ),
                    subtitle = homeText(
                        "Manual method only: chosen first, then the rest. Off means only the chosen method. Applies next connection.",
                        "فقط برای روش دستی: اول روش انتخابی، بعد بقیه. خاموش یعنی فقط همان روش انتخابی. از اتصال بعدی اعمال می‌شود.",
                    ),
                    checked = settings.psiphonFallback,
                    accent = accent,
                    onCheckedChange = { store.save(settings.copy(psiphonFallback = it)) },
                )
            }
            PowRowDivider()
            PowSwitchRow(
                icon = Icons.Outlined.Bolt,
                title = homeText("Speed test when connecting", "تست سرعت هنگام اتصال"),
                subtitle = homeText(
                    "MASQUE H2 + Psiphon only. Uses data and adds connection time. Applies next connection.",
                    "فقط MASQUE H2 + Psiphon؛ مصرف اینترنت و زمان اتصال بیشتر. از اتصال بعدی.",
                ),
                checked = settings.startupSpeedTest,
                accent = accent,
                onCheckedChange = { store.save(settings.copy(startupSpeedTest = it)) },
            )
            PowRowDivider()
            PowPickerRow(
                icon = Icons.Outlined.Shield,
                label = homeText("HTTP/2 obfuscation", "مبهم‌سازی HTTP/2"),
                sheetTitle = homeText("Obfuscation on MASQUE HTTP/2", "مبهم‌سازی روی MASQUE HTTP/2"),
                choices = obfuscations,
                selectedId = settings.h2Obfuscation,
                accent = accent,
                onSelect = { store.save(settings.copy(h2Obfuscation = it)) },
            )
            PowRowDivider()
            PowPickerRow(
                icon = Icons.Outlined.Shield,
                label = homeText("H2 fragment", "H2 fragment"),
                sheetTitle = homeText("H2 fragment (MASQUE HTTP/2)", "H2 fragment (MASQUE HTTP/2)"),
                choices = fragments,
                selectedId = settings.h2FragmentMode,
                accent = accent,
                onSelect = { store.save(settings.copy(h2FragmentMode = it)) },
            )
            PowRowDivider()
            PowMtuPickerRow(
                icon = Icons.Outlined.Hub,
                label = homeText("Tunnel MTU", "MTU تونل"),
                sheetTitle = homeText("Tunnel MTU", "MTU تونل"),
                choices = mtus,
                selectedId = settings.tunMtu.toString(),
                accent = accent,
                onSelect = { id -> store.save(settings.copy(tunMtu = id.toIntOrNull() ?: PowEngineSettings.TUN_MTU_DEFAULT)) },
            )
            PowRowDivider()
            PowPickerRow(
                icon = Icons.Outlined.Fingerprint,
                label = homeText("Connection fingerprint", "فینگرپرینت اتصال"),
                subtitle = homeText("If it won't connect, try another one", "اگه وصل نشدی، یکی دیگه رو امتحان کن"),
                sheetTitle = homeText("Connection fingerprint", "فینگرپرینت اتصال"),
                choices = fingerprints,
                selectedId = settings.h2Fingerprint,
                accent = accent,
                onSelect = { store.save(settings.copy(h2Fingerprint = it)) },
            )
            PowRowDivider()
            PowPickerRow(
                icon = Icons.Outlined.Public,
                label = homeText("IP address type", "نوع آدرس IP"),
                subtitle = homeText("If it won't connect, try IPv6", "اگه وصل نشدی، IPv6 رو امتحان کن"),
                sheetTitle = homeText("IP address type", "نوع آدرس IP"),
                choices = ipVersions,
                selectedId = settings.masqueIpVersion,
                accent = accent,
                onSelect = { store.save(settings.copy(masqueIpVersion = it)) },
            )
            PowRowDivider()
            PowSwitchRow(
                icon = Icons.Outlined.CheckCircle,
                title = homeText("Check data really passes", "بررسی عبور واقعی داده"),
                subtitle = homeText(
                    "Before accepting a MASQUE H2 server, prove traffic flows through it. Off connects faster but may pick a dead path. Applies next connection.",
                    "قبل از قبول سرور MASQUE H2 ثابت می‌کند داده از آن رد می‌شود. خاموش سریع‌تر وصل می‌شود ولی ممکن است مسیر مرده انتخاب شود. از اتصال بعدی.",
                ),
                checked = settings.masqueDataCheck,
                accent = accent,
                onCheckedChange = { store.save(settings.copy(masqueDataCheck = it)) },
            )
            PowRowDivider()
            PowPickerRow(
                icon = Icons.Outlined.Speed,
                label = homeText("Data check time limit", "مهلت بررسی داده"),
                subtitle = homeText(
                    "How long the data check may take before trying another server",
                    "بررسی داده چقدر طول بکشد تا سرور دیگری امتحان شود",
                ),
                sheetTitle = homeText("Data check time limit", "مهلت بررسی داده"),
                choices = validateSecs,
                selectedId = settings.masqueValidateSecs.toString(),
                accent = accent,
                onSelect = { id ->
                    store.save(
                        settings.copy(
                            masqueValidateSecs = id.toIntOrNull()
                                ?: PowEngineSettings.MASQUE_VALIDATE_DEFAULT_SECS,
                        ),
                    )
                },
            )
            PowRowDivider()
            PowPickerRow(
                icon = Icons.Outlined.Refresh,
                label = homeText("Keepalive interval", "فاصلهٔ نگه‌داری اتصال"),
                subtitle = homeText(
                    "How often MASQUE H2 pings the server to keep the link alive",
                    "MASQUE H2 هر چند وقت یک بار به سرور پینگ بزند تا اتصال زنده بماند",
                ),
                sheetTitle = homeText("Keepalive interval", "فاصلهٔ نگه‌داری اتصال"),
                choices = keepaliveSecs,
                selectedId = settings.h2KeepaliveSecs.toString(),
                accent = accent,
                onSelect = { id ->
                    store.save(
                        settings.copy(
                            h2KeepaliveSecs = id.toIntOrNull()
                                ?: PowEngineSettings.H2_KEEPALIVE_DEFAULT_SECS,
                        ),
                    )
                },
            )
            PowRowDivider()
            PowPickerRow(
                icon = Icons.Outlined.Radar,
                label = homeText("Keepalive reply wait", "مهلت پاسخ نگه‌داری اتصال"),
                subtitle = homeText(
                    "No reply within this time drops the link and rescans",
                    "اگر در این مدت پاسخی نیاید، اتصال قطع و دوباره اسکن می‌شود",
                ),
                sheetTitle = homeText("Keepalive reply wait", "مهلت پاسخ نگه‌داری اتصال"),
                choices = keepaliveTimeoutSecs,
                selectedId = settings.h2KeepaliveTimeoutSecs.toString(),
                accent = accent,
                onSelect = { id ->
                    store.save(
                        settings.copy(
                            h2KeepaliveTimeoutSecs = id.toIntOrNull()
                                ?: PowEngineSettings.H2_KEEPALIVE_TIMEOUT_DEFAULT_SECS,
                        ),
                    )
                },
            )
            PowRowDivider()
            PowSwitchRow(
                icon = Icons.AutoMirrored.Outlined.AltRoute,
                title = homeText("Two tunnels at once", "دو تونل همزمان"),
                subtitle = homeText(
                    "Faster; each site keeps one tunnel",
                    "سریع‌تر؛ هر سایت از یک تونل ثابت",
                ),
                checked = settings.psiphonTunnelPool,
                accent = accent,
                onCheckedChange = { store.save(settings.copy(psiphonTunnelPool = it)) },
            )
            PowRowDivider()
            PowSwitchRow(
                icon = Icons.Outlined.BugReport,
                title = homeText("Logs to logcat", "لاگ در logcat"),
                subtitle = homeText("Read POW logs over adb (tag Yosra-POW)", "برای عیب‌یابی با کامپیوتر (adb)"),
                checked = settings.logcatMirror,
                accent = accent,
                onCheckedChange = { store.save(settings.copy(logcatMirror = it)) },
            )
            PowRowDivider()
            PowKeyCard(store = store, settings = settings, fetches = fetches, accent = accent)
            PowLearnedPathsCard(store = store, accent = accent)
        }
    }
}

/** Compact live status: dot + state on the first line, one LTR technical line under it. */
@Composable
private fun PowStatusCard(
    phase: PowPhase,
    progress: Int,
    described: String,
    cleanPeers: List<String>?,
) {
    val connecting = phase in setOf(PowPhase.STARTING, PowPhase.OUTER, PowPhase.INNER, PowPhase.BRIDGING)
    val tone = when {
        phase == PowPhase.CONNECTED -> YosraColors.ConnectedGreen
        phase == PowPhase.FAILED -> YosraColors.ErrorRed
        connecting -> YosraColors.DisconnectingAmber
        else -> YosraColors.TextSecondary
    }
    val title = when {
        phase == PowPhase.CONNECTED -> homeText("Connected", "متصل")
        phase == PowPhase.FAILED -> homeText("Connection failed", "اتصال ناموفق")
        connecting -> homeText("Connecting…", "در حال اتصال…")
        else -> homeText("Not connected", "متصل نیست")
    }
    val detail: AnnotatedString? = when {
        phase == PowPhase.CONNECTED && described.isNotBlank() -> latinDigits(homeLtr(described))
        connecting && progress > 0 -> latinDigits(homeLtr("$progress%"))
        described.isNotBlank() -> latinDigits(homeText("Last: ", "آخرین: ") + homeLtr(described))
        else -> null
    }
    val cleanLine: AnnotatedString? = when {
        cleanPeers == null -> null
        cleanPeers.isEmpty() -> AnnotatedString(
            homeText("No clean HTTP/2 address saved yet", "هنوز آی‌پی تمیز HTTP/2 ذخیره نشده"),
        )
        else -> {
            val extra = cleanPeers.size - 2
            val list = cleanPeers.take(2).joinToString(", ") + if (extra > 0) " +$extra" else ""
            latinDigits(homeText("Clean IPs ", "آی‌پی تمیز ") + homeLtr(list))
        }
    }
    val pulse = rememberInfiniteTransition(label = "powDot")
    val dotAlpha by pulse.animateFloat(
        initialValue = 1f,
        targetValue = if (connecting) 0.25f else 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "powDotAlpha",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(PowShape)
            .background(Brush.horizontalGradient(listOf(tone.copy(alpha = 0.14f), Color(0xD90B1724))))
            .border(1.dp, tone.copy(alpha = 0.28f), PowShape)
            .padding(horizontal = PowPad, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PowGap),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(tone.copy(alpha = 0.14f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .alpha(dotAlpha)
                    .background(tone, CircleShape),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                title,
                color = if (phase == PowPhase.IDLE) YosraColors.TextPrimary else tone,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            if (detail != null) {
                Text(
                    detail,
                    color = YosraColors.TextPrimary.copy(alpha = 0.82f),
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (cleanLine != null) {
                Text(
                    cleanLine,
                    color = YosraColors.TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
internal fun PowCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(PowShape)
            .background(PowCardBrush, PowShape)
            .border(1.dp, PowBorder, PowShape),
        content = { content() },
    )
}

@Composable
internal fun PowRowDivider() {
    HorizontalDivider(
        color = YosraColors.Divider.copy(alpha = 0.45f),
        thickness = 1.dp,
        modifier = Modifier.padding(start = 58.dp, end = 14.dp),
    )
}

@Composable
internal fun PowIconTile(icon: ImageVector, tint: Color) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .background(tint.copy(alpha = 0.13f), PowTileShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

/** Small capsule used for the current value and for status badges. */
@Composable
internal fun PowPill(
    text: AnnotatedString,
    tint: Color,
    chevron: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .widthIn(max = 190.dp)
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.26f), CircleShape)
            .padding(start = 10.dp, end = if (chevron) 6.dp else 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text,
            color = tint,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (chevron) {
            Icon(
                Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** A compact on/off row: icon, title and a one-line subtitle, switch at the end. The whole row toggles. */
@Composable
internal fun PowSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    accent: Color,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PowIconTile(icon, accent)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = YosraColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 22.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    color = YosraColors.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // The row handles the tap, so the switch skips its 48dp touch box.
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = accent,
                checkedThumbColor = Color.White,
            ),
        )
    }
}

/** Country row that opens the default full-screen country UI, shared by Psiphon, Riseup and VPN Gate. */
@Composable
internal fun PowCountryNavRow(
    label: String,
    subtitle: String,
    value: String,
    accent: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PowIconTile(Icons.Outlined.Public, accent)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                label,
                color = YosraColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 22.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                color = YosraColors.TextSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PowPill(latinDigits(value), accent, chevron = true)
    }
}

/** A compact setting row: icon + label at the start, current value pill at the end; tap opens a sheet. */
@Composable
internal fun PowPickerRow(
    icon: ImageVector,
    label: String,
    sheetTitle: String,
    choices: List<PowMenuChoice>,
    selectedId: String,
    accent: Color,
    onSelect: (String) -> Unit,
    tileTint: Color = accent,
    subtitle: String? = null,
    unlistedTitle: String? = null,
) {
    var open by remember { mutableStateOf(false) }
    val selected = choices.firstOrNull { it.id == selectedId }
        ?: unlistedTitle?.let { PowMenuChoice(selectedId, it) }
        ?: choices.first()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable { open = true }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PowIconTile(icon, tileTint)
        if (subtitle.isNullOrBlank()) {
            Text(
                label,
                color = YosraColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 22.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    label,
                    color = YosraColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 22.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    color = YosraColors.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        PowPill(latinDigits(selected.title), accent, chevron = true)
    }
    if (open) {
        PowChoiceSheet(
            title = sheetTitle,
            choices = choices,
            selectedId = selected.id,
            accent = accent,
            onSelect = { if (it != selected.id) onSelect(it) },
            onDismiss = { open = false },
        )
    }
}

/** MTU picker with Scan + manual entry inside the same bottom sheet. */
@Composable
internal fun PowMtuPickerRow(
    icon: ImageVector,
    label: String,
    sheetTitle: String,
    choices: List<PowMenuChoice>,
    selectedId: String,
    accent: Color,
    onSelect: (String) -> Unit,
    tileTint: Color = accent,
) {
    var open by remember { mutableStateOf(false) }
    val selected = choices.firstOrNull { it.id == selectedId }
        ?: PowMenuChoice(selectedId, homeLtr(selectedId), homeText("Custom value", "مقدار دلخواه"))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable { open = true }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PowIconTile(icon, tileTint)
        Text(
            label,
            color = YosraColors.TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 22.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        PowPill(latinDigits(selected.title), accent, chevron = true)
    }
    if (open) {
        PowMtuChoiceSheet(
            title = sheetTitle,
            choices = choices,
            selectedId = selectedId,
            accent = accent,
            onSelect = { id ->
                onSelect(id)
            },
            onDismiss = { open = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PowMtuChoiceSheet(
    title: String,
    choices: List<PowMenuChoice>,
    selectedId: String,
    accent: Color,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var tryingMtu by remember { mutableIntStateOf(0) }
    var scannedMtu by remember { mutableIntStateOf(MtuAutoScanner.lastScannedMtu(context)) }
    var customText by remember { mutableStateOf(if (selectedId == "0") "" else selectedId) }
    var customError by remember { mutableStateOf("") }
    val scannedLabelPrefix = homeText("Scanned MTU: ", "MTU اسکن‌شده: ")
    val customRangeError = homeText(
        "Enter a number between 1000 and 1500.",
        "عددی بین ۱۰۰۰ تا ۱۵۰۰ وارد کنید.",
    )

    fun closeAfterSelect(id: String) {
        onSelect(id)
        scope.launch { sheetState.hide() }.invokeOnCompletion {
            if (!sheetState.isVisible) onDismiss()
        }
    }

    /** Apply MTU and keep this sheet open (used by Scan). */
    fun applyKeepOpen(id: String) {
        onSelect(id)
        customText = if (id == "0") "" else id
        customError = ""
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PowSheetColor,
        contentColor = Color.White,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 4.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .background(Color.White.copy(alpha = 0.24f), CircleShape),
            )
        },
    ) {
        PowDirectional {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    title,
                    color = YosraColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
                choices.forEach { choice ->
                    val chosen = choice.id == selectedId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(PowShape)
                            .background(if (chosen) accent.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.03f))
                            .border(1.dp, if (chosen) accent.copy(alpha = 0.55f) else PowBorder, PowShape)
                            .clickable(enabled = !scanning) {
                                closeAfterSelect(choice.id)
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PowIconTile(
                            if (chosen) Icons.Outlined.CheckCircle else choice.icon ?: Icons.Outlined.RadioButtonUnchecked,
                            if (chosen) accent else YosraColors.TextSecondary,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                latinDigits(choice.title),
                                color = if (chosen) accent else YosraColors.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 22.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (choice.hint.isNotBlank()) {
                                Text(
                                    latinDigits(choice.hint),
                                    color = YosraColors.TextSecondary,
                                    fontSize = PowHintSize,
                                    lineHeight = PowHintLine,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(
                    color = YosraColors.Divider.copy(alpha = 0.45f),
                    thickness = 1.dp,
                    modifier = Modifier.padding(vertical = 4.dp),
                )

                Text(
                    homeText("Scan or type your own", "اسکن یا مقدار دلخواه"),
                    color = YosraColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                PowHint(
                    homeText(
                        "Recommended is usually 1280. Scan checks 1500 down to 1000 and picks the largest that fits.",
                        "معمولاً ۱۲۸۰ بهترینه. اسکن از ۱۵۰۰ تا ۱۰۰۰ را چک می‌کند و بزرگ‌ترین اندازهٔ مناسب را برمی‌دارد.",
                    ),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (scanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = accent,
                            strokeWidth = 2.dp,
                        )
                        Text(
                            if (tryingMtu > 0) {
                                homeText("Trying ", "در حال تست ") + homeLtr(tryingMtu.toString()) + "…"
                            } else {
                                homeText("Scanning…", "در حال اسکن…")
                            },
                            color = YosraColors.TextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        PowButton(
                            text = homeText("Scan", "اسکن"),
                            enabled = true,
                            accent = accent,
                            filled = true,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                scanning = true
                                customError = ""
                                scope.launch {
                                    val result = MtuAutoScanner.scan(context) { tryingMtu = it }
                                    scanning = false
                                    tryingMtu = 0
                                    scannedMtu = result.mtu
                                    applyKeepOpen(result.mtu.toString())
                                }
                            },
                        )
                    }
                }
                if (scannedMtu in MtuAutoScanner.MIN_SAVED..MtuAutoScanner.MAX_SAVED) {
                    Text(
                        latinDigits(scannedLabelPrefix + homeLtr(scannedMtu.toString())),
                        color = YosraColors.ConnectedGreen,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 22.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(PowShape)
                            .background(YosraColors.ConnectedGreen.copy(alpha = 0.10f))
                            .border(1.dp, YosraColors.ConnectedGreen.copy(alpha = 0.35f), PowShape)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }

                OutlinedTextField(
                    value = customText,
                    onValueChange = {
                        customText = it.filter { ch -> ch.isDigit() }.take(4)
                        customError = ""
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !scanning,
                    label = { Text(homeText("Custom MTU", "مقدار دلخواه")) },
                    placeholder = { Text(homeLtr("1000–1500")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accent,
                        cursorColor = accent,
                        focusedLabelColor = accent,
                    ),
                )
                if (customError.isNotBlank()) {
                    Text(
                        customError,
                        color = YosraColors.ErrorRed,
                        fontSize = PowHintSize,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                PowButton(
                    text = homeText("Apply custom", "اعمال مقدار دلخواه"),
                    enabled = !scanning && customText.isNotBlank(),
                    accent = accent,
                    filled = false,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val value = customText.toIntOrNull()
                        val clamped = value?.let(MtuAutoScanner::clampManual)
                        if (clamped == null) {
                            customError = customRangeError
                        } else {
                            customText = clamped.toString()
                            closeAfterSelect(clamped.toString())
                        }
                    },
                )
            }
        }
    }
}


/** Transfer-buffer picker: MTU-style bottom sheet, presets + manual KB entry. */
@Composable
internal fun PowBufferPickerRow(
    icon: ImageVector,
    label: String,
    sheetTitle: String,
    selectedKb: Int,
    accent: Color,
    onSelectKb: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val persian = LocalHomePersian.current
    fun title(kb: Int) = if (kb >= 1_024 && kb % 1_024 == 0) homeTextFor(persian, "${kb / 1_024} MB", "${kb / 1_024} مگابایت")
        else homeTextFor(persian, "$kb KB", "$kb کیلوبایت")
    val hints = mapOf(
        256 to homeText("Default. Lowest delay.", "پیش‌فرض. کمترین تأخیر."),
        512 to homeText("A little more room for distant exits.", "کمی فضای بیشتر برای خروجی دور."),
        1_024 to homeText("For far exits like the US.", "برای خروجی‌های دور مثل آمریکا."),
        2_048 to homeText("High speed, more delay.", "سرعت بالا، تأخیر بیشتر."),
        4_096 to homeText("Maximum preset; delay and memory grow.", "بیشترین نمونه؛ تأخیر و حافظه بیشتر می‌شود."),
    )
    val choices = PowEngineSettings.TUN_TCP_BUFFER_CHOICES_KB.map { kb ->
        PowMenuChoice(kb.toString(), title(kb), hints[kb] ?: "", icon = Icons.Outlined.Speed)
    }.let { list ->
        if (list.none { it.id == selectedKb.toString() }) {
            list + PowMenuChoice(selectedKb.toString(), title(selectedKb), homeText("Custom value", "مقدار دلخواه"), icon = Icons.Outlined.Edit)
        } else list
    }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .clickable { open = true }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PowIconTile(icon, accent)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = YosraColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                homeText("Bigger helps distant exits; too big adds delay. Applies next connection.", "بزرگ‌تر برای خروجی دور کمک می‌کند؛ خیلی بزرگ تأخیر می‌آورد. از اتصال بعدی اعمال می‌شود."),
                color = YosraColors.TextSecondary, fontSize = PowHintSize, lineHeight = PowHintLine, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        PowPill(latinDigits(title(selectedKb)), accent, chevron = true)
    }
    if (open) {
        PowBufferChoiceSheet(sheetTitle, choices, selectedKb, accent,
            onSelectKb = onSelectKb, onDismiss = { open = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PowBufferChoiceSheet(
    title: String,
    choices: List<PowMenuChoice>,
    selectedKb: Int,
    accent: Color,
    onSelectKb: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var customText by remember { mutableStateOf(selectedKb.toString()) }
    var customError by remember { mutableStateOf("") }
    val rangeError = homeText("Enter a number between 64 and 8192 KB.", "عددی بین ۶۴ تا ۸۱۹۲ کیلوبایت وارد کنید.")
    fun closeAfterSelect(kb: Int) {
        onSelectKb(kb)
        scope.launch { sheetState.hide() }.invokeOnCompletion { if (!sheetState.isVisible) onDismiss() }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PowSheetColor,
        contentColor = Color.White,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 4.dp).size(width = 38.dp, height = 4.dp)
                .background(Color.White.copy(alpha = 0.24f), CircleShape))
        },
    ) {
        PowDirectional {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(title, color = YosraColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
                choices.forEach { choice ->
                    val chosen = choice.id == selectedKb.toString()
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(PowShape)
                            .background(if (chosen) accent.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.03f))
                            .border(1.dp, if (chosen) accent.copy(alpha = 0.55f) else PowBorder, PowShape)
                            .clickable { closeAfterSelect(choice.id.toInt()) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PowIconTile(
                            if (chosen) Icons.Outlined.CheckCircle else choice.icon ?: Icons.Outlined.RadioButtonUnchecked,
                            if (chosen) accent else YosraColors.TextSecondary,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(latinDigits(choice.title), color = if (chosen) accent else YosraColors.TextPrimary,
                                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (choice.hint.isNotBlank()) {
                                Text(latinDigits(choice.hint), color = YosraColors.TextSecondary,
                                    fontSize = PowHintSize, lineHeight = PowHintLine, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                HorizontalDivider(color = YosraColors.Divider.copy(alpha = 0.45f), thickness = 1.dp,
                    modifier = Modifier.padding(vertical = 4.dp))
                Text(homeText("Or type your own (KB)", "یا مقدار دلخواه (کیلوبایت)"),
                    color = YosraColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp))
                PowHint(homeText(
                    "Default is 256 KB. Bigger helps distant, high-delay exits; too big adds delay and memory use.",
                    "پیش‌فرض ۲۵۶ کیلوبایت است. بزرگ‌تر برای خروجی دور و پرتأخیر کمک می‌کند؛ خیلی بزرگ تأخیر و مصرف حافظه را زیاد می‌کند.",
                ))
                OutlinedTextField(
                    value = customText,
                    onValueChange = { customText = it.filter { ch -> ch.isDigit() }.take(5); customError = "" },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(homeText("Custom buffer (KB)", "مقدار دلخواه (کیلوبایت)")) },
                    placeholder = { Text(homeLtr("64–8192")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accent, cursorColor = accent, focusedLabelColor = accent),
                )
                if (customError.isNotBlank()) {
                    Text(customError, color = YosraColors.ErrorRed, fontSize = PowHintSize,
                        modifier = Modifier.padding(horizontal = 4.dp))
                }
                PowButton(
                    text = homeText("Apply custom", "اعمال مقدار دلخواه"),
                    enabled = customText.isNotBlank(),
                    accent = accent, filled = false,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val value = customText.toIntOrNull()
                        if (value == null || value !in PowEngineSettings.TUN_TCP_BUFFER_MIN_KB..PowEngineSettings.TUN_TCP_BUFFER_MAX_KB) {
                            customError = rangeError
                        } else {
                            closeAfterSelect(value)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun PowChoiceRow(
    choice: PowMenuChoice,
    chosen: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(PowShape)
            .background(if (chosen) accent.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.03f))
            .border(1.dp, if (chosen) accent.copy(alpha = 0.55f) else PowBorder, PowShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PowIconTile(
            if (chosen) Icons.Outlined.CheckCircle else choice.icon ?: Icons.Outlined.RadioButtonUnchecked,
            if (chosen) accent else YosraColors.TextSecondary,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                latinDigits(choice.title),
                color = if (chosen) accent else YosraColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 22.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (choice.hint.isNotBlank()) {
                Text(
                    latinDigits(choice.hint),
                    color = YosraColors.TextSecondary,
                    fontSize = PowHintSize,
                    lineHeight = PowHintLine,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PowChoiceSheet(
    title: String,
    choices: List<PowMenuChoice>,
    selectedId: String,
    accent: Color,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun choose(choice: PowMenuChoice) {
        onSelect(choice.id)
        scope.launch { sheetState.hide() }.invokeOnCompletion {
            if (!sheetState.isVisible) onDismiss()
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PowSheetColor,
        contentColor = Color.White,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 4.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .background(Color.White.copy(alpha = 0.24f), CircleShape),
            )
        },
    ) {
        PowDirectional {
            if (choices.size > 20) {
                // Long lists (125 Xray countries) must not compose every row
                // up front: a plain scrolling Column froze and force-closed
                // the app. Only visible rows exist in a LazyColumn.
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 620.dp)
                        .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "title") {
                        Text(
                            title,
                            color = YosraColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                    }
                    items(choices, key = { it.id.ifEmpty { "auto" } }) { choice ->
                        PowChoiceRow(choice, choice.id == selectedId, accent) { choose(choice) }
                    }
                    if (footer != null) {
                        item(key = "footer") { footer() }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        title,
                        color = YosraColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                    choices.forEach { choice ->
                        PowChoiceRow(choice, choice.id == selectedId, accent) { choose(choice) }
                    }
                    footer?.invoke()
                }
            }
        }
    }
}

/** Collapsible row shared by the key and learned-path cards: icon, title, subtitle, badge, chevron. */
@Composable
internal fun PowExpandRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: AnnotatedString?,
    badge: String,
    badgeColor: Color,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .clickable(onClick = onToggle)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PowIconTile(icon, tint)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = YosraColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 22.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null && subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    color = YosraColors.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        PowPill(latinDigits(badge), badgeColor)
        Icon(
            if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = null,
            tint = YosraColors.TextSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun PowHint(text: String, color: Color = YosraColors.TextSecondary) {
    Text(
        latinDigits(text),
        color = color,
        fontSize = PowHintSize,
        lineHeight = PowHintLine,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun PowButton(
    text: String,
    enabled: Boolean,
    accent: Color,
    filled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Text(
        text,
        color = when {
            !enabled -> YosraColors.TextSecondary
            filled -> Color.White
            else -> accent
        },
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(PowShape)
            .background(
                when {
                    !enabled -> Color.White.copy(alpha = 0.06f)
                    filled -> accent
                    else -> accent.copy(alpha = 0.10f)
                },
            )
            .border(1.dp, if (filled || !enabled) Color.Transparent else accent.copy(alpha = 0.35f), PowShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 11.dp),
    )
}

@Composable
internal fun PowExpandBody(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        Column {
            HorizontalDivider(color = YosraColors.Divider.copy(alpha = 0.45f), thickness = 1.dp)
            content()
        }
    }
}

@Composable
private fun PowKeyCard(
    store: PowEngineStore,
    settings: PowEngineSettings,
    fetches: List<PowMenuChoice>,
    accent: Color,
) {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    val identity = remember(revision) {
        runCatching { PowIdentityStatus.read(context) }.getOrDefault(PowIdentityStatus.EMPTY)
    }
    var expanded by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var fetching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val fetchingLabel = homeText("Getting the key…", "در حال گرفتن کلید…")
    val busyLabel = homeText("Disconnect EoW first.", "اول اتصال خروجی روی وارپ را قطع کن.")
    val fetchedLabel = homeText("Key saved.", "کلید ذخیره شد.")
    val failedLabel = homeText("Key request failed.", "گرفتن کلید ناموفق بود.")
    val certAskingLabel = homeText("Getting a certificate…", "در حال گرفتن گواهی…")
    val certButtonLabel = homeText("New certificate", "گواهی جدید")
    val certSavedLabel = homeText("New certificate saved.", "گواهی جدید ذخیره شد.")
    val certFailedLabel = homeText("Certificate request failed.", "گرفتن گواهی ناموفق بود.")
    val successNotes = setOf(fetchingLabel, fetchedLabel, certAskingLabel, certSavedLabel)
    val status = when {
        identity.enrolled && identity.masqueCertificate -> homeText("Saved", "ذخیره شده")
        identity.enrolled -> homeText("WARP key only", "فقط کلید WARP")
        identity.present -> homeText("Incomplete", "ناقص")
        else -> homeText("Not saved yet", "هنوز گرفته نشده")
    }
    val statusColor = when {
        identity.enrolled && identity.masqueCertificate -> YosraColors.ConnectedGreen
        identity.enrolled || identity.present -> YosraColors.DisconnectingAmber
        else -> YosraColors.TextSecondary
    }
    val fetchTitle = (fetches.firstOrNull { it.id == settings.keyFetch } ?: fetches.first()).title
    PowCard {
        PowExpandRow(
            icon = Icons.Outlined.Key,
            tint = accent,
            title = homeText("Account key", "کلید حساب"),
            subtitle = latinDigits(homeText("Route: ", "روش گرفتن: ") + fetchTitle),
            badge = status,
            badgeColor = statusColor,
            expanded = expanded,
            onToggle = { expanded = !expanded },
        )
        PowExpandBody(expanded) {
            Column(
                modifier = Modifier.padding(PowPad),
                verticalArrangement = Arrangement.spacedBy(PowGap),
            ) {
                if (!identity.present) {
                    PowHint(
                        homeText(
                            "The first connect gets a key automatically. It lasts about a year.",
                            "در اولین اتصال، کلید خودکار گرفته می‌شود و حدود یک سال اعتبار دارد.",
                        ),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White.copy(alpha = 0.03f), PowShape)
                            .border(1.dp, PowBorder, PowShape)
                            .padding(horizontal = PowPad, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (identity.deviceId.isNotBlank()) {
                            PowMemoryLine(homeText("Device", "دستگاه"), shortId(identity.deviceId))
                        }
                        if (identity.ipv4.isNotBlank()) PowMemoryLine(homeLtr("IPv4"), identity.ipv4)
                        if (identity.ipv6.isNotBlank()) PowMemoryLine(homeLtr("IPv6"), identity.ipv6)
                        if (identity.endpoint.isNotBlank()) {
                            PowMemoryLine(homeText("Endpoint", "آدرس سرور"), identity.endpoint)
                        }
                        if (identity.organization.isNotBlank()) {
                            PowMemoryLine(homeText("Organization", "سازمان"), identity.organization)
                        }
                        PowMemoryLine(
                            homeText("MASQUE certificate", "گواهی MASQUE"),
                            if (identity.masqueCertificate) {
                                identity.issuedLabel().ifBlank { homeText("Yes", "دارد") }
                            } else {
                                homeText("Missing", "ندارد")
                            },
                        )
                        if (identity.peerPublicPrefix.isNotBlank()) {
                            PowMemoryLine(homeText("Peer", "کلید همتا"), identity.peerPublicPrefix)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PowButton(
                        text = if (fetching) fetchingLabel else homeText("Get key now", "گرفتن کلید"),
                        enabled = !fetching,
                        accent = accent,
                        filled = true,
                        modifier = Modifier.weight(1f),
                        onClick = fetchKey@{
                            if (PowNative.isRunning()) {
                                note = busyLabel
                                return@fetchKey
                            }
                            fetching = true
                            note = fetchingLabel
                            scope.launch {
                                val seen = mutableSetOf<String>()
                                fun flushKeyLog() {
                                    PowNative.lastLog().lineSequence().forEach { line ->
                                        if (line.startsWith("Key:") && seen.add(line)) {
                                            AppLogRepository.info(LogSource.POW, line.take(500))
                                        }
                                    }
                                }
                                val failure = withContext(Dispatchers.IO) {
                                    coroutineScope {
                                        val work = async {
                                            runCatching {
                                            PowNative.prepare(
                                                PowCoreConfig.keyRequestJson(context, settings, "masque"),
                                            )
                                            }.exceptionOrNull()
                                        }
                                        while (work.isActive) {
                                            flushKeyLog()
                                            delay(400)
                                        }
                                        flushKeyLog()
                                        work.await()
                                    }
                                }
                                flushKeyLog()
                                fetching = false
                                revision += 1
                                note = if (failure == null) {
                                    fetchedLabel
                                } else {
                                    PowNative.lastError().ifBlank { failure.message ?: failedLabel }
                                }
                            }
                        },
                    )
                    PowButton(
                        text = if (fetching) certAskingLabel else certButtonLabel,
                        enabled = !fetching,
                        accent = accent,
                        filled = false,
                        modifier = Modifier.weight(1f),
                        onClick = renewCert@{
                            if (PowNative.isRunning()) {
                                note = busyLabel
                                return@renewCert
                            }
                            fetching = true
                            note = certAskingLabel
                            scope.launch {
                                val seen = mutableSetOf<String>()
                                fun flushCertLog() {
                                    PowNative.lastLog().lineSequence().forEach { line ->
                                        if ((line.startsWith("Cert:") || line.startsWith("Key:")) && seen.add(line)) {
                                            AppLogRepository.info(LogSource.POW, line.take(500))
                                        }
                                    }
                                }
                                val failure = withContext(Dispatchers.IO) {
                                    coroutineScope {
                                        val work = async {
                                            runCatching {
                                                PowNative.prepare(PowCoreConfig.certRenewJson(context, settings))
                                            }.exceptionOrNull()
                                        }
                                        while (work.isActive) {
                                            flushCertLog()
                                            delay(400)
                                        }
                                        flushCertLog()
                                        work.await()
                                    }
                                }
                                flushCertLog()
                                fetching = false
                                revision += 1
                                note = if (failure == null) {
                                    certSavedLabel
                                } else {
                                    PowNative.lastError().ifBlank { failure.message ?: certFailedLabel }
                                }
                            }
                        },
                    )
                }
                PowHint(
                    homeText(
                        "Get key: fetches a key and builds its MASQUE certificate. New certificate: refreshes the certificate on the current key; reconnect once it says saved.",
                        "«گرفتن کلید» کلید و گواهی MASQUE را می‌سازد. «گواهی جدید» روی همین کلید گواهی تازه می‌گیرد؛ بعد از «ذخیره شد» دوباره وصل شو.",
                    ),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(PowShape)
                        .background(Color.White.copy(alpha = 0.03f))
                        .border(1.dp, PowBorder, PowShape),
                ) {
                    PowPickerRow(
                        icon = Icons.Outlined.Route,
                        label = homeText("Key request route", "روش گرفتن کلید"),
                        sheetTitle = homeText("Key request route", "روش گرفتن کلید"),
                        choices = fetches,
                        selectedId = settings.keyFetch,
                        accent = accent,
                        onSelect = { store.save(settings.copy(keyFetch = it)) },
                    )
                }
                val deletedNote = homeText("Deleted. The next connect gets a new key.", "حذف شد. اتصال بعدی کلید جدید می‌گیرد.")
                val missingNote = homeText("No key was saved.", "کلیدی ذخیره نشده بود.")
                if (note.isNotBlank()) {
                    val good = note in successNotes || note == deletedNote
                    Text(
                        latinDigits(note),
                        color = if (good) YosraColors.ConnectedGreen else YosraColors.DisconnectingAmber,
                        fontSize = 12.5.sp,
                        lineHeight = PowHintLine,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                (if (good) YosraColors.ConnectedGreen else YosraColors.DisconnectingAmber).copy(alpha = 0.08f),
                                PowShape,
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                Text(
                    homeText("Delete saved key", "حذف کلید ذخیره‌شده"),
                    color = YosraColors.ErrorRed.copy(alpha = 0.9f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(PowShape)
                        .clickable {
                            val removed = PowIdentityStatus.forget(context)
                            revision += 1
                            note = if (removed) deletedNote else missingNote
                        }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
        }
    }
}

private fun shortId(value: String): String =
    if (value.length <= 18) value else value.take(8) + "…" + value.takeLast(4)

private fun hasPersianLetters(value: String): Boolean = value.any { it in '\u0600'..'\u06FF' }

/** Technical values (IPs, ports, ids) always read left to right. */
private fun ltrValue(value: String): String = if (hasPersianLetters(value)) value else homeLtr(value)

private fun latinDigits(text: String): AnnotatedString = homeLatinDigits(text)

@Composable
private fun PowLearnedPathsCard(
    store: PowEngineStore,
    accent: Color,
) {
    var revision by remember { mutableIntStateOf(0) }
    val snapshot = remember(revision) {
        runCatching { store.learnedPaths() }.getOrElse { PowLearnedPathSnapshot.EMPTY }
    }
    var expanded by remember { mutableStateOf(false) }
    var forgotten by remember { mutableStateOf(false) }
    val rawSummary = snapshot.summary()
    val summary = if (rawSummary.isBlank()) {
        AnnotatedString(homeText("Nothing saved yet", "هنوز چیزی ذخیره نشده"))
    } else {
        latinDigits(ltrValue(rawSummary))
    }

    val badge = when {
        snapshot.isEmpty -> homeText("Empty", "خالی")
        snapshot.networks.isNotEmpty() -> homeText("${snapshot.networks.size} networks", "${snapshot.networks.size} شبکه")
        else -> homeText("Saved", "ذخیره شده")
    }
    PowCard {
        PowExpandRow(
            icon = Icons.Outlined.History,
            tint = accent,
            title = homeText("Learned routes", "مسیرهای یادگرفته‌شده"),
            subtitle = summary,
            badge = badge,
            badgeColor = if (snapshot.isEmpty) YosraColors.TextSecondary else accent,
            expanded = expanded,
            onToggle = { expanded = !expanded },
        )
        PowExpandBody(expanded) {
            Column(
                modifier = Modifier.padding(PowPad),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (snapshot.isEmpty) {
                    PowHint(
                        homeText(
                            "After a successful connect, the best route is saved here.",
                            "بعد از اولین اتصال موفق، بهترین مسیر اینجا ذخیره می‌شود.",
                        ),
                    )
                } else {
                    snapshot.globalOuter?.let { outer ->
                        PowMemoryLine(homeText("Outer layer", "لایه بیرونی"), PowCoreConfig.outerLabel(outer))
                    }
                    snapshot.networks.take(3).forEach { row ->
                        val outer = row.outer?.let(PowCoreConfig::outerLabel) ?: "—"
                        val rtt = row.rttMs?.let { " · ${it}ms" }.orEmpty()
                        PowMemoryLine(ltrValue(PowPathMemory.networkLabel(row.networkKey)), "$outer$rtt")
                    }
                    snapshot.masqueLastPeer?.let { peer ->
                        val hop = when (snapshot.globalOuter) {
                            "wireguard" -> "WireGuard"
                            "gool" -> "WoW"
                            else -> "MASQUE"
                        }
                        PowMemoryLine(homeLtr(hop), peer)
                    }
                    snapshot.wowLastPeer?.let { PowMemoryLine(homeLtr("WoW"), it) }
                    if (snapshot.masqueCachedGateways.isNotEmpty()) {
                        val extra = snapshot.masqueCachedGateways.size - 2
                        val value = buildString {
                            append(snapshot.masqueCachedGateways.take(2).joinToString(" · "))
                            if (extra > 0) append(" +$extra")
                        }
                        PowMemoryLine(homeText("Cached", "آدرس‌های کش‌شده"), value)
                    }
                    Text(
                        homeText("Forget routes", "پاک کردن مسیرها"),
                        color = accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .clip(PowShape)
                            .clickable {
                                store.forgetLearnedPaths()
                                revision += 1
                                forgotten = true
                            }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                }
                if (forgotten && snapshot.isEmpty) {
                    Text(
                        homeText("Cleared.", "پاک شد."),
                        color = YosraColors.ConnectedGreen,
                        fontSize = PowHintSize,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PowMemoryLine(title: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = YosraColors.TextSecondary,
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            latinDigits(ltrValue(value)),
            color = YosraColors.TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun PowCatalogRow(accent: Color, exitMode: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val psiphonState by PowServerCatalog.state.collectAsStateWithLifecycle()
    val riseupState by RiseupDirectory.updateState.collectAsStateWithLifecycle()
    val gateState by GateDirectory.updateState.collectAsStateWithLifecycle()
    val state = when (exitMode) {
        PowEngineSettings.EXIT_RISEUP -> riseupState
        PowEngineSettings.EXIT_VPNGATE -> gateState
        else -> psiphonState
    }
    LaunchedEffect(context, exitMode) {
        when (exitMode) {
            PowEngineSettings.EXIT_RISEUP -> RiseupDirectory.loadReceipt(context)
            PowEngineSettings.EXIT_VPNGATE -> GateDirectory.loadReceipt(context)
            else -> PowServerCatalog.loadReceipt(context)
        }
    }
    var details by remember { mutableStateOf(false) }
    val locale = if (LocalHomePersian.current) java.util.Locale("fa", "IR") else java.util.Locale.ENGLISH
    val numbers = remember(locale) { java.text.NumberFormat.getIntegerInstance(locale) }
    val stats = state.stats
    val step = state.step
    val subtitle = when {
        step == CatalogStep.DOWNLOAD -> state.percent?.let {
            homeText("Downloading · $it%", "در حال دریافت · ${numbers.format(it)}٪")
        } ?: homeText("Downloading…", "در حال دریافت…")
        step == CatalogStep.VERIFY -> homeText("Checking the list…", "در حال بررسی فهرست…")
        step == CatalogStep.SAVE -> homeText("Saving…", "در حال ذخیره…")
        state.error == CatalogStep.DOWNLOAD -> homeText("Download failed. Tap refresh to retry.", "دریافت نشد. دوباره نوسازی کنید.")
        state.error == CatalogStep.VERIFY -> homeText("Check failed. Previous list kept.", "فهرست تأیید نشد. فهرست قبلی حفظ شد.")
        state.error == CatalogStep.SAVE -> homeText("Couldn’t save. Previous list kept.", "ذخیره نشد. فهرست قبلی حفظ شد.")
        stats != null && stats.added == 0 -> homeText("${stats.valid} servers in your list", "${numbers.format(stats.valid)} سرور در فهرست شما")
        stats != null -> homeText("${stats.valid} servers · ${stats.added} new", "${numbers.format(stats.valid)} سرور · ${numbers.format(stats.added)} تازه")
        else -> homeText("Bundled list", "فهرست اولیهٔ برنامه")
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = PowPad)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clip(PowTileShape)
                    .clickable(enabled = stats != null && step == null, role = Role.Button,
                        onClickLabel = homeText("Toggle details", "نمایش یا بستن جزئیات")) { details = !details }
                    .heightIn(min = 56.dp).padding(top = 5.dp, bottom = 5.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(PowGap),
            ) {
                PowIconTile(Icons.Outlined.Hub, accent)
                Column(Modifier.weight(1f, fill = false)) {
                    Text(
                        when (exitMode) {
                            PowEngineSettings.EXIT_RISEUP -> homeText("Riseup servers", "سرورهای Riseup")
                            PowEngineSettings.EXIT_VPNGATE -> homeText("VPN Gate servers", "سرورهای VPN Gate")
                            else -> homeText("Psiphon servers", "سرورهای سایفون")
                        },
                        color = YosraColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 22.sp,
                    )
                    Text(subtitle, color = YosraColors.TextSecondary, fontSize = 13.sp, lineHeight = 19.sp)
                }
                if (stats != null && step == null) Icon(if (details) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    null, Modifier.size(16.dp), tint = YosraColors.TextSecondary)
            }
            val actionTint = if (step == null) accent else YosraColors.TextSecondary
            Box(
                Modifier.heightIn(min = 48.dp).clip(CircleShape)
                    .clickable(enabled = step == null, role = Role.Button,
                        onClickLabel = homeText("Update server list", "به‌روزرسانی فهرست سرورها")) {
                        when (exitMode) {
                            PowEngineSettings.EXIT_RISEUP -> scope.launch { RiseupDirectory.refreshCountries(context) }
                            PowEngineSettings.EXIT_VPNGATE -> scope.launch { GateDirectory.refreshCountries(context) }
                            else -> PowServerCatalog.refresh(context)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.background(actionTint.copy(alpha = 0.12f), CircleShape)
                        .border(1.dp, actionTint.copy(alpha = 0.26f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Outlined.Refresh, null, Modifier.size(15.dp), tint = actionTint)
                    Text(homeText("Refresh", "نوسازی"), color = actionTint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (step != null) {
            val percent = state.percent
            val track = accent.copy(alpha = 0.15f)
            if (percent == null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = accent, trackColor = track)
            else LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth(), color = accent, trackColor = track)
        }
        AnimatedVisibility(details && stats != null && step == null) {
            stats?.let {
                val date = remember(it.time, locale) {
                    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT, locale).format(java.util.Date(it.time))
                }
                Text(homeText("Last updated $date\nReceived: ${it.received} · Duplicates: ${it.duplicates}",
                    "آخرین به‌روزرسانی: $date\nدریافت‌شده: ${numbers.format(it.received)} · تکراری: ${numbers.format(it.duplicates)}"),
                    Modifier.fillMaxWidth().padding(start = 32.dp + PowGap, bottom = 8.dp)
                        .background(accent.copy(alpha = 0.055f), PowTileShape)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    color = YosraColors.TextSecondary, fontSize = 12.sp, lineHeight = 19.sp)
            }
        }
    }
}
