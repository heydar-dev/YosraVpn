package com.yosra.vpn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yosra.vpn.engine.personal.PersonalEngineStore
import com.yosra.vpn.engine.personal.ProtonStepStore
import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource
import com.yosra.vpn.profiles.CountryMetadata
import com.yosra.vpn.profiles.ProfileStore
import com.yosra.vpn.profiles.ProtonOpenVpnCatalog
import com.yosra.vpn.profiles.ProtonProbeResult
import com.yosra.vpn.profiles.ProtonServer
import com.yosra.vpn.ui.theme.YosraColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Proton settings, built only from the app's existing settings UI:
 * account card, connection settings with the same picker/switch rows as
 * EoW (carrier type / Psiphon), then the country list with the same rows
 * as the Psiphon country list. Home and this page collect the same
 * PersonalEngineStore flow, so both update immediately, either way.
 */
@Composable
internal fun ProtonSettingsPanel() {
    val context = LocalContext.current
    val persian = LocalHomePersian.current
    val accent = YosraColors.DisconnectedBlue
    val store = remember(context) { PersonalEngineStore.get(context) }
    val profileStore = remember(context) { ProfileStore(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    var user by remember(settings.protonUsername) { mutableStateOf(settings.protonUsername) }
    var pass by remember(settings.protonPassword) { mutableStateOf(settings.protonPassword) }
    var accountMessage by remember { mutableStateOf<String?>(null) }
    var settingsMessage by remember { mutableStateOf<String?>(null) }
    val accountDirty = user.trim() != settings.protonUsername || pass != settings.protonPassword
    val accountSaved = settings.protonUsername.isNotBlank() &&
        settings.protonPassword.isNotBlank() && !accountDirty

    fun saveAccount(): Boolean {
        if (user.isBlank() || pass.isBlank()) {
            accountMessage = homeTextFor(
                persian,
                "Enter the Proton OpenVPN username and password first",
                "اول نام کاربری و رمز OpenVPN پروتون رو وارد کن",
            )
            return false
        }
        store.save(
            settings.copy(protonUsername = user.trim(), protonPassword = pass),
        )
        accountMessage = homeTextFor(
            persian,
            "Account saved on this phone ✓",
            "حساب روی همین گوشی ذخیره شد ✓",
        )
        return true
    }

    fun applyProtocolChoice(choice: String) {
        // Changing TCP/UDP re-applies to the already selected server at
        // once, so home, settings and the stored profile never disagree.
        val servers = ProtonOpenVpnCatalog.servers(context)
        val selected = servers.firstOrNull { it.hostname == settings.protonServerHostname }
        var next = settings.copy(protonProtocol = choice)
        if (selected != null && choice != "auto" &&
            settings.protonUsername.isNotBlank() && settings.protonPassword.isNotBlank()
        ) {
            val profile = ProtonOpenVpnCatalog.profile(
                selected, choice, settings.protonUsername, settings.protonPassword,
            )
            profileStore.importProfiles(listOf(profile))
            profileStore.selectPersonal(profile.id)
            next = next.copy(protonServerProtocol = choice)
        }
        store.save(next)
        settingsMessage = homeTextFor(
            persian,
            "Connection type applied: ${choice.uppercase()} ✓",
            "نوع اتصال اعمال شد: ${choice.uppercase()} ✓",
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(PowGap)) {
        // ---- Account ----
        CountrySectionLabel(homeText("Proton account", "حساب Proton"))
        PowCard {
            Column(
                modifier = Modifier.padding(horizontal = PowPad, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PowHint(
                    homeText(
                        "Your own Proton OpenVPN username/password, from the account " +
                            "downloads page — not your login password. Stored only on this phone.",
                        "نام کاربری و رمز OpenVPN حساب خودت، از صفحهٔ دانلود حساب — نه رمز ورود. " +
                            "فقط روی همین گوشی ذخیره می‌شن.",
                    ),
                )
                ProtonTextField(
                    value = user,
                    onValueChange = { user = it; accountMessage = null },
                    label = homeText("OpenVPN username", "نام کاربری OpenVPN"),
                    icon = Icons.Outlined.Person,
                    accent = accent,
                )
                ProtonTextField(
                    value = pass,
                    onValueChange = { pass = it; accountMessage = null },
                    label = homeText("OpenVPN password", "رمز OpenVPN"),
                    icon = Icons.Outlined.VpnKey,
                    accent = accent,
                    password = true,
                )
                PowButton(
                    text = if (accountSaved) {
                        homeText("Account saved ✓", "حساب ذخیره شده ✓")
                    } else {
                        homeText("Save account", "ذخیرهٔ حساب")
                    },
                    enabled = user.isNotBlank() && pass.isNotBlank() && accountDirty,
                    accent = accent,
                    filled = true,
                    modifier = Modifier.fillMaxWidth(),
                ) { saveAccount() }
                when {
                    accountMessage != null -> ProtonMessage(accountMessage.orEmpty(), accountSaved)
                    accountSaved -> ProtonMessage(
                        homeText(
                            "Saved ✓ — ready to pick a country below",
                            "ذخیره شده ✓ — حالا کشور رو از پایین انتخاب کن",
                        ),
                        ok = true,
                    )
                    accountDirty && user.isNotBlank() -> ProtonMessage(
                        homeText("Unsaved changes", "تغییرات ذخیره نشده"),
                        ok = false,
                    )
                }
            }
        }

        // ---- Connection settings (same rows as EoW carrier/Psiphon) ----
        CountrySectionLabel(homeText("Connection settings", "تنظیمات اتصال"))
        PowCard {
            PowPickerRow(
                icon = Icons.Outlined.SettingsEthernet,
                label = homeText("Connection type", "نوع اتصال"),
                sheetTitle = homeText("Connection type", "نوع اتصال"),
                subtitle = homeText(
                    "TCP 443 looks like normal web traffic; UDP is faster when it passes",
                    "TCP 443 شبیه ترافیک معمولی وب دیده می‌شه؛ UDP اگر رد بشه سریع‌تره",
                ),
                choices = listOf(
                    PowMenuChoice(
                        "auto", homeText("Automatic", "خودکار"),
                        homeText("TCP first, then UDP", "اول TCP، بعد UDP"),
                        icon = Icons.Outlined.Bolt,
                    ),
                    PowMenuChoice(
                        "tcp", "TCP",
                        homeText("Port 443, passes filtered networks", "پورت ۴۴۳، از فیلتر رد می‌شه"),
                        icon = Icons.Outlined.SettingsEthernet,
                    ),
                    PowMenuChoice(
                        "udp", "UDP",
                        homeText("Faster when UDP is not blocked", "سریع‌تر، وقتی UDP بسته نیست"),
                        icon = Icons.Outlined.Bolt,
                    ),
                ),
                selectedId = settings.protonProtocol,
                accent = accent,
                onSelect = ::applyProtocolChoice,
            )
            PowRowDivider()
            PowSwitchRow(
                icon = Icons.Outlined.Public,
                title = homeText("Free servers only", "فقط سرورهای رایگان"),
                subtitle = homeText(
                    "Off also lists Plus servers (need a Plus account)",
                    "خاموشش کنی سرورهای Plus هم میان (حساب Plus می‌خوان)",
                ),
                checked = settings.protonFreeOnly,
                accent = accent,
                onCheckedChange = { v ->
                    store.save(settings.copy(protonFreeOnly = v))
                    settingsMessage = homeTextFor(
                        persian,
                        if (v) "Free servers only ✓" else "All servers shown ✓",
                        if (v) "فقط سرورهای رایگان ✓" else "همهٔ سرورها نشان داده می‌شن ✓",
                    )
                },
            )
            PowRowDivider()
            PowPickerRow(
                icon = Icons.Outlined.Speed,
                label = homeText("Speed ranking", "رتبه‌بندی سرعت"),
                sheetTitle = homeText("Speed ranking", "رتبه‌بندی سرعت"),
                subtitle = homeText(
                    "Measured after connecting, on speed.cloudflare.com only",
                    "بعد از اتصال سنجیده می‌شه، فقط روی speed.cloudflare.com",
                ),
                choices = listOf(
                    PowMenuChoice(
                        "fast", homeText("Fast", "سریع"),
                        homeText(
                            "Connect first, measure, switch once if below the minimum",
                            "اول وصل شو، بسنج، اگر زیر حداقل بود یک بار عوض کن",
                        ),
                        icon = Icons.Outlined.Bolt,
                    ),
                    PowMenuChoice(
                        "best", homeText("Best speed", "بهترین سرعت"),
                        homeText(
                            "Try candidates until one passes the minimum",
                            "نامزدها رو امتحان کن تا یکی از حداقل رد بشه",
                        ),
                        icon = Icons.Outlined.Speed,
                    ),
                    PowMenuChoice(
                        "off", homeText("Off", "خاموش"),
                        homeText("Never measure speed", "سرعت سنجیده نمی‌شه"),
                        icon = Icons.Outlined.Speed,
                    ),
                ),
                selectedId = settings.protonSpeedRanking,
                accent = accent,
                onSelect = { choice ->
                    store.save(settings.copy(protonSpeedRanking = choice))
                    settingsMessage = homeTextFor(
                        persian,
                        "Speed ranking applied ✓",
                        "رتبه‌بندی سرعت اعمال شد ✓",
                    )
                },
            )
            PowRowDivider()
            PowPickerRow(
                icon = Icons.Outlined.Speed,
                label = homeText("Minimum speed", "حداقل سرعت"),
                sheetTitle = homeText("Minimum speed", "حداقل سرعت"),
                choices = listOf(300, 600, 1000, 2000, 3000).map { kbps ->
                    PowMenuChoice(
                        kbps.toString(),
                        homeLtr("${kbps / 1000.0} MB/s"),
                    )
                },
                selectedId = settings.protonSpeedMinKbps.toString(),
                accent = accent,
                onSelect = { choice ->
                    store.save(
                        settings.copy(protonSpeedMinKbps = choice.toIntOrNull() ?: 600),
                    )
                    settingsMessage = homeTextFor(
                        persian,
                        "Minimum speed applied ✓",
                        "حداقل سرعت اعمال شد ✓",
                    )
                },
            )
        }
        settingsMessage?.let { ProtonMessage(it, ok = true) }

        // ---- Country (same list as Psiphon countries) ----
        CountrySectionLabel(homeText("Country", "کشور"))
        ProtonCountryPicker(
            onNeedAccount = {
                if (accountDirty && user.isNotBlank() && pass.isNotBlank()) {
                    saveAccount()
                } else if (!accountSaved) {
                    accountMessage = homeTextFor(
                        persian,
                        "Save your Proton account above first, then pick a country",
                        "اول حسابت رو بالا ذخیره کن، بعد کشور رو انتخاب کن",
                    )
                }
                accountSaved || (user.isNotBlank() && pass.isNotBlank())
            },
        )
    }
}

@Composable
private fun ProtonTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    password: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(15.dp),
        label = { Text(label, fontSize = 13.sp) },
        leadingIcon = { Icon(icon, contentDescription = null, tint = accent) },
        visualTransformation = if (password) {
            PasswordVisualTransformation()
        } else {
            androidx.compose.ui.text.input.VisualTransformation.None
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = YosraColors.TextPrimary,
            unfocusedTextColor = YosraColors.TextPrimary,
            focusedBorderColor = accent,
            unfocusedBorderColor = Color.White.copy(alpha = 0.08f),
            focusedLabelColor = YosraColors.TextSecondary,
            unfocusedLabelColor = YosraColors.TextSecondary,
            cursorColor = accent,
            focusedContainerColor = Color(0x99101C29),
            unfocusedContainerColor = Color(0x66101C29),
        ),
    )
}

@Composable
internal fun ProtonMessage(text: String, ok: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = if (ok) YosraColors.ScanAcceptedGreen else YosraColors.TextSecondary,
            modifier = Modifier.padding(0.dp),
        )
        Text(
            homeLatinDigits(text),
            color = if (ok) YosraColors.ScanAcceptedGreen else YosraColors.TextSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * Country list shared by Proton settings and the home selector: Auto plus
 * countries only, same rows as the Psiphon country list. Picking Auto
 * tests every country's servers (handshake/reachability only); picking a
 * country tests all of its servers; the best answering one is selected
 * and visibly confirmed. Speed is not forced into this test.
 */
@Composable
internal fun ProtonCountryPicker(
    onNeedAccount: () -> Boolean = { true },
    onApplied: () -> Unit = {},
) {
    val context = LocalContext.current
    val persian = LocalHomePersian.current
    val store = remember(context) { PersonalEngineStore.get(context) }
    val profileStore = remember(context) { ProfileStore(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var testingCountry by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    val allServers = remember(context) { ProtonOpenVpnCatalog.servers(context) }
    val visible = remember(allServers, settings.protonFreeOnly) {
        allServers.filter { !settings.protonFreeOnly || it.free }
    }
    val countries = remember(visible) {
        visible.groupBy { it.country }.entries
            .sortedBy { it.key }
            .map { it.key to it.value }
    }
    val selectedServer = allServers.firstOrNull { it.hostname == settings.protonServerHostname }

    fun countryLabel(country: String): String =
        if (persian) ProtonOpenVpnCatalog.countryNameFa(country) else country

    fun applyResult(
        country: String,
        results: List<ProtonProbeResult>,
        tested: Int,
    ) {
        val best = results.firstOrNull()
        if (best == null) {
            ProtonStepStore.note(
                "Proton test failed: no server answered (${country.ifBlank { "auto" }})",
                failed = true,
            )
            ProtonStepStore.finish(ok = false)
            message = homeTextFor(
                persian,
                "No server answered — previous selection kept",
                "هیچ سروری جواب نداد — انتخاب قبلی ماند",
            ) to false
            return
        }
        val current = store.snapshot()
        val profile = ProtonOpenVpnCatalog.profile(
            best.server, best.protocol, current.protonUsername, current.protonPassword,
        )
        profileStore.importProfiles(listOf(profile))
        profileStore.selectPersonal(profile.id)
        store.save(
            current.copy(
                protonCountry = country,
                protonServerHostname = best.server.hostname,
                protonServerProtocol = best.protocol,
                protonServerLatencyMs = best.latencyMs,
                protonCandidates = results.take(5).joinToString(";") {
                    "${it.server.hostname}|${it.protocol}"
                },
            ),
        )
        ProtonStepStore.note(
            "Proton server selected ${best.server.name} · ${best.protocol.uppercase()} · ${best.latencyMs}ms",
        )
        ProtonStepStore.finish(ok = true)
        AppLogRepository.info(
            LogSource.PERSONAL,
            "Proton selection country=${country.ifBlank { "auto" }} tested=$tested " +
                "reachable=${results.size} selected=${best.server.name} " +
                "proto=${best.protocol} pingMs=${best.latencyMs}",
        )
        message = homeTextFor(
            persian,
            "Selected ✓ ${countryLabel(best.server.country)} · ${best.server.name} · " +
                "${best.protocol.uppercase()} · ${best.latencyMs}ms — connect from the Proton tab",
            "انتخاب شد ✓ ${countryLabel(best.server.country)} · ${best.server.name} · " +
                "${best.protocol.uppercase()} · ${best.latencyMs}ms — از تب Proton وصل شو",
        ) to true
        onApplied()
    }

    fun test(country: String) {
        if (testingCountry != null) return
        if (!onNeedAccount()) {
            message = homeTextFor(
                persian,
                "Save your Proton account first",
                "اول حساب Proton رو ذخیره کن",
            ) to false
            return
        }
        val current = store.snapshot()
        if (current.protonUsername.isBlank() || current.protonPassword.isBlank()) {
            message = homeTextFor(
                persian,
                "Save your Proton account first",
                "اول حساب Proton رو ذخیره کن",
            ) to false
            return
        }
        val targets: List<ProtonServer> = if (country.isBlank()) {
            visible
        } else {
            visible.filter { it.country == country }
        }
        if (targets.isEmpty()) return
        testingCountry = country
        done = 0
        total = targets.size
        message = null
        ProtonStepStore.reset()
        ProtonStepStore.note(
            "Proton test started · ${country.ifBlank { "all countries" }} · " +
                "${current.protonProtocol.uppercase()} · ${targets.size} servers",
        )
        job = scope.launch {
            try {
                val results = ProtonOpenVpnCatalog.probe(
                    targets,
                    current.protonProtocol,
                    onProgress = { d, t -> done = d; total = t },
                    onResult = { server, result ->
                        ProtonStepStore.scan(
                            server.name,
                            accepted = result != null,
                            detail = result?.let { "${it.latencyMs}ms" }.orEmpty(),
                        )
                    },
                )
                applyResult(country, results, targets.size)
            } catch (cancelled: CancellationException) {
                ProtonStepStore.note("Proton test cancelled", failed = true)
                ProtonStepStore.finish(ok = false)
                message = homeTextFor(
                    persian, "Test cancelled", "تست لغو شد",
                ) to false
            } finally {
                testingCountry = null
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (testingCountry != null) {
            PowHint(
                homeText(
                    "Testing servers… $done/$total",
                    "در حال تست سرورها… $done/$total",
                ),
            )
            LinearProgressIndicator(
                progress = { if (total > 0) done.toFloat() / total else 0f },
                modifier = Modifier.fillMaxWidth(),
                color = YosraColors.DisconnectedBlue,
            )
            val stepStatus by ProtonStepStore.status.collectAsStateWithLifecycle()
            stepStatus.steps.filter { it.text.startsWith("Scan ") }.takeLast(6)
                .forEach { step ->
                    val accepted = " accepted" in step.text
                    Text(
                        homeLtr(step.text.removePrefix("Scan ")),
                        color = if (accepted) {
                            YosraColors.ScanAcceptedGreen
                        } else {
                            YosraColors.ScanRejectedRed
                        },
                        fontSize = 12.sp,
                    )
                }
            PowButton(
                text = homeText("Cancel test", "لغو تست"),
                enabled = true,
                accent = YosraColors.DisconnectedBlue,
                filled = false,
                modifier = Modifier.fillMaxWidth(),
            ) { job?.cancel() }
        }
        message?.let { (text, ok) -> ProtonMessage(text, ok) }
        TorCountryRow(
            title = homeText("Auto", "خودکار"),
            subtitle = homeText(
                "Tests all countries, picks the best answering server",
                "همهٔ کشورها رو تست می‌کنه، بهترین سرور جواب‌ده رو انتخاب می‌کنه",
            ),
            country = null,
            selected = settings.protonCountry.isBlank() && selectedServer != null,
            applying = testingCountry == "",
            status = when {
                testingCountry == "" -> homeText("Testing…", "در حال تست…")
                settings.protonCountry.isBlank() && selectedServer != null ->
                    homeText(
                        "Selected ✓ ${selectedServer.name} · " +
                            "${settings.protonServerProtocol.uppercase()} · " +
                            "${settings.protonServerLatencyMs}ms",
                        "انتخاب شده ✓ ${selectedServer.name} · " +
                            "${settings.protonServerProtocol.uppercase()} · " +
                            "${settings.protonServerLatencyMs}ms",
                    )
                else -> null
            },
            onSelect = { test("") },
        )
        countries.forEach { (country, servers) ->
            val selected = settings.protonCountry == country && selectedServer != null
            TorCountryRow(
                title = countryLabel(country),
                subtitle = homeText(
                    "${servers.first().countryCode} · ${servers.size} servers",
                    "${servers.first().countryCode} · ${servers.size} سرور",
                ),
                country = CountryMetadata.resolve(servers.first().countryCode, country),
                selected = selected,
                applying = testingCountry == country,
                status = when {
                    testingCountry == country -> homeText("Testing…", "در حال تست…")
                    selected -> homeText(
                        "Selected ✓ ${selectedServer?.name} · " +
                            "${settings.protonServerProtocol.uppercase()} · " +
                            "${settings.protonServerLatencyMs}ms",
                        "انتخاب شده ✓ ${selectedServer?.name} · " +
                            "${settings.protonServerProtocol.uppercase()} · " +
                            "${settings.protonServerLatencyMs}ms",
                    )
                    else -> null
                },
                onSelect = { test(country) },
            )
        }
        PowHint(
            homeText(
                "Picking a country tests all of its servers and selects the best " +
                    "answering one. Speed is measured separately after connecting.",
                "انتخاب کشور همهٔ سرورهایش رو تست می‌کنه و بهترین جواب‌ده رو انتخاب می‌کنه. " +
                    "سرعت جدا، بعد از اتصال سنجیده می‌شه.",
            ),
        )
    }
}

/** Home Proton selector: the exact same country list/test as settings. */
@Composable
internal fun HomeProtonCountryDialog(
    visible: Boolean,
    onManage: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    AnimatedHomeMetricDialog(
        visible = visible,
        title = homeText("Select country", "انتخاب کشور"),
        subtitle = homeText(
            "Proton · tap a country to test and select",
            "Proton · روی کشور بزن تا تست و انتخاب بشه",
        ),
        icon = Icons.Outlined.Public,
        onDismissRequest = onDismissRequest,
        expanded = true,
        panelModifier = Modifier.fillMaxWidth().fillMaxHeight(0.78f),
    ) {
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            PowDirectional { ProtonCountryPicker() }
        }
        androidx.compose.foundation.layout.Spacer(Modifier.height(7.dp))
        PowButton(
            text = homeText("Proton settings", "تنظیمات Proton"),
            enabled = true,
            accent = YosraColors.DisconnectedBlue,
            filled = false,
            modifier = Modifier.fillMaxWidth(),
        ) { onManage() }
    }
}

/** Drawer "Select country" for Proton: same picker, full page. */
@Composable
internal fun ProtonCountryScreen(onMenuClick: () -> Unit) {
    val accent = YosraColors.DisconnectedBlue
    ToolPageScaffold(
        accent = accent,
        verticalSpacing = PowGap,
        header = {
            PowCompactHeader(
                accent = accent,
                onBack = onMenuClick,
                title = homeText("Select country", "انتخاب کشور"),
                subtitle = "Proton",
                icon = Icons.Outlined.Public,
            )
        },
    ) {
        item { PowDirectional { ProtonCountryPicker() } }
    }
}
