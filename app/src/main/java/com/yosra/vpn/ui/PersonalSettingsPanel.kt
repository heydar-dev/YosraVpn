package com.yosra.vpn.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yosra.vpn.engine.personal.PersonalEngineStore
import com.yosra.vpn.profiles.OpenVpnConfParser
import com.yosra.vpn.profiles.ProfileStore
import com.yosra.vpn.profiles.ProtonOpenVpnCatalog
import com.yosra.vpn.ui.theme.YosraColors

/** Which personal-config engine a settings screen / config list belongs to. */
internal enum class PersonalKind { OPENVPN, WIREGUARD }

@Composable
internal fun OpenVpnSettingsScreen(onBack: () -> Unit, onManageConfigs: () -> Unit) {
    PersonalSettingsScreen(PersonalKind.OPENVPN, onBack, onManageConfigs)
}

@Composable
internal fun WireGuardSettingsScreen(onBack: () -> Unit, onManageConfigs: () -> Unit) {
    PersonalSettingsScreen(PersonalKind.WIREGUARD, onBack, onManageConfigs)
}

@Composable
private fun PersonalSettingsScreen(
    kind: PersonalKind,
    onBack: () -> Unit,
    onManageConfigs: () -> Unit,
) {
    val accent = YosraColors.DisconnectedBlue
    val openVpn = kind == PersonalKind.OPENVPN
    ToolPageScaffold(
        accent = accent,
        verticalSpacing = PowGap,
        header = {
            PowCompactHeader(
                accent = accent,
                onBack = onBack,
                title = if (openVpn) "Proton" else "WireGuard",
                subtitle = homeText("Personal config settings", "تنظیمات کانفیگ شخصی"),
                icon = if (openVpn) Icons.Outlined.Lock else Icons.Outlined.Shield,
            )
        },
    ) {
        item { PersonalSettingsPanel(kind, onManageConfigs) }
    }
}

