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
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ContentCut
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
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.NetworkCheck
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
import com.yosra.vpn.engine.pow.OfficialAetherCore
import com.yosra.vpn.engine.pow.PowCoreConfig
import com.yosra.vpn.engine.pow.PowEngineSettings
import com.yosra.vpn.engine.pow.PowEngineStore
import com.yosra.vpn.engine.pow.PowLearnedPathSnapshot
import com.yosra.vpn.engine.pow.PowPathMemory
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
            PowCoreConfig.CHOICE_GOOL,
            homeText("Gool (foreign WARP exit)", "گول (خروجی خارجی WARP)"),
            homeText(
                "Foreign WARP exit through a second tunnel inside MASQUE (H3 first, H2 fallback). Slower than WARP alone; it is the exit, so no Psiphon or handshake exit stacks on it.",
                "خروجی خارجی WARP با تونل دوم داخل MASQUE (H3 اول، H2 جایگزین). از WARP تنها کندتر است؛ خودش خروجی است و سایفون یا خروجی هندشیک روی آن سوار نمی‌شود.",
            ), icon = Icons.Outlined.Public,
        ),
    )
    val goolCountries = listOf(
        PowMenuChoice(
            PowEngineSettings.GOOL_AUTO,
            homeText("Auto country", "کشور خودکار"),
            homeText(
                "Exit in the Netherlands, Britain, Finland or the US, whichever answers.",
                "خروجی در هلند، انگلیس، فنلاند یا آمریکا؛ هرکدام جواب داد.",
            ), icon = Icons.Outlined.Public,
        ),
        PowMenuChoice(
            "nl", homeText("Netherlands", "هلند"),
            homeText("Strict: refused if the exit is not Dutch.", "سخت‌گیرانه: اگر خروجی هلند نباشد رد می‌شود."),
            icon = Icons.Outlined.Route,
        ),
        PowMenuChoice(
            "gb", homeText("Britain", "انگلیس"),
            homeText("Strict: refused if the exit is not British.", "سخت‌گیرانه: اگر خروجی انگلیس نباشد رد می‌شود."),
            icon = Icons.Outlined.Route,
        ),
        PowMenuChoice(
            "fi", homeText("Finland", "فنلاند"),
            homeText("Strict: refused if the exit is not Finnish.", "سخت‌گیرانه: اگر خروجی فنلاند نباشد رد می‌شود."),
            icon = Icons.Outlined.Route,
        ),
        PowMenuChoice(
            "us", homeText("United States", "آمریکا"),
            homeText("Strict: refused if the exit is not American.", "سخت‌گیرانه: اگر خروجی آمریکا نباشد رد می‌شود."),
            icon = Icons.Outlined.Route,
        ),
    )
    val scans = listOf(
        PowMenuChoice(
            PowCoreConfig.SCAN_TURBO,
            homeText("Fast", "سریع"),
            homeText("Default. First healthy gateway, quickest connect; TLS and speed are verified in the app.", "پیش‌فرض. اولین گیت‌وی سالم و سریع‌ترین اتصال؛ تأیید TLS و سنجش سرعت داخل خود برنامه انجام می‌شود."), icon = Icons.Outlined.Bolt,
        ),
        PowMenuChoice(
            PowCoreConfig.SCAN_BALANCED,
            homeText("Balanced", "متعادل"),
            homeText("Bigger pool in every ranking mode: scan stops after 10 accepted or 45s.", "در همهٔ حالت‌های رتبه‌بندی مخزن بزرگ‌تر: اسکن بعد از ۱۰ قبول‌شده یا ۴۵ ثانیه متوقف می‌شود."), icon = Icons.Outlined.Speed,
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
                "Default. Traffic goes through WARP (MASQUE), then exits via Psiphon.",
                "پیش‌فرض. ترافیک از WARP (MASQUE) وارد Psiphon می‌شود.",
            ), icon = Icons.AutoMirrored.Outlined.AltRoute,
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
    // Setting conflicts (Heydar 25 Dec): incompatible rows are
    // disabled with a same-language reason instead of silently
    // doing nothing. Psiphon-only never starts the WARP carrier,
    // so carrier/scan rows cannot take effect there.
    val psiphonOnly = settings.exitMode == PowEngineSettings.EXIT_PSIPHON
    val usesCleanH2 = settings.carrierChoice in setOf(
        PowCoreConfig.CHOICE_AUTO,
        PowCoreConfig.CHOICE_MASQUE_H2,
    )

    PowDirectional {
        Column(verticalArrangement = Arrangement.spacedBy(PowGap)) {
            if (OfficialAetherCore.sdkAvailabilityError(android.os.Build.VERSION.SDK_INT) != null) {
                Text(
                    homeText(
                        "EoW needs Android 10 or newer; Xray and Tor remain available on this device.",
                        "خروجی روی وارپ (EoW) به اندروید ۱۰ یا بالاتر نیاز دارد؛ روی این گوشی Xray و Tor در دسترس‌اند.",
                    ),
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
                    enabled = !psiphonOnly,
                    sheetTitle = homeText("Carrier type", "نوع حامل"),
                    choices = carriers,
                    selectedId = settings.carrierChoice,
                    unlistedTitle = homeText("Saved choice", "انتخاب ذخیره‌شده"),
                    accent = accent,
                    onSelect = {
                        // Gool IS the foreign WARP exit: choosing it
                        // settles the exit to WARP-only in the same
                        // action (stated in its hint), never silently
                        // later at connect time.
                        store.save(
                            if (it == PowCoreConfig.CHOICE_GOOL) {
                                settings.copy(
                                    carrierChoice = it,
                                    exitMode = PowEngineSettings.EXIT_WARP,
                                )
                            } else {
                                settings.copy(carrierChoice = it)
                            },
                        )
                    },
                )
                if (settings.carrierChoice == PowCoreConfig.CHOICE_GOOL) {
                    PowRowDivider()
                    PowPickerRow(
                        icon = Icons.Outlined.Public,
                        label = homeText("Gool exit country", "کشور خروجی گول"),
                        sheetTitle = homeText("Gool exit country", "کشور خروجی گول"),
                        subtitle = homeText(
                            "A chosen country is strict; never exits elsewhere silently",
                            "کشور انتخابی سخت‌گیرانه است؛ بی‌صدا از کشور دیگری خارج نمی‌شود",
                        ),
                        choices = goolCountries,
                        selectedId = settings.goolExitMode,
                        accent = accent,
                        onSelect = { store.save(settings.copy(goolExitMode = it)) },
                    )
                }
                PowRowDivider()
                PowPickerRow(
                    icon = Icons.Outlined.Radar,
                    label = homeText("Search mode", "حالت جستجو"),
                    enabled = !psiphonOnly,
                    sheetTitle = homeText("Search mode", "حالت جستجو"),
                    choices = scans,
                    selectedId = settings.scanMode,
                    accent = accent,
                    onSelect = { store.save(settings.copy(scanMode = it)) },
                )
                PowRowDivider()
                PowPickerRow(
                    icon = Icons.Outlined.Public,
                    label = homeText("Exit", "خروجی"),
                    sheetTitle = homeText("Exit", "خروجی"),
                    // Gool carrier is the exit itself: only WARP-only
                    // is offered while it is chosen (change the carrier
                    // first for a Psiphon exit), never silently flipped.
                    choices = if (settings.carrierChoice == PowCoreConfig.CHOICE_GOOL) {
                        exits.filter { it.id == PowEngineSettings.EXIT_WARP }
                    } else {
                        exits
                    },
                    selectedId = settings.exitMode,
                    accent = accent,
                    onSelect = { store.save(settings.copy(exitMode = it)) },
                )
                if (settings.exitMode != PowEngineSettings.EXIT_WARP) {
                    PowRowDivider()
                    PowCatalogRow(accent)
                    val nameLocale = if (persian) Locale("fa") else Locale.ENGLISH
                    val providerName = homeText("Psiphon", "سایفون")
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
            PowAdvancedCard(store = store, settings = settings, scans = scans, accent = accent)
        }
    }
}

/** «تنظیمات پیشرفته»: collapsible card with the HTTP/2 speed and tunnel options. */
@Composable
private fun PowAdvancedCard(
    store: PowEngineStore,
    settings: PowEngineSettings,
    scans: List<PowMenuChoice>,
    accent: Color,
) {
    var expanded by remember { mutableStateOf(false) }
    val psiphonOnly = settings.exitMode == PowEngineSettings.EXIT_PSIPHON
    val warpOnly = settings.exitMode == PowEngineSettings.EXIT_WARP
    val carrierH3 = settings.carrierChoice == PowCoreConfig.CHOICE_MASQUE_H3
    val carrierH2 = settings.carrierChoice == PowCoreConfig.CHOICE_MASQUE_H2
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
                PowBufferPickerRow(
                    icon = Icons.Outlined.Speed,
                    label = homeText("Transfer buffer", "بافر انتقال"),
                    sheetTitle = homeText("Transfer buffer", "بافر انتقال"),
                    selectedKb = settings.tunTcpBufferKb,
                    accent = accent,
                    onSelectKb = { store.save(settings.copy(tunTcpBufferKb = it)) },
                )
                PowRowDivider()
                PowPickerRow(
                    icon = Icons.Outlined.NetworkCheck,
                    label = homeText("Gateway speed ranking", "رتبه‌بندی سرعت گیت‌وی"),
                    enabled = !psiphonOnly,
                    sheetTitle = homeText("Gateway speed ranking", "رتبه‌بندی سرعت گیت‌وی"),
                    subtitle = homeText(
                        "Fast connects first and searches after; Best speed checks before connecting",
                        "سریع اول وصل می‌شود و بعد می‌گردد؛ بهترین سرعت اول می‌سنجد و بعد وصل می‌شود",
                    ),
                    choices = listOf(
                        PowMenuChoice(
                            PowEngineSettings.GATEWAY_SPEED_FAST,
                            homeText("Fast", "سریع"),
                            homeText(
                                "Default ranking. Connects right away after TLS verification, without a speed check. Then, in the background, it measures the current gateway and searches (balanced pool scan stopping at 10 accepted or 45s, at most 3 candidates measured, live gateway excluded) for a clearly faster carrier and switches once; it stops itself if the live tunnel struggles. The search shares your connection; the switch briefly reconnects. Not with the handshake helper.",
                                "رتبه‌بندی پیش‌فرض. بعد از تأیید هندشیک TLS، بدون سنجش سرعت فوراً وصل می‌شود. بعد در پس‌زمینه سرعت گیت‌وی فعلی را می‌سنجد و دنبال حامل سریع‌تر می‌گردد (اسکن متعادل با توقف بعد از ۱۰ قبول‌شده یا ۴۵ ثانیه، حداکثر ۳ کاندیدا، بدون گیت‌وی فعلی) و یک بار سویچ می‌کند؛ اگر تونل زنده به مشکل بخورد جستجو خودش متوقف می‌شود. جستجو از همان اتصال استفاده می‌کند و سویچ یک اتصال کوتاه دوباره دارد. با خروجی هندشیک کار نمی‌کند.",
                            ),
                            icon = Icons.Outlined.Bolt,
                        ),
                        PowMenuChoice(
                            PowEngineSettings.GATEWAY_SPEED_BEST,
                            homeText("Best speed", "بهترین سرعت"),
                            homeText(
                                "Scans once in your chosen search mode (turbo by default; balanced builds a bigger pool, stopping after 10 accepted or 45s; thorough checks all), then TLS handshake verified and speed checked before connecting, only on that scan's accepted gateways (pool members in order until one passes, up to 10; distinct gateways first, a previously rejected gateway is rechecked only after distinct candidates, it may answer now). Test download up to 8 MB per check.",
                                "یک بار با حالت جستجوی انتخابی خودت اسکن می‌کند (پیش‌فرض سریع؛ متعادل مخزن بزرگ‌تر می‌سازد و بعد از ۱۰ قبول‌شده یا ۴۵ ثانیه متوقف می‌شود؛ دقیق همه را می‌گردد)، بعد تأیید هندشیک TLS و سنجش سرعت و رد شدن از حداقل، تازه بعد اتصال و سایفون؛ سرعت فقط روی قبول‌شده‌های همان اسکن سنجیده می‌شود (اعضای مخزن به ترتیب تا رد شدن یکی از حداقل، حداکثر ۱۰ تا؛ اول گیت‌وی‌های متفاوت، گیت‌وی قبلاً ردشده فقط بعد از کاندیداهای متفاوت دوباره بررسی می‌شود، شاید این بار جواب بدهد). هر سنجش تا 8 MB دانلود آزمایشی.",
                            ),
                            icon = Icons.Outlined.NetworkCheck,
                        ),
                        PowMenuChoice(
                            PowEngineSettings.GATEWAY_SPEED_OFF,
                            homeText("Off", "خاموش"),
                            homeText(
                                "No speed check and no background search; first TLS-verified gateway is used.",
                                "بدون سنجش سرعت و بدون جستجوی پس‌زمینه؛ اولین گیت‌وی تأییدشده با TLS استفاده می‌شود.",
                            ),
                            icon = Icons.Outlined.Block,
                        ),
                    ),
                    selectedId = settings.gatewaySpeedRankingMode,
                    accent = accent,
                    onSelect = { store.save(settings.copy(gatewaySpeedRankingMode = it)) },
                )
                if (settings.gatewaySpeedRankingMode != PowEngineSettings.GATEWAY_SPEED_OFF) {
                    PowRowDivider()
                    PowPickerRow(
                        icon = Icons.Outlined.Speed,
                        label = homeText("Minimum gateway speed", "حداقل سرعت گیت‌وی"),
                    enabled = !psiphonOnly,
                        sheetTitle = homeText("Minimum gateway speed", "حداقل سرعت گیت‌وی"),
                        subtitle = homeText(
                            "Slower than this counts as a slow gateway",
                            "کمتر از این یعنی گیت‌وی کند است",
                        ),
                        choices = listOf(600, 1_200, 2_000, 3_000).map { kbps ->
                            PowMenuChoice(
                                kbps.toString(),
                                homeLtr(String.format(Locale.US, "%.1f MB/s", kbps / 1000.0)),
                                icon = Icons.Outlined.Speed,
                            )
                        },
                        selectedId = settings.gatewaySpeedMinKbps.toString(),
                        accent = accent,
                        unlistedTitle = homeLtr(
                            String.format(Locale.US, "%.1f MB/s", settings.gatewaySpeedMinKbps / 1000.0),
                        ),
                        onSelect = {
                            store.save(
                                settings.copy(
                                    gatewaySpeedMinKbps = it.toIntOrNull()
                                        ?: PowEngineSettings.GATEWAY_SPEED_MIN_DEFAULT_KBPS,
                                ),
                            )
                        },
                    )
                }
                PowRowDivider()
                PowPickerRow(
                    icon = Icons.Outlined.Radar,
                    label = homeText("STUN opener", "بازکنندهٔ STUN"),
                    enabled = !psiphonOnly && !carrierH2,
                    sheetTitle = homeText("STUN opener (MASQUE HTTP/3)", "بازکنندهٔ STUN روی MASQUE HTTP/3"),
                    subtitle = homeText(
                        "Opens the UDP path before connecting; affects HTTP/3 attempts only",
                        "قبل از اتصال مسیر UDP را باز می‌کند؛ فقط روی HTTP/3 اثر دارد",
                    ),
                    choices = listOf(
                        PowMenuChoice(
                            PowEngineSettings.OPENER_AUTO,
                            homeText("Auto", "خودکار"),
                            homeText(
                                "Fallback ladder: pure STUN first, then core auto, then off; steps show which connected.",
                                "نردبان جایگزین: اول STUN خالص، بعد خودکار هسته، بعد خاموش؛ استپ نشان می‌دهد کدام وصل شد.",
                            ),
                            icon = Icons.Outlined.Radar,
                        ),
                        PowMenuChoice(
                            PowEngineSettings.OPENER_STUN,
                            homeText("Always STUN (default)", "همیشه STUN (پیش‌فرض)"),
                            homeText(
                                "Only a STUN request opens the path, like a call starting.",
                                "فقط درخواست STUN مسیر را باز می‌کند، مثل شروع یک تماس.",
                            ),
                            icon = Icons.Outlined.Bolt,
                        ),
                        PowMenuChoice(
                            PowEngineSettings.OPENER_QUIC_V2,
                            homeText("QUIC v2 only (no STUN)", "فقط QUIC v2 (بدون STUN)"),
                            homeText(
                                "No STUN; only a QUIC v2 packet opens the path.",
                                "بدون STUN؛ فقط بستهٔ QUIC v2 مسیر را باز می‌کند.",
                            ),
                            icon = Icons.Outlined.Shield,
                        ),
                        PowMenuChoice(
                            PowEngineSettings.OPENER_OFF,
                            homeText("Off", "خاموش"),
                            homeText(
                                "Nothing opens the path before the handshake.",
                                "قبل از اتصال هیچ بسته‌ای مسیر را باز نمی‌کند.",
                            ),
                            icon = Icons.Outlined.Block,
                        ),
                    ),
                    selectedId = settings.masqueOpenerMode,
                    accent = accent,
                    onSelect = { store.save(settings.copy(masqueOpenerMode = it)) },
                )
                PowRowDivider()
                PowPickerRow(
                    icon = Icons.Outlined.NetworkCheck,
                    label = homeText("Weak network mode", "حالت شبکهٔ ضعیف"),
                    enabled = !psiphonOnly,
                    sheetTitle = homeText("Weak network mode", "حالت شبکهٔ ضعیف"),
                    subtitle = homeText(
                        "Gentle on mobile data: fewer standby tunnels, no background scan storm, longer timeouts",
                        "روی نت سیم‌کارت ملایم‌تر: تونل آماده کمتر، بدون اسکن پس‌زمینهٔ سنگین، مهلت‌های طولانی‌تر",
                    ),
                    choices = listOf(
                        PowMenuChoice(
                            PowEngineSettings.WEAK_LINK_AUTO,
                            homeText("Auto (default)", "خودکار (پیش‌فرض)"),
                            homeText(
                                "On for mobile data or a weak link; WiFi keeps full speed behaviour.",
                                "روی نت سیم‌کارت یا لینک ضعیف روشن می‌شود؛ وای‌فای همان رفتار سریع قبلی را دارد.",
                            ),
                            icon = Icons.Outlined.NetworkCheck,
                        ),
                        PowMenuChoice(
                            PowEngineSettings.WEAK_LINK_ON,
                            homeText("Always on", "همیشه روشن"),
                            icon = Icons.Outlined.Bolt,
                        ),
                        PowMenuChoice(
                            PowEngineSettings.WEAK_LINK_OFF,
                            homeText("Off", "خاموش"),
                            icon = Icons.Outlined.Block,
                        ),
                    ),
                    selectedId = settings.weakLinkMode,
                    accent = accent,
                    onSelect = { store.save(settings.copy(weakLinkMode = it)) },
                )
                // Handshake exit moves a QUIC connection: MASQUE
                // HTTP/3 + WARP-only only. Shown disabled with the
                // reason on gool/Auto/HTTP/2/Psiphon exit instead of
                // hidden or silently inactive (Heydar 25 Dec).
                run {
                    PowRowDivider()
                    PowPickerRow(
                        icon = Icons.Outlined.Explore,
                        label = homeText("Foreign exit via handshake", "خروجی خارجی با هندشیک"),
                        enabled = carrierH3 && warpOnly,
                        sheetTitle = homeText("Foreign exit via handshake", "خروجی خارجی با هندشیک"),
                        subtitle = homeText(
                            "WARP-only and MASQUE HTTP/3 carrier only; slower start, then direct at full speed. Inactive with a Psiphon exit.",
                            "فقط WARP تنها و حامل MASQUE HTTP/3؛ شروع کندتر، بعد مستقیم با سرعت کامل. با خروجی سایفون غیرفعال است.",
                        ),
                        choices = listOf(
                            PowMenuChoice(
                                PowEngineSettings.HANDSHAKE_OFF,
                                homeText("Off", "خاموش"),
                                homeText(
                                    "Plain WARP; exit country is wherever WARP lands.",
                                    "WARP ساده؛ کشور خروجی همان جایی است که WARP فرود می‌آید.",
                                ),
                                icon = Icons.Outlined.Block,
                            ),
                            PowMenuChoice(
                                "de",
                                homeText("Germany", "آلمان"),
                                homeText(
                                    "Handshake in Germany; exit stays Germany, traffic then direct.",
                                    "هندشیک در آلمان؛ خروجی آلمان می‌ماند و ترافیک بعدش مستقیم است.",
                                ),
                                icon = Icons.Outlined.Route,
                            ),
                            PowMenuChoice(
                                "nl",
                                homeText("Netherlands", "هلند"),
                                homeText(
                                    "Handshake in Netherlands; exit stays Netherlands, traffic then direct.",
                                    "هندشیک در هلند؛ خروجی هلند می‌ماند و ترافیک بعدش مستقیم است.",
                                ),
                                icon = Icons.Outlined.Route,
                            ),
                            PowMenuChoice(
                                "fr",
                                homeText("France", "فرانسه"),
                                homeText(
                                    "Handshake in France; exit stays France, traffic then direct.",
                                    "هندشیک در فرانسه؛ خروجی فرانسه می‌ماند و ترافیک بعدش مستقیم است.",
                                ),
                                icon = Icons.Outlined.Route,
                            ),
                            PowMenuChoice(
                                "gb",
                                homeText("Britain", "انگلیس"),
                                homeText(
                                    "Handshake in Britain; exit stays Britain, traffic then direct.",
                                    "هندشیک در انگلیس؛ خروجی انگلیس می‌ماند و ترافیک بعدش مستقیم است.",
                                ),
                                icon = Icons.Outlined.Route,
                            ),
                            PowMenuChoice(
                                "us",
                                homeText("United States", "آمریکا"),
                                homeText(
                                    "Handshake in United States; exit stays United States, traffic then direct.",
                                    "هندشیک در آمریکا؛ خروجی آمریکا می‌ماند و ترافیک بعدش مستقیم است.",
                                ),
                                icon = Icons.Outlined.Route,
                            ),
                            PowMenuChoice(
                                "ca",
                                homeText("Canada", "کانادا"),
                                homeText(
                                    "Handshake in Canada; exit stays Canada, traffic then direct.",
                                    "هندشیک در کانادا؛ خروجی کانادا می‌ماند و ترافیک بعدش مستقیم است.",
                                ),
                                icon = Icons.Outlined.Route,
                            ),
                            PowMenuChoice(
                                "se",
                                homeText("Sweden", "سوئد"),
                                homeText(
                                    "Handshake in Sweden; exit stays Sweden, traffic then direct.",
                                    "هندشیک در سوئد؛ خروجی سوئد می‌ماند و ترافیک بعدش مستقیم است.",
                                ),
                                icon = Icons.Outlined.Route,
                            ),
                        ),
                        selectedId = settings.handshakeExitMode,
                        accent = accent,
                        onSelect = { store.save(settings.copy(handshakeExitMode = it)) },
                    )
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
                enabled = !warpOnly,
                sheetTitle = homeText("Psiphon connection strategy", "روش اتصال سایفون"),
                subtitle = homeText("Choose how the inner tunnel connects. Applies next connection.", "روش برقراری تونل داخلی سایفون را انتخاب کنید. از اتصال بعدی اعمال می‌شود."),
                choices = listOf(
                    PowMenuChoice("auto", homeText("Auto", "خودکار"), homeText("Fast method F first behind WARP, slower methods only if it fails.", "پشت WARP اول روش سریع F، روش‌های کند فقط اگر F وصل نشد."), Icons.Outlined.Radar),
                    PowMenuChoice("A", homeText("Method A", "روش A"), homeText("Slower (Fronted Meek via CDN), but harder to block.", "کندتر (Fronted Meek از CDN)، ولی سخت‌تر مسدود می‌شود."), Icons.Outlined.Public),
                    PowMenuChoice("F", homeText("Method F", "روش F"), homeText("Fastest behind WARP (TLS-OSSH/OSSH/SSH).", "سریع‌ترین پشت WARP (TLS-OSSH/OSSH/SSH)."), Icons.Outlined.Route),
                    PowMenuChoice("U", homeLtr("Unfronted Meek"), homeText("Slower (Meek direct), harder to block.", "کندتر (Meek مستقیم)، سخت‌تر مسدود می‌شود."), Icons.Outlined.Hub),
                    PowMenuChoice("S", homeLtr("Shadowsocks"), homeText("Medium speed, Shadowsocks-OSSH only.", "سرعت متوسط، فقط Shadowsocks-OSSH."), Icons.Outlined.Shield),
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
            PowPickerRow(
                icon = Icons.Outlined.Shield,
                label = homeText("HTTP/2 obfuscation", "مبهم‌سازی HTTP/2"),
                enabled = !carrierH3 && !psiphonOnly,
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
                enabled = !carrierH3 && !psiphonOnly,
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
                enabled = !carrierH3 && !psiphonOnly,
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
                    enabled = !psiphonOnly,
                subtitle = homeText("If it won't connect, try IPv6", "اگه وصل نشدی، IPv6 رو امتحان کن"),
                sheetTitle = homeText("IP address type", "نوع آدرس IP"),
                choices = ipVersions,
                selectedId = settings.masqueIpVersion,
                accent = accent,
                onSelect = { store.save(settings.copy(masqueIpVersion = it)) },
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
                enabled = !warpOnly,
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
    enabled: Boolean = true,
    guardReconnect: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<Boolean?>(null) }
    pending?.let { v ->
        ReconnectConfirmDialog(
            changeLabel = title,
            connectOnly = false,
            onConfirm = {
                pending = null
                onCheckedChange(v)
                scope.launch { restartConnectionAfterChange(context) }
            },
            onDismiss = { pending = null },
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { v ->
                    if (guardReconnect && connectionLive()) pending = v
                    else onCheckedChange(v)
                },
            )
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
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = accent,
                checkedThumbColor = Color.White,
            ),
        )
    }
}

/** Country row that opens the default full-screen Psiphon country UI. */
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
    enabled: Boolean = true,
    guardReconnect: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<String?>(null) }
    pending?.let { id ->
        ReconnectConfirmDialog(
            changeLabel = label,
            connectOnly = false,
            onConfirm = {
                pending = null
                onSelect(id)
                scope.launch { restartConnectionAfterChange(context) }
            },
            onDismiss = { pending = null },
        )
    }
    val selected = choices.firstOrNull { it.id == selectedId }
        ?: unlistedTitle?.let { PowMenuChoice(selectedId, it) }
        ?: choices.first()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled) { open = true }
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
            onSelect = {
                if (it != selected.id) {
                    if (guardReconnect && connectionLive()) pending = it
                    else onSelect(it)
                }
            },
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<String?>(null) }
    pending?.let { id ->
        ReconnectConfirmDialog(
            changeLabel = label,
            connectOnly = false,
            onConfirm = {
                pending = null
                onSelect(id)
                scope.launch { restartConnectionAfterChange(context) }
            },
            onDismiss = { pending = null },
        )
    }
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
                if (id != selectedId && connectionLive()) pending = id
                else onSelect(id)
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
                        PowMemoryLine(homeLtr("MASQUE"), peer)
                    }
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

/** Psiphon server-list row: bundled list, refresh with progress. */
@Composable
private fun PowCatalogRow(accent: Color) {
    val context = LocalContext.current
    val state by PowServerCatalog.state.collectAsStateWithLifecycle()
    LaunchedEffect(context) {
        PowServerCatalog.loadReceipt(context)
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
                        homeText("Psiphon servers", "سرورهای سایفون"),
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
                        PowServerCatalog.refresh(context)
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
