package com.yosra.vpn.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.AltRoute
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yosra.vpn.auto.AutoConfigStore
import com.yosra.vpn.auto.AutoCountryCatalog
import com.yosra.vpn.auto.PatternihaFetcher
import com.yosra.vpn.auto.PatternihaList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.yosra.vpn.engine.pow.PowEngineStore
import com.yosra.vpn.engine.personal.PersonalEngineStore
import com.yosra.vpn.profiles.OpenVpnConfParser
import com.yosra.vpn.profiles.ProfileStore
import com.yosra.vpn.profiles.ProxyProtocol
import com.yosra.vpn.settings.AdvancedSettingsData
import com.yosra.vpn.settings.AdvancedSettingsStore
import com.yosra.vpn.ui.theme.YosraColors

/**
 * Engine 1 (Xray) settings: only the knobs the config builder and VPN service really read.
 * Built-in server identity, edges and internal TUN plumbing stay stored but are not shown.
 */
@Composable
internal fun XraySettingsScreen(onBack: () -> Unit) {
    val accent = YosraColors.DisconnectedBlue
    ToolPageScaffold(
        accent = accent,
        verticalSpacing = PowGap,
        header = {
            PowCompactHeader(
                accent = accent,
                onBack = onBack,
                title = homeText("Xray", "Xray"),
                subtitle = homeText("Engine 1 settings", "تنظیمات موتور ۱"),
                icon = Icons.Outlined.Tune,
            )
        },
    ) {
        item { XraySettingsPanel() }
    }
}