@Composable
private fun PersonalSettingsPanel(kind: PersonalKind, onManageConfigs: () -> Unit) {
    val context = LocalContext.current
    val persian = LocalHomePersian.current
    val accent = YosraColors.DisconnectedBlue
    val openVpn = kind == PersonalKind.OPENVPN
    val profileStore = remember(context) { ProfileStore(context) }
    val personalStore = remember(context) { PersonalEngineStore(context) }
    var personalSettings by remember { mutableStateOf(personalStore.snapshot()) }
    var result by remember { mutableStateOf<String?>(null) }
    var pasteVisible by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }
    var pendingText by remember { mutableStateOf<String?>(null) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var libraryTick by remember { mutableStateOf(0) }
    var protonUser by remember { mutableStateOf(personalSettings.protonUsername) }
    var protonPass by remember { mutableStateOf(personalSettings.protonPassword) }
    var protonSearch by remember { mutableStateOf("") }
    var protonTcp by remember { mutableStateOf(false) }
    var protonFreeOnly by remember { mutableStateOf(true) }
    val selected = remember(libraryTick) { profileStore.selectedPersonalProfile(openVpn) }
    val count = remember(libraryTick) {
        profileStore.snapshot().customProfiles.count {
            if (openVpn) {
                it.protocol == com.yosra.vpn.profiles.ProxyProtocol.OPENVPN
            } else {
                it.protocol == com.yosra.vpn.profiles.ProxyProtocol.WIREGUARD ||
                    it.protocol == com.yosra.vpn.profiles.ProxyProtocol.AMNEZIAWG
            }
        }
    }

    fun finishImport(imported: Boolean, name: String?, error: String?) {
        result = if (imported && name != null) {
            homeTextFor(persian, "Imported and selected: $name", "وارد و انتخاب شد: $name")
        } else {
            homeTextFor(
                persian,
                "Import failed: ${error.orEmpty()}",
                "وارد نشد: ${error.orEmpty()}",
            )
        }
        libraryTick++
    }

    fun importWireGuard(text: String) {
        if (!text.contains("[Interface]", ignoreCase = true) ||
            !text.contains("[Peer]", ignoreCase = true)
        ) {
            result = homeTextFor(
                persian,
                "This is not a WireGuard .conf file (no [Interface]/[Peer]).",
                "این فایل کانفیگ WireGuard نیست (بخش [Interface]/[Peer] ندارد).",
            )
            return
        }
        val r = profileStore.importText(text)
        val newest = r.library.customProfiles.firstOrNull()
        if (r.importedCount > 0 && newest != null) profileStore.selectPersonal(newest.id)
        finishImport(r.importedCount > 0, newest?.name, r.errors.firstOrNull())
    }

    fun importOpenVpn(text: String, user: String = "", pass: String = "") {
        val lower = text.lowercase()
        if (!lower.contains("remote ") && !lower.contains("<ca>") &&
            !lower.contains("dev tun")
        ) {
            result = homeTextFor(
                persian,
                "This is not an OpenVPN .ovpn file.",
                "این فایل کانفیگ OpenVPN نیست.",
            )
            return
        }
        if (OpenVpnConfParser.needsCredentials(text) && user.isBlank()) {
            pendingText = text
            return
        }
        val r = profileStore.importText(text, ovpnUsername = user, ovpnPassword = pass)
        val newest = r.library.customProfiles.firstOrNull()
        if (r.importedCount > 0 && newest != null) profileStore.selectPersonal(newest.id)
        finishImport(r.importedCount > 0, newest?.name, r.errors.firstOrNull())
    }

    fun importText(text: String) = if (openVpn) importOpenVpn(text) else importWireGuard(text)

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
            }.onSuccess { importText(it) }
                .onFailure {
                    result = homeTextFor(persian, "Could not read the file.", "فایل خوانده نشد.")
                }
        }
    }

    PowDirectional {
        Column(verticalArrangement = Arrangement.spacedBy(PowGap)) {
            if (!openVpn) {
            PersonalSection(
                title = if (openVpn) {
                    homeText("OpenVPN configs", "کانفیگ‌های OpenVPN")
                } else {
                    homeText("WireGuard configs", "کانفیگ‌های WireGuard")
                },
                summary = when {
                    count == 0 -> homeText("None imported yet", "هنوز چیزی وارد نشده")
                    selected != null -> homeText(
                        "$count imported · selected: ${selected.name}",
                        "$count کانفیگ · انتخاب‌شده: ${selected.name}",
                    )
                    else -> homeText("$count imported", "$count کانفیگ وارد شده")
                },
                accent = accent,
            ) {
                Column(modifier = Modifier.padding(horizontal = PowPad, vertical = 8.dp)) {
                    PowButton(
                        text = homeText("Manage configs", "مدیریت کانفیگ‌ها"),
                        enabled = true,
                        accent = accent,
                        filled = false,
                        modifier = Modifier.fillMaxWidth(),
                    ) { onManageConfigs() }
                }
            }

            PersonalSection(
                title = if (openVpn) {
                    homeText("Add OpenVPN config", "افزودن کانفیگ OpenVPN")
                } else {
                    homeText("Add WireGuard config", "افزودن کانفیگ WireGuard")
                },
                summary = if (openVpn) {
                    homeText(".ovpn file or pasted text", "فایل ‎.ovpn‎ یا متن چسبانده‌شده")
                } else {
                    homeText(".conf file or pasted text", "فایل ‎.conf‎ یا متن چسبانده‌شده")
                },
                accent = accent,
            ) {
                Column(modifier = Modifier.padding(horizontal = PowPad, vertical = 8.dp)) {
                    PowHint(
                        if (openVpn) {
                            homeText(
                                "Import your own OpenVPN .ovpn file (TCP 443 or UDP, e.g. Proton free). " +
                                    "It appears only in the OpenVPN tab; username and password stay only on this phone. " +
                                    "Tunnel mode only.",
                                "فایل ‎.ovpn‎ خودت رو وارد کن (TCP 443 یا UDP، مثل پروتون رایگان). " +
                                    "فقط توی تب OpenVPN دیده می‌شه و نام کاربری و رمز فقط روی همین گوشی می‌مانند. " +
                                    "فقط حالت تونل.",
                            )
                        } else {
                            homeText(
                                "Import your own WireGuard .conf file. It appears only in the WireGuard tab; " +
                                    "the private key stays only on this phone. Tunnel mode only.",
                                "فایل ‎.conf‎ وایرگارد خودت رو وارد کن؛ فقط توی تب WireGuard دیده می‌شه و " +
                                    "کلید خصوصی فقط روی همین گوشی می‌مونه. فقط حالت تونل.",
                            )
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PowButton(
                            text = if (openVpn) {
                                homeText("Choose .ovpn file", "انتخاب فایل ‎.ovpn‎")
                            } else {
                                homeText("Choose .conf file", "انتخاب فایل ‎.conf‎")
                            },
                            enabled = true,
                            accent = accent,
                            filled = true,
                            modifier = Modifier.weight(1f),
                        ) { filePicker.launch(arrayOf("*/*")) }
                        PowButton(
                            text = homeText("Paste text", "چسباندن متن"),
                            enabled = true,
                            accent = accent,
                            filled = false,
                            modifier = Modifier.weight(1f),
                        ) { pasteText = ""; pasteVisible = true }
                    }
                    result?.let { PowHint(it) }
                }
            }

            }
            if (openVpn) {
                val protonServers = remember { ProtonOpenVpnCatalog.servers(context) }
                val shown = protonServers.filter { server ->
                    (!protonFreeOnly || server.free) &&
                        (protonSearch.isBlank() ||
                            server.country.contains(protonSearch, true) ||
                            server.city.contains(protonSearch, true) ||
                            server.name.contains(protonSearch, true))
                }
                PersonalSection(
                    title = homeText("Proton servers", "سرورهای Proton"),
                    summary = homeText(
                        "${protonServers.size} bundled · ${protonServers.count { it.free }} free · own account needed",
                        "${protonServers.size} سرور داخل اپ · ${protonServers.count { it.free }} رایگان · حساب خودت لازم است",
                    ),
                    accent = accent,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = PowPad, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PowHint(
                            homeText(
                                "Proton free OpenVPN servers (TCP and UDP) are bundled; no credentials are. " +
                                    "Enter your own Proton OpenVPN username/password once " +
                                    "(account downloads page, not your login password), pick a " +
                                    "server, then connect from the Proton tab. Free servers work " +
                                    "with a free account. Numbered servers are unverified until pinged on this phone.",
                                "سرورهای رایگان OpenVPN پروتون (TCP و UDP) داخل اپ هستن؛ هیچ رمزی داخل اپ نیست. " +
                                    "نام کاربری و رمز OpenVPN حساب خودت رو یک بار وارد کن " +
                                    "(از صفحهٔ دانلود حساب، نه رمز ورود)، سرور رو انتخاب کن و از تب " +
                                    "Proton وصل شو. سرورهای شماره‌دار تا وقتی روی گوشی پینگ نگیرن تأییدشده نیستن.",
                            ),
                        )
                        OutlinedTextField(
                            value = protonUser,
                            onValueChange = { protonUser = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text(homeText("Proton OpenVPN username", "نام کاربری OpenVPN پروتون")) },
                        )
                        OutlinedTextField(
                            value = protonPass,
                            onValueChange = { protonPass = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text(homeText("Proton OpenVPN password", "رمز OpenVPN پروتون")) },
                            visualTransformation = PasswordVisualTransformation(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PowButton(
                                text = homeText("Save account", "ذخیرهٔ حساب"),
                                enabled = protonUser.isNotBlank() && protonPass.isNotBlank(),
                                accent = accent, filled = true,
                                modifier = Modifier.weight(1f),
                            ) {
                                personalSettings = personalSettings.copy(
                                    protonUsername = protonUser.trim(),
                                    protonPassword = protonPass,
                                )
                                personalStore.save(personalSettings)
                                result = homeTextFor(
                                    persian, "Proton account saved on this phone",
                                    "حساب پروتون روی همین گوشی ذخیره شد",
                                )
                            }
                            PowButton(
                                text = if (protonTcp) "TCP" else "UDP",
                                enabled = true, accent = accent, filled = false,
                                modifier = Modifier.weight(1f),
                            ) { protonTcp = !protonTcp }
                            PowButton(
                                text = if (protonFreeOnly) {
                                    homeText("Free only", "فقط رایگان")
                                } else {
                                    homeText("All servers", "همهٔ سرورها")
                                },
                                enabled = true, accent = accent, filled = false,
                                modifier = Modifier.weight(1f),
                            ) { protonFreeOnly = !protonFreeOnly }
                        }
                        OutlinedTextField(
                            value = protonSearch,
                            onValueChange = { protonSearch = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text(homeText("Search country / city / server", "جستجوی کشور / شهر / سرور")) },
                        )
                        LazyColumn(modifier = Modifier.fillMaxWidth().height(320.dp)) {
                            items(shown, key = { it.hostname + it.name }) { server ->
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable {
                                            if (protonUser.isBlank() || protonPass.isBlank()) {
                                                result = homeTextFor(
                                                    persian,
                                                    "Enter your Proton OpenVPN username/password first",
                                                    "اول نام کاربری و رمز OpenVPN پروتون رو وارد کن",
                                                )
                                            } else {
                                                personalSettings = personalSettings.copy(
                                                    protonUsername = protonUser.trim(),
                                                    protonPassword = protonPass,
                                                )
                                                personalStore.save(personalSettings)
                                                val profile = ProtonOpenVpnCatalog.profile(
                                                    server,
                                                    if (protonTcp) "tcp" else "udp",
                                                    protonUser.trim(), protonPass,
                                                )
                                                profileStore.importProfiles(listOf(profile))
                                                profileStore.selectPersonal(profile.id)
                                                libraryTick++
                                                result = homeTextFor(
                                                    persian,
                                                    "Selected: ${profile.name} — connect from OpenVPN tab",
                                                    "انتخاب شد: ${profile.name} — از تب OpenVPN وصل شو",
                                                )
                                            }
                                        }
                                        .padding(vertical = 8.dp),
                                ) {
                                    Text(
                                        "${server.country} · ${server.city} · ${server.name}" +
                                            if (server.free) " · Free" else " · Plus",
                                        color = YosraColors.TextPrimary,
                                        fontSize = 13.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!openVpn) {
                PersonalSection(
                    title = homeText("AmneziaWG obfuscation", "مبهم‌سازی AmneziaWG"),
                    summary = if (personalSettings.amneziaJunkEnabled) {
                        homeText("AmneziaWG obfuscation ON", "مبهم‌سازی AmneziaWG روشن است")
                    } else {
                        homeText("AmneziaWG obfuscation OFF", "مبهم‌سازی AmneziaWG خاموش است")
                    },
                    accent = accent,
                ) {
                    PowSwitchRow(
                        icon = Icons.Outlined.Bolt,
                        title = homeText("AmneziaWG obfuscation", "مبهم‌سازی AmneziaWG"),
                        subtitle = homeText(
                            "ON by default — this is how Amnezia is activated: turn this switch on, " +
                                "then connect your WireGuard profile. Junk packets before the handshake " +
                                "let a plain config connect through the AmneziaWG engine on filtered " +
                                "networks. AmneziaWG configs always use their own parameters.",
                            "به‌صورت پیش‌فرض روشن است — فعال کردن Amnezia همین است: این کلید را روشن کن " +
                                "و بعد پروفایل WireGuard را وصل کن. بسته‌های اضافی قبل از هندشیک می‌گذارند " +
                                "کانفیگ ساده روی شبکهٔ فیلترشده با موتور AmneziaWG وصل شود. کانفیگ‌های " +
                                "AmneziaWG همیشه پارامترهای خودشان را دارند.",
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
                            if (personalSettings.amneziaJunkEnabled) {
                                homeText(
                                    "AmneziaWG is ON (Jc=${personalSettings.junkCount} " +
                                        "Jmin=${personalSettings.junkMinSize} " +
                                        "Jmax=${personalSettings.junkMaxSize}). Connecting a " +
                                        "WireGuard profile uses it automatically.",
                                    "AmneziaWG روشن است (Jc=${personalSettings.junkCount} " +
                                        "Jmin=${personalSettings.junkMinSize} " +
                                        "Jmax=${personalSettings.junkMaxSize}). اتصال پروفایل " +
                                        "WireGuard خودکار از آن استفاده می‌کند.",
                                )
                            } else {
                                homeText(
                                    "AmneziaWG is OFF. Plain WireGuard may be dropped on filtered networks.",
                                    "AmneziaWG خاموش است. وایرگارد ساده روی شبکهٔ فیلترشده ممکن است قطع شود.",
                                )
                            },
                        )
                    }
                    if (personalSettings.amneziaJunkEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = PowPad, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PersonalIntField("Jc", personalSettings.junkCount, 1..128, Modifier.weight(1f)) { v ->
                                personalSettings = personalSettings.copy(junkCount = v)
                                personalStore.save(personalSettings)
                            }
                            PersonalIntField("Jmin", personalSettings.junkMinSize, 1..1280, Modifier.weight(1f)) { v ->
                                personalSettings = personalSettings.copy(junkMinSize = v)
                                personalStore.save(personalSettings)
                            }
                            PersonalIntField("Jmax", personalSettings.junkMaxSize, 1..1280, Modifier.weight(1f)) { v ->
                                personalSettings = personalSettings.copy(junkMaxSize = v)
                                personalStore.save(personalSettings)
                            }
                        }
                    }
                }
            }
        }
    }

    if (pasteVisible) {
        AlertDialog(
            onDismissRequest = { pasteVisible = false },
            title = {
                Text(
                    if (openVpn) {
                        homeText("Paste OpenVPN config", "متن کانفیگ OpenVPN رو بچسبون")
                    } else {
                        homeText("Paste WireGuard config", "متن کانفیگ WireGuard رو بچسبون")
                    },
                )
            },
            text = {
                OutlinedTextField(
                    value = pasteText,
                    onValueChange = { pasteText = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 6,
                    maxLines = 12,
                    placeholder = {
                        Text(if (openVpn) "client\nremote ..." else "[Interface]\nPrivateKey = ...")
                    },
                )
            },
            confirmButton = {
                TextButton({
                    importText(pasteText)
                    pasteText = ""
                    pasteVisible = false
                }) { Text(homeText("Import", "وارد کن")) }
            },
            dismissButton = {
                TextButton({ pasteVisible = false }) { Text(homeText("Cancel", "انصراف")) }
            },
        )
    }
    if (pendingText != null) {
        AlertDialog(
            onDismissRequest = { pendingText = null },
            title = { Text(homeText("OpenVPN sign-in", "ورود OpenVPN")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        homeText(
                            "For Proton: use the OpenVPN username and password from your account " +
                                "downloads page — they are different from your account login. " +
                                "Stored only on this phone.",
                            "برای پروتون: نام کاربری و رمز OpenVPN رو از صفحهٔ دانلود حسابت بردار — " +
                                "با رمز ورود به حساب فرق دارن. فقط روی همین گوشی ذخیره می‌شن.",
                        ),
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(homeText("Username", "نام کاربری")) },
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(homeText("Password", "رمز")) },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                TextButton({
                    val pending = pendingText.orEmpty()
                    pendingText = null
                    importOpenVpn(pending, username.trim(), password)
                    password = ""
                }) { Text(homeText("Import", "وارد کن")) }
            },
            dismissButton = {
                TextButton({ pendingText = null }) { Text(homeText("Cancel", "انصراف")) }
            },
        )
    }
}

@Composable
private fun PersonalSection(
    title: String,
    summary: String,
    accent: Color,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.04f), PowShape)
            .border(1.dp, accent.copy(alpha = 0.35f), PowShape)
            .padding(vertical = 8.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = PowPad, vertical = 4.dp)) {
            Text(
                title,
                color = YosraColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                homeLatinDigits(summary),
                color = YosraColors.TextSecondary,
                fontSize = 11.5.sp,
                maxLines = 2,
            )
        }
        content()
    }
}

@Composable
private fun PersonalIntField(
    label: String,
    value: Int,
    range: IntRange,
    modifier: Modifier = Modifier,
    onValid: (Int) -> Unit,
) {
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
