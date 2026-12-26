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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.yosra.vpn.core.ConnectionState
import com.yosra.vpn.core.ConnectionStateStore
import com.yosra.vpn.core.VpnController
import com.yosra.vpn.engine.canChangeEngineMode
import com.yosra.vpn.engine.personal.PersonalEngineStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource
import com.yosra.vpn.profiles.CountryMetadata
import com.yosra.vpn.profiles.ProtonOpenVpnCatalog
import com.yosra.vpn.ui.theme.YosraColors

/**
 * Proton settings, built only from the app's existing settings UI:
 * account card, connection settings with the same picker/switch rows as
 * EoW (carrier type / Psiphon), then the country list with the same rows
 * as the Psiphon country list. Home and this page collect the same
 * PersonalEngineStore flow, so both update immediately, either way.
 */

internal fun connectionLive(): Boolean {
    val st = ConnectionStateStore.state.value
    return st == ConnectionState.CONNECTED || st == ConnectionState.CONNECTING
}

internal suspend fun restartConnectionAfterChange(context: android.content.Context) {
    if (connectionLive()) {
        ConnectionStateStore.tryBeginDisconnect()
        runCatching { VpnController.stop(context) }
        withTimeoutOrNull(15_000L) {
            ConnectionStateStore.state.first { canChangeEngineMode(it) }
        } ?: return
        delay(250)
    }
    AppLogRepository.info(LogSource.PERSONAL, "Reconnect after confirmed setting change")
    VpnController.start(context)
}

@Composable
internal fun ReconnectConfirmDialog(
    changeLabel: String,
    connectOnly: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = YosraColors.Surface,
        title = {
            Text(
                homeText(
                    if (connectOnly) "Connect now?" else "Reconnect needed",
                    if (connectOnly) "الان وصل بشم؟" else "اتصال باید از نو شروع بشه",
                ),
                color = YosraColors.TextPrimary,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Text(
                homeText(
                    if (connectOnly) {
                        "Connect with $changeLabel? The connection will start now."
                    } else {
                        "Applying $changeLabel needs the connection to restart. Reconnect now?"
                    },
                    if (connectOnly) {
                        "با $changeLabel وصل بشم؟ اتصال همین حالا شروع می‌شه."
                    } else {
                        "اعمال $changeLabel نیاز داره اتصال از نو شروع بشه. الان دوباره وصل بشم؟"
                    },
                ),
                color = YosraColors.TextSecondary,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    homeText("Yes, reconnect", "بله، دوباره وصل شو"),
                    color = YosraColors.DisconnectedBlue,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(homeText("Cancel", "لغو"), color = YosraColors.TextSecondary)
            }
        },
    )
}

internal const val PROTON_OPENVPN_GUIDE_URL =
    "https://account.protonvpn.com/downloads#openvpn-configuration-files"

/** Guide button target: where/how to get the Proton OpenVPN
 *  username/password (not the Proton account login password). */
@Composable
internal fun ProtonCredentialsGuideDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = YosraColors.Surface,
        title = {
            Text(
                homeText(
                    "Get your Proton OpenVPN username/password",
                    "گرفتن نام کاربری و رمز OpenVPN پروتون",
                ),
                color = YosraColors.TextPrimary,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    homeText(
                        "1. Open the link below and sign in to your Proton account.\n" +
                            "2. Go to Downloads, then OpenVPN configuration files.\n" +
                            "3. Your OpenVPN username and password are shown there — " +
                            "they are different from your Proton account login password.\n" +
                            "4. Copy them into the Proton account settings here and save.",
                        "۱. لینک زیر رو باز کن و وارد حساب پروتونت شو.\n" +
                            "۲. برو به Downloads و بعد OpenVPN configuration files.\n" +
                            "۳. نام کاربری و رمز OpenVPN اونجا نشان داده می‌شن — " +
                            "با رمز ورود حساب پروتون فرق دارن.\n" +
                            "۴. اون‌ها رو در تنظیمات حساب Proton اینجا وارد و ذخیره کن.",
                    ),
                    color = YosraColors.TextSecondary,
                )
                Text(
                    PROTON_OPENVPN_GUIDE_URL,
                    color = YosraColors.DisconnectedBlue,
                    fontSize = 12.sp,
                )
                if (copied) {
                    Text(
                        homeText("Link copied ✓", "لینک کپی شد ✓"),
                        color = YosraColors.DisconnectedBlue,
                        fontSize = 12.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                runCatching {
                    context.startActivity(
                        android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(PROTON_OPENVPN_GUIDE_URL),
                        ),
                    )
                }
            }) {
                Text(
                    homeText("Open link", "باز کردن لینک"),
                    color = YosraColors.DisconnectedBlue,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    runCatching {
                        val clipboard = context.getSystemService(
                            android.content.ClipboardManager::class.java,
                        )
                        clipboard?.setPrimaryClip(
                            android.content.ClipData.newPlainText(
                                "Proton OpenVPN guide", PROTON_OPENVPN_GUIDE_URL,
                            ),
                        )
                        copied = true
                    }
                }) {
                    Text(
                        homeText("Copy link", "کپی لینک"),
                        color = YosraColors.TextSecondary,
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text(homeText("Close", "بستن"), color = YosraColors.TextSecondary)
                }
            }
        },
    )
}