@Composable
private fun XraySettingsPanel() {
    val context = LocalContext.current
    val store = remember(context) { AdvancedSettingsStore(context) }
    val s by store.state.collectAsStateWithLifecycle()
    val powStore = remember(context) { PowEngineStore.get(context) }
    val autoStore = remember(context) { AutoConfigStore(context) }
    var selectedCountry by remember { mutableStateOf(autoStore.selectedCountry()) }
    // Bundled rows first; real counts parse every cached feed off the UI thread.
    var countryCounts by remember {
        mutableStateOf<List<AutoCountryCatalog.CountryCount>>(emptyList())
    }
    LaunchedEffect(autoStore) {
        countryCounts = withContext(Dispatchers.IO) { autoStore.bundledCountryCounts() }
        countryCounts = withContext(Dispatchers.IO) { autoStore.countryCounts() }
    }
    var refreshingCountries by remember { mutableStateOf(false) }
    var countryRefreshResult by remember { mutableStateOf<String?>(null) }
    val countryScope = rememberCoroutineScope()
    val persian = LocalHomePersian.current
    val powSettings by powStore.settings.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { store.snapshot() }
    val accent = YosraColors.DisconnectedBlue
    var resetDialog by remember { mutableStateOf(false) }
    var wgPasteVisible by remember { mutableStateOf(false) }
    var wgPasteText by remember { mutableStateOf("") }
    var wgResult by remember { mutableStateOf<String?>(null) }
    val personalStore = remember(context) { PersonalEngineStore(context) }
    var personalSettings by remember { mutableStateOf(personalStore.snapshot()) }
    var ovpnPasteVisible by remember { mutableStateOf(false) }
    var ovpnPasteText by remember { mutableStateOf("") }
    var ovpnPendingText by remember { mutableStateOf<String?>(null) }
    var ovpnUsername by remember { mutableStateOf("") }
    var ovpnPassword by remember { mutableStateOf("") }
    val profileStore = remember(context) { ProfileStore(context) }
    fun importWireGuard(text: String) {
        if (!text.contains("[Interface]", ignoreCase = true) || !text.contains("[Peer]", ignoreCase = true)) {
            wgResult = homeTextFor(persian, "This is not a WireGuard .conf file (no [Interface]/[Peer]).", "این فایل کانفیگ WireGuard نیست (بخش [Interface]/[Peer] ندارد).")
            return
        }
        val result = profileStore.importText(text)
        wgResult = if (result.importedCount > 0) {
            val newest = result.library.customProfiles.first()
            profileStore.select(newest.id)
            homeTextFor(persian, "Imported and selected: ${newest.name}", "وارد و انتخاب شد: ${newest.name}")
        } else {
            homeTextFor(persian, "Import failed: ${result.errors.firstOrNull().orEmpty()}", "وارد نشد: ${result.errors.firstOrNull().orEmpty()}")
        }
    }
    fun importOpenVpn(text: String, username: String = "", password: String = "") {
        val lower = text.lowercase()
        if (!lower.contains("remote ") && !lower.contains("<ca>") && !lower.contains("dev tun")) {
            wgResult = homeTextFor(persian, "This is not an OpenVPN .ovpn file.", "این فایل کانفیگ OpenVPN نیست.")
            return
        }
        if (OpenVpnConfParser.needsCredentials(text) && username.isBlank()) {
            ovpnPendingText = text
            return
        }
        val result = profileStore.importText(text, ovpnUsername = username, ovpnPassword = password)
        wgResult = if (result.importedCount > 0) {
            val newest = result.library.customProfiles.first()
            profileStore.select(newest.id)
            homeTextFor(persian, "Imported and selected: ${newest.name}", "وارد و انتخاب شد: ${newest.name}")
        } else {
            homeTextFor(persian, "Import failed: ${result.errors.firstOrNull().orEmpty()}", "وارد نشد: ${result.errors.firstOrNull().orEmpty()}")
        }
    }
    val ovpnFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            }.onSuccess { importOpenVpn(it) }
                .onFailure { wgResult = homeTextFor(persian, "Could not read the file.", "فایل خوانده نشد.") }
        }
    }
    val wgFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            }.onSuccess { importWireGuard(it) }
                .onFailure { wgResult = homeTextFor(persian, "Could not read the file.", "فایل خوانده نشد.") }
        }
    }
    var flowVisible by remember { mutableStateOf(false) }
    fun save(block: (AdvancedSettingsData) -> AdvancedSettingsData) { store.update(block) }

    val onLabel = homeText("on", "روشن")
    val offLabel = homeText("off", "خاموش")
    val onOff = { on: Boolean -> if (on) onLabel else offLabel }
    val mtus = listOf(
        PowMenuChoice("1280", homeLtr("1280"), homeText("Safest, works everywhere.", "مطمئن‌ترین؛ همه‌جا کار می‌کنه.")),
        PowMenuChoice("1350", homeLtr("1350"), homeText("A little faster.", "یه کم سریع‌تر.")),
        PowMenuChoice("1400", homeLtr("1400"), homeText("Faster; may fail on some lines.", "سریع‌تر؛ روی بعضی خط‌ها مشکل داره.")),
        PowMenuChoice("1500", homeLtr("1500"), homeText("Wi-Fi only.", "فقط برای وای‌فای.")),
    ).let { list -> if (list.none { it.id == s.tunMtu.toString() }) list + PowMenuChoice(s.tunMtu.toString(), homeLtr(s.tunMtu.toString()), homeText("Custom value", "مقدار دلخواه")) else list }
    val dohChoices = buildList {
        add(PowMenuChoice("https://cloudflare-dns.com/dns-query", homeText("Cloudflare", "Cloudflare"), homeText("Fast and reliable.", "سریع و مطمئن.")))
        add(PowMenuChoice("https://dns.google/dns-query", homeText("Google", "Google"), homeText("Fast and reliable.", "سریع و مطمئن.")))
        add(PowMenuChoice("https://dns.quad9.net/dns-query", homeText("Quad9", "Quad9"), homeText("Blocks known bad sites.", "سایت‌های خطرناک رو می‌بنده.")))
        add(PowMenuChoice("https://dns.adguard-dns.com/dns-query", homeText("AdGuard", "AdGuard"), homeText("Blocks ads too.", "تبلیغ‌ها رو هم می‌بنده.")))
        if (none { it.id == s.dnsResolverUrl }) add(PowMenuChoice(s.dnsResolverUrl, homeText("Custom", "دلخواه"), homeLtr(s.dnsResolverUrl)))
    }
    val strategies = listOf(
        PowMenuChoice("UseIPv4", homeLtr("UseIPv4"), homeText("IPv4 only. Best for Iran.", "فقط IPv4؛ برای ایران بهترینه.")),
        PowMenuChoice("UseIP", homeLtr("UseIP"), homeText("IPv4 and IPv6.", "هم IPv4 هم IPv6.")),
        PowMenuChoice("AsIs", homeLtr("AsIs"), homeText("Let the server decide.", "سرور خودش تصمیم بگیره.")),
    )
    val dohTitle = dohChoices.firstOrNull { it.id == s.dnsResolverUrl }?.title.orEmpty()
    val speedOn = listOfNotNull(
"Fast Open".takeIf { s.tcpFastOpen },
        homeText("big buffer", "بافر بزرگ").takeIf { s.bigBuffers },
        "Mux".takeIf { s.muxEnabled },
    )
    // 125 country rows: build once per counts/selection/language change,
    // not on every recomposition of this settings screen.
    val countryChoices = remember(countryCounts, selectedCountry, persian) {
        buildList {
            add(
                PowMenuChoice(
                    "",
                    homeTextFor(persian, "Automatic (best anywhere)", "خودکار (بهترین از همه‌جا)"),
                    homeTextFor(persian, "Fastest working config, any country.", "سریع‌ترین کانفیگ سالم، هر کشوری."),
                ),
            )
            val fa = java.util.Locale("fa")
            countryCounts.forEach { row ->
                val name = java.util.Locale("", row.code).getDisplayCountry(fa)
                val detail = when {
                    row.verified > 0 && row.provisional > 0 -> homeTextFor(
                        persian,
                        "${row.verified} country-verified · ${row.provisional} label-only",
                        "${row.verified} کشور تأییدشده · ${row.provisional} برچسب اولیه",
                    )
                    row.verified > 0 -> homeTextFor(
                        persian,
                        "${row.verified} country-verified configs",
                        "${row.verified} کانفیگ با کشور تأییدشده",
                    )
                    else -> homeTextFor(
                        persian,
                        "${row.provisional} label-only configs",
                        "${row.provisional} کانفیگ با برچسب اولیه",
                    )
                }
                add(PowMenuChoice(row.code, "$name (${row.code})", detail))
            }
            if (selectedCountry.isNotBlank() && countryCounts.none { it.code == selectedCountry }) {
                add(
                    PowMenuChoice(
                        selectedCountry,
                        selectedCountry,
                        homeTextFor(persian, "No config yet", "هنوز کانفیگی ندارد"),
                    ),
                )
            }
        }
    }

    PowDirectional {
        Column(verticalArrangement = Arrangement.spacedBy(PowGap)) {
            XrayLiveFlowButton(accent = accent, onClick = { flowVisible = true })
            XrayLiveFlowDialog(visible = flowVisible, onDismissRequest = { flowVisible = false })

            XraySection(
                icon = Icons.Outlined.Speed,
                title = homeText("Speed", "سرعت"),
                summary = (if (speedOn.isEmpty()) homeText("All off", "همه خاموش") else speedOn.joinToString("، ")) + " · MTU ${s.tunMtu}",
                accent = accent,
            ) {
PowSwitchRow(
                    icon = Icons.Outlined.Bolt,
                    title = homeText("TCP Fast Open", "TCP Fast Open"),
                    subtitle = homeText("Sites open a little sooner.", "سایت‌ها یه کم زودتر باز می‌شن."),
                    checked = s.tcpFastOpen,
                    accent = accent,
                    onCheckedChange = { v -> save { it.copy(tcpFastOpen = v) } },
                )
                PowRowDivider()
                PowSwitchRow(
                    icon = Icons.Outlined.SettingsEthernet,
                    title = homeText("Larger buffers", "بافر بزرگ‌تر"),
                    subtitle = homeText("Videos play more smoothly.", "ویدیوها روون‌تر پخش می‌شن."),
                    checked = s.bigBuffers,
                    accent = accent,
                    onCheckedChange = { v -> save { it.copy(bigBuffers = v) } },
                )
                PowRowDivider()
                PowSwitchRow(
                    icon = Icons.Outlined.Timer,
                    title = homeText("Warm up on screen on", "آماده‌سازی با روشن شدن صفحه"),
                    subtitle = homeText("When you unlock, the connection is ready to answer faster.", "با روشن شدن گوشی، اتصال آماده می‌شه تا سریع‌تر جواب بده."),
                    checked = s.prewarm,
                    accent = accent,
                    onCheckedChange = { v -> save { it.copy(prewarm = v) } },
                )
                PowRowDivider()
                PowSwitchRow(
                    icon = Icons.Outlined.Hub,
                    title = homeText("Mux", "Mux"),
                    subtitle = homeText("Sends several connections together; sometimes faster. Not for ECH.", "چند اتصال رو با هم می‌فرسته؛ گاهی سرعت رو بیشتر می‌کنه. روی ECH اثری نداره."),
                    checked = s.muxEnabled,
                    accent = accent,
                    onCheckedChange = { v -> save { it.copy(muxEnabled = v) } },
                )
                if (s.muxEnabled) {
                    Column(modifier = Modifier.padding(horizontal = PowPad, vertical = 6.dp)) {
                        XrayIntField(homeText("Connections per Mux", "تعداد اتصال در Mux"), s.muxConcurrency, 1..1024, Modifier.fillMaxWidth()) { v -> save { it.copy(muxConcurrency = v) } }
                    }
                }
                PowRowDivider()
                PowPickerRow(
                    icon = Icons.Outlined.Lan,
                    label = homeText("MTU", "MTU"),
                    sheetTitle = homeText("Packet size (MTU)", "اندازه‌ی بسته (MTU)"),
                    choices = mtus,
                    selectedId = s.tunMtu.toString(),
                    accent = accent,
                    onSelect = { id -> id.toIntOrNull()?.let { v -> save { it.copy(tunMtu = v) } } },
                )
                Column(modifier = Modifier.padding(start = PowPad, end = PowPad, bottom = 8.dp)) {
                    PowHint(homeText("Packet size; lower it if some sites don't open.", "اندازه‌ی بسته‌ها؛ اگه بعضی سایت‌ها باز نمی‌شن کمش کن."))
                }
            }

            XraySection(
                icon = Icons.Outlined.Dns,
                title = homeText("DNS", "DNS"),
                summary = dohTitle + if (s.dnsServeStale) homeText(" · smart cache", " · کش هوشمند") else "",
                accent = accent,
            ) {
                PowPickerRow(
                    icon = Icons.Outlined.Dns,
                    label = homeText("DNS server", "سرور DNS"),
                    sheetTitle = homeText("Finds the address of each site", "آدرس هر سایت رو پیدا می‌کنه"),
                    choices = dohChoices,
                    selectedId = s.dnsResolverUrl,
                    accent = accent,
                    onSelect = { id -> save { it.copy(dnsResolverUrl = id) } },
                )
                PowRowDivider()
                PowSwitchRow(
                    icon = Icons.Outlined.Speed,
                    title = homeText("Smart DNS cache", "کش هوشمند DNS"),
                    subtitle = homeText("Sites you visited before open instantly.", "سایت‌هایی که قبلاً رفتی فوری باز می‌شن."),
                    checked = s.dnsServeStale,
                    accent = accent,
                    onCheckedChange = { v -> save { it.copy(dnsServeStale = v) } },
                )
                PowRowDivider()
                PowSwitchRow(
                    icon = Icons.Outlined.Bolt,
                    title = homeText("IPv4 only", "فقط IPv4"),
                    subtitle = homeText("Avoids slow IPv6 attempts; best left on.", "جلوی کندی‌های IPv6 رو می‌گیره؛ بهتره روشن بمونه."),
                    checked = s.ipv4Only,
                    accent = accent,
                    onCheckedChange = { v -> save { it.copy(ipv4Only = v) } },
                )
                PowRowDivider()
                PowPickerRow(
                    icon = Icons.Outlined.Public,
                    label = homeText("Server address lookup", "پیدا کردن آدرس سرور"),
                    sheetTitle = homeText("If unsure, keep UseIPv4", "اگه مطمئن نیستی، UseIPv4 بمونه"),
                    choices = strategies,
                    selectedId = s.domainStrategy,
                    accent = accent,
                    onSelect = { id -> save { it.copy(domainStrategy = id) } },
                )
            }

            XraySection(
                icon = Icons.Outlined.Timer,
                title = homeText("Stability", "پایداری"),
                summary = homeText("Keep-alive every ${s.keepAliveIntervalSeconds} s", "زنده نگه‌داشتن اتصال هر ${s.keepAliveIntervalSeconds} ثانیه"),
                accent = accent,
            ) {
                Column(modifier = Modifier.padding(horizontal = PowPad, vertical = 8.dp)) {
                    PowHint(homeText("Keeps the connection alive so it doesn't drop. Lower = fewer drops, a bit more battery.", "اتصال رو زنده نگه می‌داره تا وسط کار قطع نشه؛ عدد کمتر یعنی قطعی کمتر ولی کمی باتری بیشتر."))
                    Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        XrayIntField(homeText("First check (s)", "اولین بررسی (ثانیه)"), s.keepAliveIdleSeconds, 1..7200, Modifier.weight(1f)) { v -> save { it.copy(keepAliveIdleSeconds = v) } }
                        XrayIntField(homeText("Then every (s)", "بعد هر (ثانیه)"), s.keepAliveIntervalSeconds, 1..600, Modifier.weight(1f)) { v -> save { it.copy(keepAliveIntervalSeconds = v) } }
                    }
                }
            }


            XraySection(
                icon = Icons.Outlined.Public,
                title = homeText("Config exit country", "کشور خروجی کانفیگ‌ها"),
                summary = if (selectedCountry.isBlank())
                    homeText("Automatic · ${countryCounts.size} countries", "خودکار · ${countryCounts.size} کشور")
                else homeText("Only $selectedCountry", "فقط $selectedCountry"),
                accent = accent,
            ) {
                PowPickerRow(
                    icon = Icons.Outlined.Public,
                    label = homeText("Exit country", "کشور خروجی"),
                    sheetTitle = homeText("Country from config label, verified after scan", "کشور از اسم کانفیگ، تأییدشده بعد از اسکن"),
                    choices = countryChoices,
                    selectedId = selectedCountry,
                    accent = accent,
                    onSelect = { id -> selectedCountry = id; autoStore.setSelectedCountry(id) },
                )
                Column(modifier = Modifier.padding(start = PowPad, end = PowPad, bottom = 8.dp)) {
                    PowHint(homeText(
                        "The country list ships inside the app; after connecting, configs are tested one by one in the background and the real exit country replaces the label guess. A chosen country never falls back to another country.",
                        "لیست کشورها داخل خود اپ است؛ بعد از اتصال، کانفیگ‌ها در پس‌زمینه یکی‌یکی تست می‌شوند و کشور واقعی خروجی جای حدس اولیه را می‌گیرد. کشور انتخابی هیچ‌وقت به کشور دیگری برنمی‌گردد.",
                    ))
                    PowButton(
                        text = if (refreshingCountries) homeText("Updating countries…", "در حال به‌روزرسانی کشورها…")
                        else homeText("Update countries", "به‌روزرسانی کشورها"),
                        enabled = !refreshingCountries,
                        accent = accent,
                        filled = false,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    ) {
                        refreshingCountries = true
                        countryRefreshResult = null
                        countryScope.launch {
                            val result = runCatching {
                                withContext(Dispatchers.IO) {
                                    val fetcher = PatternihaFetcher(autoStore, null)
                                    val texts = listOfNotNull(fetcher.load(force = true)) + fetcher.loadExtra(force = true)
                                    val uris = texts.flatMap { PatternihaList.parse(it.text) }.map { it.uri }.distinct()
                                    check(uris.isNotEmpty()) { "no configs" }
                                    autoStore.reconcileCountryCatalog(uris)
                                }
                            }
                            countryCounts = withContext(Dispatchers.IO) { autoStore.countryCounts() }
                            countryRefreshResult = result.fold(
                                onSuccess = { r -> homeTextFor(persian,
                                    "Updated · ${countryCounts.size} countries · ${r.newUris.size} new servers queued for testing",
                                    "به‌روز شد · ${countryCounts.size} کشور · ${r.newUris.size} سرور جدید وارد صف تست شد",
                                ) },
                                onFailure = { homeTextFor(persian, "Update failed; keeping the current list.", "به‌روزرسانی نشد؛ لیست فعلی می‌ماند.") },
                            )
                            refreshingCountries = false
                        }
                    }
                    countryRefreshResult?.let { PowHint(it) }
                }
            }

            XraySection(
                icon = Icons.AutoMirrored.Outlined.AltRoute,
                title = homeText("Chained exit", "خروجی زنجیره‌ای"),
                summary = if (powSettings.chainExitBehindWarp) homeText("On · behind WARP", "روشن · پشت WARP") else homeText("Off", "خاموش"),
                accent = accent,
            ) {
                PowSwitchRow(
                    icon = Icons.AutoMirrored.Outlined.AltRoute,
                    title = homeText("Chained exit behind WARP", "خروجی زنجیره‌ای پشت WARP"),
                    subtitle = homeText(
                        "Xray Auto only: WARP comes up first and the exit config dials through it, so the carrier sees only WARP. Slower to connect. Applies next connection.",
                        "فقط Xray خودکار: اول WARP بالا می‌آید و کانفیگ خروجی از داخل آن وصل می‌شود تا اپراتور فقط WARP را ببیند. اتصال کندتر می‌شود. از اتصال بعدی.",
                    ),
                    checked = powSettings.chainExitBehindWarp,
                    accent = accent,
                    onCheckedChange = { v -> powStore.save(powStore.snapshot().copy(chainExitBehindWarp = v)) },
                )
            }


            XraySection(
                icon = Icons.Outlined.FileOpen,
                title = homeText("Personal WireGuard / OpenVPN", "کانفیگ شخصی WireGuard و OpenVPN"),
                summary = if (personalSettings.amneziaJunkEnabled) homeText("AmneziaWG obfuscation ON", "مبهم‌سازی AmneziaWG روشن است") else homeText("AmneziaWG obfuscation OFF", "مبهم‌سازی AmneziaWG خاموش است"),
                accent = accent,
            ) {
                Column(modifier = Modifier.padding(horizontal = PowPad, vertical = 8.dp)) {
                    PowHint(homeText(
                        "Import your own WireGuard .conf file. It becomes a personal server in the config list; the private key stays only on this phone.",
                        "فایل ‎.conf‎ وایرگارد خودت رو وارد کن؛ مثل یک سرور شخصی توی فهرست کانفیگ‌ها می‌شینه و کلید خصوصی فقط روی همین گوشی می‌مونه.",
                    ))
                    Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PowButton(
                            text = homeText("Choose .conf file", "انتخاب فایل ‎.conf‎"),
                            enabled = true, accent = accent, filled = true, modifier = Modifier.weight(1f),
                        ) { wgFilePicker.launch(arrayOf("*/*")) }
                        PowButton(
                            text = homeText("Paste text", "چسباندن متن"),
                            enabled = true, accent = accent, filled = false, modifier = Modifier.weight(1f),
                        ) { wgPasteText = ""; wgPasteVisible = true }
                    }
                    wgResult?.let { PowHint(it) }
                }
                PowSwitchRow(
                    icon = Icons.Outlined.Bolt,
                    title = homeText("AmneziaWG obfuscation", "مبهم‌سازی AmneziaWG"),
                    subtitle = homeText(
                        "ON by default — this is how Amnezia is activated: turn this switch on, then connect your WireGuard profile. Junk packets before the handshake let a plain config connect through the AmneziaWG engine on filtered networks. AmneziaWG configs always use their own parameters.",
                        "به‌صورت پیش‌فرض روشن است — فعال کردن Amnezia همین است: این کلید را روشن کن و بعد پروفایل WireGuard را وصل کن. بسته‌های اضافی قبل از هندشیک می‌گذارند کانفیگ ساده روی شبکهٔ فیلترشده با موتور AmneziaWG وصل شود. کانفیگ‌های AmneziaWG همیشه پارامترهای خودشان را دارند.",
                    ),
                    checked = personalSettings.amneziaJunkEnabled,
                    accent = accent,
                    onCheckedChange = { v ->
                        personalSettings = personalSettings.copy(amneziaJunkEnabled = v)
                        personalStore.save(personalSettings)
                    },
                )
                Column(modifier = Modifier.padding(horizontal = PowPad, vertical = 4.dp)) {
                    PowHint(
                        if (personalSettings.amneziaJunkEnabled) homeText(
                            "AmneziaWG is ON (Jc=${personalSettings.junkCount} Jmin=${personalSettings.junkMinSize} Jmax=${personalSettings.junkMaxSize}). Connecting a WireGuard profile uses it automatically.",
                            "AmneziaWG روشن است (Jc=${personalSettings.junkCount} Jmin=${personalSettings.junkMinSize} Jmax=${personalSettings.junkMaxSize}). اتصال پروفایل WireGuard خودکار از آن استفاده می‌کند.",
                        ) else homeText(
                            "AmneziaWG is OFF. Plain WireGuard may be dropped on filtered networks.",
                            "AmneziaWG خاموش است. وایرگارد ساده روی شبکهٔ فیلترشده ممکن است قطع شود.",
                        ),
                    )
                }
                if (personalSettings.amneziaJunkEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = PowPad, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        XrayIntField("Jc", personalSettings.junkCount, 1..128, Modifier.weight(1f)) { v ->
                            personalSettings = personalSettings.copy(junkCount = v)
                            personalStore.save(personalSettings)
                        }
                        XrayIntField("Jmin", personalSettings.junkMinSize, 1..1280, Modifier.weight(1f)) { v ->
                            personalSettings = personalSettings.copy(junkMinSize = v)
                            personalStore.save(personalSettings)
                        }
                        XrayIntField("Jmax", personalSettings.junkMaxSize, 1..1280, Modifier.weight(1f)) { v ->
                            personalSettings = personalSettings.copy(junkMaxSize = v)
                            personalStore.save(personalSettings)
                        }
                    }
                }
                Column(modifier = Modifier.padding(horizontal = PowPad, vertical = 8.dp)) {
                    PowHint(homeText(
                        "Import your own OpenVPN .ovpn file (TCP 443 or UDP, e.g. Proton free). Username and password stay only on this phone.",
                        "فایل ‎.ovpn‎ خودت رو وارد کن (TCP 443 یا UDP، مثل پروتون رایگان). نام کاربری و رمز فقط روی همین گوشی می‌مانند.",
                    ))
                    Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PowButton(
                            text = homeText("Choose .ovpn file", "انتخاب فایل ‎.ovpn‎"),
                            enabled = true, accent = accent, filled = true, modifier = Modifier.weight(1f),
                        ) { ovpnFilePicker.launch(arrayOf("*/*")) }
                        PowButton(
                            text = homeText("Paste text", "چسباندن متن"),
                            enabled = true, accent = accent, filled = false, modifier = Modifier.weight(1f),
                        ) { ovpnPasteText = ""; ovpnPasteVisible = true }
                    }
                }
            }

            XraySection(
                icon = Icons.Outlined.BugReport,
                title = homeText("Troubleshooting", "عیب‌یابی"),
                summary = homeText("Changes apply on the next connect", "تغییرات از اتصال بعدی اعمال می‌شن"),
                accent = accent,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { resetDialog = true }
                        .padding(horizontal = PowPad, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(PowGap),
                ) {
                    PowIconTile(Icons.Outlined.RestartAlt, YosraColors.ErrorRed)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(homeText("Restore defaults", "بازگشت به پیش‌فرض"), color = YosraColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(homeText("Every Xray setting goes back to the start.", "همه‌ی تنظیمات Xray برمی‌گرده به حالت اول."), color = YosraColors.TextSecondary, fontSize = 11.5.sp, maxLines = 2)
                    }
                }
            }
        }
    }
    if (wgPasteVisible) {
        AlertDialog(
            onDismissRequest = { wgPasteVisible = false },
            title = { Text(homeText("Paste WireGuard config", "متن کانفیگ WireGuard رو بچسبون")) },
            text = {
                OutlinedTextField(
                    value = wgPasteText,
                    onValueChange = { wgPasteText = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 6,
                    maxLines = 12,
                    placeholder = { Text("[Interface]\nPrivateKey = ...") },
                )
            },
            confirmButton = {
                TextButton({
                    importWireGuard(wgPasteText)
                    wgPasteText = ""
                    wgPasteVisible = false
                }) { Text(homeText("Import", "وارد کن")) }
            },
            dismissButton = { TextButton({ wgPasteVisible = false }) { Text(homeText("Cancel", "انصراف")) } },
        )
    }
    if (ovpnPasteVisible) {
        AlertDialog(
            onDismissRequest = { ovpnPasteVisible = false },
            title = { Text(homeText("Paste OpenVPN config", "متن کانفیگ OpenVPN رو بچسبون")) },
            text = {
                OutlinedTextField(
                    value = ovpnPasteText,
                    onValueChange = { ovpnPasteText = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 6,
                    maxLines = 12,
                    placeholder = { Text("client\nremote ...") },
                )
            },
            confirmButton = {
                TextButton({
                    importOpenVpn(ovpnPasteText)
                    ovpnPasteText = ""
                    ovpnPasteVisible = false
                }) { Text(homeText("Import", "وارد کن")) }
            },
            dismissButton = { TextButton({ ovpnPasteVisible = false }) { Text(homeText("Cancel", "انصراف")) } },
        )
    }
    if (ovpnPendingText != null) {
        AlertDialog(
            onDismissRequest = { ovpnPendingText = null },
            title = { Text(homeText("OpenVPN sign-in", "ورود OpenVPN")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(homeText(
                        "For Proton: use the OpenVPN username and password from your account downloads page — they are different from your account login. Stored only on this phone.",
                        "برای پروتون: نام کاربری و رمز OpenVPN رو از صفحهٔ دانلود حسابت بردار — با رمز ورود به حساب فرق دارن. فقط روی همین گوشی ذخیره می‌شن.",
                    ))
                    OutlinedTextField(
                        value = ovpnUsername,
                        onValueChange = { ovpnUsername = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(homeText("Username", "نام کاربری")) },
                    )
                    OutlinedTextField(
                        value = ovpnPassword,
                        onValueChange = { ovpnPassword = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(homeText("Password", "رمز")) },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                TextButton({
                    val pending = ovpnPendingText.orEmpty()
                    ovpnPendingText = null
                    importOpenVpn(pending, ovpnUsername.trim(), ovpnPassword)
                    ovpnPassword = ""
                }) { Text(homeText("Import", "وارد کن")) }
            },
            dismissButton = { TextButton({ ovpnPendingText = null }) { Text(homeText("Cancel", "انصراف")) } },
        )
    }
    if (resetDialog) {
        AlertDialog(
            onDismissRequest = { resetDialog = false },
            title = { Text(homeText("Restore defaults?", "بازگشت به پیش‌فرض؟")) },
            text = { Text(homeText("Every Xray setting goes back to the tested defaults.", "همه تنظیمات Xray به مقادیر تست‌شده برمی‌گردند.")) },
            confirmButton = { TextButton({ store.resetDefaults(); resetDialog = false }) { Text(homeText("Restore", "بازگردانی"), color = YosraColors.ErrorRed) } },
            dismissButton = { TextButton({ resetDialog = false }) { Text(homeText("Cancel", "انصراف")) } },
        )
    }
}
@Composable
private fun XraySection(
    icon: ImageVector,
    title: String,
    summary: String,
    accent: Color,
    initiallyExpanded: Boolean = false,
    content: @Composable () -> Unit,
) {
    var expanded by androidx.compose.runtime.saveable.rememberSaveable(title) { mutableStateOf(initiallyExpanded) }
    val chevron by animateFloatAsState(if (expanded) 180f else 0f, tween(260), label = "xraySectionChevron")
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
                .heightIn(min = 56.dp)
                .clickable { expanded = !expanded }
                .padding(horizontal = PowPad, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PowGap),
        ) {
            PowIconTile(icon, accent)
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = YosraColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(homeLatinDigits(summary), color = YosraColors.TextSecondary, fontSize = 11.5.sp, maxLines = 2, lineHeight = 15.sp)
            }
            Icon(
                Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = if (expanded) accent else YosraColors.TextSecondary,
                modifier = Modifier.size(22.dp).rotate(chevron),
            )
        }
        PowExpandBody(visible = expanded) { content() }
    }
}

/** Number field that keeps what the user types and only saves a valid in-range value. */
@Composable
private fun XrayIntField(label: String, value: Int, range: IntRange, modifier: Modifier = Modifier, onValid: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    val valid = text.toIntOrNull()?.let { it in range } == true
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            text = raw.filter(Char::isDigit).take(6)
            text.toIntOrNull()?.takeIf { it in range && it != value }?.let(onValid)
        },
        modifier = modifier,
        label = { Text(label, fontSize = 11.sp) },
        singleLine = true,
        isError = !valid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            focusedBorderColor = YosraColors.DisconnectedBlue,
            unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
            focusedLabelColor = YosraColors.TextSecondary,
            unfocusedLabelColor = YosraColors.TextSecondary,
            cursorColor = YosraColors.DisconnectedBlue,
        ),
    )
}