/** Connect pressed with no Proton OpenVPN credentials saved. */
@Composable
internal fun ProtonNoAccountDialog(
    onGoToAccountSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    var guideVisible by remember { mutableStateOf(false) }
    if (guideVisible) {
        ProtonCredentialsGuideDialog(onDismiss = { guideVisible = false })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = YosraColors.Surface,
        title = {
            Text(
                homeText(
                    "Proton OpenVPN username/password needed",
                    "نام کاربری و رمز OpenVPN پروتون لازم است",
                ),
                color = YosraColors.TextPrimary,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    homeText(
                        "First enter your Proton OpenVPN username and password " +
                            "(not your Proton account login password), then connect.",
                        "اول نام کاربری و رمز OpenVPN پروتون رو وارد کن " +
                            "(نه رمز ورود حساب پروتون)، بعد وصل شو.",
                    ),
                    color = YosraColors.TextSecondary,
                )
                TextButton(onClick = { guideVisible = true }) {
                    Text(
                        homeText(
                            "Guide: where do I get them?",
                            "راهنما: از کجا بگیرمشون؟",
                        ),
                        color = YosraColors.DisconnectedBlue,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onGoToAccountSettings) {
                Text(
                    homeText("Go to account settings", "رفتن به تنظیمات حساب"),
                    color = YosraColors.DisconnectedBlue,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(homeText("Cancel", "لغو"), color = YosraColors.TextSecondary)
            }
        },
    )
}

@Composable
internal fun ProtonSettingsPanel() {
    val context = LocalContext.current
    val persian = LocalHomePersian.current
    val accent = YosraColors.DisconnectedBlue
    val store = remember(context) { PersonalEngineStore.get(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    var user by remember(settings.protonUsername) { mutableStateOf(settings.protonUsername) }
    var pass by remember(settings.protonPassword) { mutableStateOf(settings.protonPassword) }
    var accountMessage by remember { mutableStateOf<String?>(null) }
    var settingsMessage by remember { mutableStateOf<String?>(null) }
    var pendingChange by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var guideVisible by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun guardChange(labelEn: String, labelFa: String, action: () -> Unit) {
        if (connectionLive()) {
            pendingChange = homeTextFor(persian, labelEn, labelFa) to action
        } else action()
    }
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
        if (choice == settings.protonProtocol) return
        guardChange("connection type ${choice.uppercase()}", "نوع اتصال ${choice.uppercase()}") {
        store.save(store.snapshot().copy(protonProtocol = choice))
        settingsMessage = homeTextFor(
            persian,
            "Connection type applied: ${choice.uppercase()} \u2713",
            "نوع اتصال اعمال شد: ${choice.uppercase()} \u2713",
        )
        }
    }

    pendingChange?.let { (label, action) ->
        ReconnectConfirmDialog(
            changeLabel = label,
            connectOnly = false,
            onConfirm = {
                pendingChange = null
                action()
                scope.launch { restartConnectionAfterChange(context) }
            },
            onDismiss = { pendingChange = null },
        )
    }
    if (guideVisible) {
        ProtonCredentialsGuideDialog(onDismiss = { guideVisible = false })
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
                    text = homeText(
                        "Guide: where do I get the OpenVPN username/password?",
                        "راهنما: نام کاربری و رمز OpenVPN رو از کجا بگیرم؟",
                    ),
                    enabled = true,
                    accent = accent,
                    filled = false,
                    modifier = Modifier.fillMaxWidth(),
                ) { guideVisible = true }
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
                ) {
                    guardChange("the new account", "حساب جدید") { saveAccount() }
                }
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
                guardReconnect = false,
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
                guardReconnect = false,
                onCheckedChange = { v ->
                    guardChange("free-servers-only change", "تغییر فقط سرورهای رایگان") {
                    store.save(store.snapshot().copy(protonFreeOnly = v))
                    settingsMessage = homeTextFor(
                        persian,
                        if (v) "Free servers only ✓" else "All servers shown ✓",
                        if (v) "فقط سرورهای رایگان ✓" else "همهٔ سرورها نشان داده می‌شن ✓",
                    )
                    }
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
                guardReconnect = false,
                onSelect = { choice ->
                    if (choice != settings.protonSpeedRanking) guardChange("speed ranking change", "تغییر رتبه‌بندی سرعت") {
                    store.save(store.snapshot().copy(protonSpeedRanking = choice))
                    settingsMessage = homeTextFor(
                        persian,
                        "Speed ranking applied ✓",
                        "رتبه‌بندی سرعت اعمال شد ✓",
                    )
                    }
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
                guardReconnect = false,
                onSelect = { choice ->
                    if ((choice.toIntOrNull() ?: 600) != settings.protonSpeedMinKbps) guardChange("minimum speed change", "تغییر حداقل سرعت") {
                    store.save(
                        store.snapshot().copy(protonSpeedMinKbps = choice.toIntOrNull() ?: 600),
                    )
                    settingsMessage = homeTextFor(
                        persian,
                        "Minimum speed applied ✓",
                        "حداقل سرعت اعمال شد ✓",
                    )
                    }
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
                        "Save your Proton OpenVPN username/password above first, then pick a country",
                        "اول نام کاربری و رمز OpenVPN پروتون رو بالا ذخیره کن، بعد کشور رو انتخاب کن",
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
 * countries only, same rows as the Psiphon country list. Picking a
 * country only selects it (visibly applied at once); servers are tested
 * during connection with real OpenVPN handshakes, live in steps and log.
 * No pre-test — it rejected every server on filtered networks.
 */
@Composable
internal fun ProtonCountryPicker(
    onNeedAccount: () -> Boolean = { true },
    onApplied: () -> Unit = {},
    fromHome: Boolean = false,
) {
    val context = LocalContext.current
    val persian = LocalHomePersian.current
    val store = remember(context) { PersonalEngineStore.get(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var pendingCountry by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val allServers = remember(context) { ProtonOpenVpnCatalog.servers(context) }
    val visible = remember(allServers, settings.protonFreeOnly) {
        allServers.filter { !settings.protonFreeOnly || it.free }
    }
    val countries = remember(visible) {
        visible.groupBy { it.country }.entries
            .sortedBy { it.key }
            .map { it.key to it.value }
    }
    val selectedServer = allServers.firstOrNull {
        it.hostname == settings.protonServerHostname
    }
    // Real probe RTTs from the last connection probe: hostname=ms;...
    val pingByHost = settings.protonCandidates.split(";")
        .mapNotNull { part ->
            val kv = part.split("=")
            if (kv.size == 2) kv[0] to (kv[1].toLongOrNull() ?: return@mapNotNull null)
            else null
        }.toMap()
    fun bestPing(servers: List<com.yosra.vpn.profiles.ProtonServer>): Long? =
        servers.mapNotNull { pingByHost[it.hostname] }.minOrNull()

    fun countryLabel(country: String): String =
        if (persian) ProtonOpenVpnCatalog.countryNameFa(country) else country

    fun select(country: String, confirmed: Boolean = false) {
        if (!onNeedAccount()) {
            message = homeTextFor(
                persian,
                "Save your Proton OpenVPN username/password first",
                "اول نام کاربری و رمز OpenVPN پروتون رو ذخیره کن",
            ) to false
            return
        }
        val current = store.snapshot()
        if (current.protonUsername.isBlank() || current.protonPassword.isBlank()) {
            message = homeTextFor(
                persian,
                "Save your Proton OpenVPN username/password first",
                "اول نام کاربری و رمز OpenVPN پروتون رو ذخیره کن",
            ) to false
            return
        }
        if (country == current.protonCountry && !fromHome) return
        // Home: always ask, then connect/reconnect. Settings: select
        // only when disconnected; ask + reconnect when live.
        if (!confirmed && (fromHome || connectionLive())) {
            if (country == current.protonCountry && connectionLive()) return
            pendingCountry = country
            return
        }
        // Country applied immediately; server re-picked by real
        // handshakes during the next connection.
        // Keep the last working server remembered (tried first) when it
        // belongs to the new selection; clearing it forced a full rescan.
        val keepRemembered = country.isBlank() ||
            allServers.firstOrNull { it.hostname == current.protonServerHostname }
                ?.country == country
        store.save(
            current.copy(
                protonCountry = country,
                protonServerHostname =
                    if (keepRemembered) current.protonServerHostname else "",
                protonServerProtocol =
                    if (keepRemembered) current.protonServerProtocol else "",
                protonCandidates = current.protonCandidates,
            ),
        )
        val label = if (country.isBlank()) {
            homeTextFor(persian, "Auto", "خودکار")
        } else {
            countryLabel(country)
        }
        AppLogRepository.info(
            LogSource.PERSONAL,
            "Proton country selected=${country.ifBlank { "auto" }} " +
                "(servers tested during connection)",
        )
        message = homeTextFor(
            persian,
            "Selected \u2713 $label \u2014 connect from the Proton tab; " +
                "servers are tested live during connection",
            "انتخاب شد \u2713 $label \u2014 از تب Proton وصل شو؛ " +
                "سرورها حین اتصال زنده تست می‌شن",
        ) to true
        onApplied()
        if (fromHome || confirmed) {
            scope.launch { restartConnectionAfterChange(context) }
        }
    }

    pendingCountry?.let { country ->
        val label = if (country.isBlank()) {
            homeTextFor(persian, "Auto", "خودکار")
        } else countryLabel(country)
        ReconnectConfirmDialog(
            changeLabel = label,
            connectOnly = fromHome && !connectionLive(),
            onConfirm = {
                pendingCountry = null
                select(country, confirmed = true)
            },
            onDismiss = { pendingCountry = null },
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message?.let { (text, ok) -> ProtonMessage(text, ok) }
        TorCountryRow(
            title = homeText("Auto", "خودکار"),
            subtitle = homeText(
                "Tries all countries during connection, first working server wins" +
                    (bestPing(allServers)?.let { " \u00b7 best ping $it ms" } ?: ""),
                "حین اتصال همهٔ کشورها رو امتحان می‌کنه، اولین سرور سالم وصل می‌شه" +
                    (bestPing(allServers)?.let { " \u00b7 بهترین پینگ $it ms" } ?: ""),
            ),
            country = null,
            selected = settings.protonCountry.isBlank(),
            applying = false,
            status = when {
                settings.protonCountry.isNotBlank() -> null
                selectedServer != null -> homeText(
                    "Selected \u2713 ${selectedServer.name} \u00b7 " +
                        settings.protonServerProtocol.uppercase(),
                    "انتخاب شده \u2713 ${selectedServer.name} \u00b7 " +
                        settings.protonServerProtocol.uppercase(),
                )
                else -> homeText(
                    "Selected \u2713 tested during connection",
                    "انتخاب شده \u2713 حین اتصال تست می‌شه",
                )
            },
            onSelect = { select("") },
        )
        countries.forEach { (country, servers) ->
            val selected = settings.protonCountry == country
            TorCountryRow(
                title = countryLabel(country),
                subtitle = homeText(
                    "${servers.first().countryCode} \u00b7 ${servers.size} servers" +
                        (bestPing(servers)?.let { " \u00b7 ping $it ms" } ?: ""),
                    "${servers.first().countryCode} \u00b7 ${servers.size} سرور" +
                        (bestPing(servers)?.let { " \u00b7 پینگ $it ms" } ?: ""),
                ),
                country = CountryMetadata.resolve(servers.first().countryCode, country),
                selected = selected,
                applying = false,
                status = when {
                    !selected -> null
                    selectedServer != null &&
                        selectedServer.country == country -> homeText(
                        "Selected \u2713 ${selectedServer.name} \u00b7 " +
                            settings.protonServerProtocol.uppercase(),
                        "انتخاب شده \u2713 ${selectedServer.name} \u00b7 " +
                            settings.protonServerProtocol.uppercase(),
                    )
                    else -> homeText(
                        "Selected \u2713 tested during connection",
                        "انتخاب شده \u2713 حین اتصال تست می‌شه",
                    )
                },
                onSelect = { select(country) },
            )
        }
        PowHint(
            homeText(
                "Pick a country, then connect: its servers are tried one by " +
                    "one with a real handshake, live in the steps and log. " +
                    "Speed is measured separately after connecting.",
                "کشور رو انتخاب کن و وصل شو: سرورهایش یکی‌یکی با هندشیک واقعی " +
                    "امتحان می‌شن، زنده در استپ‌ها و لاگ. سرعت جدا، بعد از اتصال سنجیده می‌شه.",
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
    onApplied: () -> Unit = {},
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
            PowDirectional { ProtonCountryPicker(onApplied = onApplied, fromHome = true) }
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
