package com.yosra.vpn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yosra.vpn.engine.EngineMode
import com.yosra.vpn.engine.pow.OfficialAetherCore
import com.yosra.vpn.engine.pow.PowEngineSettings
import com.yosra.vpn.engine.pow.PowEngineStore
import com.yosra.vpn.settings.SniCatalog
import com.yosra.vpn.settings.SniCatalogStore
import com.yosra.vpn.ui.theme.YosraColors

@Composable
internal fun SniScannerScreen(engine: EngineMode, onMenuClick: () -> Unit) {
    val context = LocalContext.current
    when (engine) {
        EngineMode.Yosra_POW -> {
            val store = remember(context) { PowEngineStore.get(context) }
            val settings by store.settings.collectAsStateWithLifecycle()
            SniCatalogPage(engine, "EoW", settings.masqueH2Sni, onMenuClick) { name ->
                store.save(store.snapshot().copy(masqueH2Sni = name))
            }
        }
        EngineMode.TOR_WEBTUNNEL -> SniCatalogPage(engine, "Tor", null, onMenuClick)
        EngineMode.XRAY_CF, EngineMode.OPENVPN, EngineMode.WIREGUARD -> Unit
    }
}

@Composable
private fun SniCatalogPage(
    engine: EngineMode,
    engineLabel: String,
    applied: String?,
    onMenuClick: () -> Unit,
    onApply: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val catalog = remember(context) { SniCatalogStore.get(context) }
    val manual by catalog.manual.collectAsStateWithLifecycle()
    val direction = if (LocalHomePersian.current) LayoutDirection.Rtl else LayoutDirection.Ltr
    val accent = YosraColors.DisconnectedBlue
    val outline = accent.copy(alpha = 0.19f)
    val panel = RoundedCornerShape(17.dp)
    var pending by rememberSaveable(engine, applied) { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var addVisible by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val selected = pending ?: applied
    val filtered = remember(query, manual) {
        val search = query.trim()
        (SniCatalog.initial + manual).filter { it.contains(search, ignoreCase = true) }
    }
    LaunchedEffect(query) { listState.scrollToItem(0) }
    val selectedLabel = when (selected) {
        null -> homeText("No domain selected", "دامنه‌ای انتخاب نشده")
        PowEngineSettings.MASQUE_SNI_AUTO -> homeText("Automatic", "خودکار")
        else -> selected
    }

    CompositionLocalProvider(
        LocalLayoutDirection provides direction,
        LocalTextStyle provides homeLocalizedTextStyle().copy(textAlign = TextAlign.Start),
    ) {
        ToolPageBackground(accent) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 600.dp).fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ToolPageHeader(
                        title = "SNI Scanner",
                        subtitle = homeText("Choose a connection name · $engineLabel", "انتخاب نام اتصال · ${homeLtr(engineLabel)}"),
                        icon = Icons.Outlined.Dns,
                        accent = accent,
                        onMenuClick = onMenuClick,
                        navigationDescription = homeText("Open navigation", "باز کردن منو"),
                    )
                    Column(
                        Modifier.fillMaxWidth().background(ToolCardBrush, panel).border(1.dp, outline, panel)
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            SettingsRowIcon(Icons.Outlined.Dns, enabled = false)
                            Text(
                                homeText("Selected SNI", "SNI انتخاب‌شده"),
                                modifier = Modifier.weight(1f),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 22.sp,
                                color = YosraColors.TextPrimary,
                            )
                            if (engine.isPow && selected != PowEngineSettings.MASQUE_SNI_AUTO) {
                                TextButton(onClick = { pending = PowEngineSettings.MASQUE_SNI_AUTO }) {
                                    Text(homeText("Automatic", "خودکار"), color = accent, fontSize = 12.sp)
                                }
                            }
                        }
                        Text(
                            text = if (selected == null || selected == PowEngineSettings.MASQUE_SNI_AUTO) selectedLabel else homeLtr(selectedLabel),
                            color = YosraColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            when {
                                engine == EngineMode.TOR_WEBTUNNEL ->
                                    homeText("Tor uses the hostname of its bridge.", "Tor از نام میزبان پل خودش استفاده می‌کند.")
                                selected == PowEngineSettings.MASQUE_SNI_AUTO ->
                                    homeText(
                                        "Automatic means this list, in order: " +
                                            OfficialAetherCore.AUTO_SNI_LIST.joinToString(", "),
                                        "خودکار یعنی همین فهرست به همین ترتیب: " +
                                            homeLtr(OfficialAetherCore.AUTO_SNI_LIST.joinToString(", ")),
                                    )
                                else ->
                                    homeText(
                                        "Manual choice: exactly this name is used, nothing else. Applies to the next EoW connection.",
                                        "انتخاب دستی: دقیقاً همین نام استفاده می‌شود و هیچ نام دیگری نه. در اتصال بعدی EoW اعمال می‌شود.",
                                    )
                            },
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = YosraColors.TextSecondary,
                        )
                        Button(
                            onClick = {
                                pending?.let { onApply?.invoke(it) }
                                pending = null
                            },
                            enabled = onApply != null && pending != null && pending != applied,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                            shape = RoundedCornerShape(13.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF071523)),
                        ) {
                            Icon(Icons.Outlined.Check, null, Modifier.size(16.dp))
                            Text(
                                homeText("Apply to $engineLabel", "اعمال روی موتور ${homeLtr(engineLabel)}"),
                                modifier = Modifier.padding(start = 7.dp),
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                            )
                        }
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Default, textDirection = TextDirection.Ltr),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                        placeholder = { Text(homeText("Search domains", "جست‌وجوی دامنه"), color = YosraColors.TextSecondary) },
                        leadingIcon = { Icon(Icons.Outlined.Search, null, tint = YosraColors.TextSecondary) },
                        trailingIcon = if (query.isBlank()) null else {
                            {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Outlined.Close, homeText("Clear search", "پاک کردن جست‌وجو"), tint = YosraColors.TextSecondary)
                                }
                            }
                        },
                        colors = sniFieldColors(accent),
                    )
                    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(homeText("Domains", "فهرست دامنه‌ها"), color = YosraColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(homeText("${filtered.size} domains", "${filtered.size} دامنه"), color = YosraColors.TextSecondary, fontSize = 12.sp)
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().weight(1f).clip(panel)
                            .background(YosraColors.SettingsSurface).border(1.dp, outline, panel).selectableGroup(),
                    ) {
                        if (filtered.isEmpty()) {
                            item {
                                Text(
                                    homeText("No matching domains", "دامنه‌ای پیدا نشد"),
                                    modifier = Modifier.padding(16.dp),
                                    color = YosraColors.TextSecondary,
                                    fontSize = 13.sp,
                                )
                            }
                        }
                        items(filtered, key = { it }) { name ->
                            val remove: (() -> Unit)? = if (name in manual) {
                                {
                                    catalog.remove(name)
                                    if (pending == name) pending = null
                                }
                            } else null
                            SniDomainRow(name, selected == name, accent, onSelect = { pending = name }, onRemove = remove)
                            HorizontalDivider(color = YosraColors.TextSecondary.copy(alpha = 0.10f))
                        }
                    }
                    OutlinedButton(
                        onClick = { addVisible = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = accent),
                    ) {
                        Icon(Icons.Outlined.Add, null, Modifier.size(17.dp))
                        Text(homeText("Add SNI", "افزودن SNI"), Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
        if (addVisible) {
            SniAddSheet(accent, onDismiss = { addVisible = false }) { raw ->
                val added = catalog.add(raw)
                if (added > 0) query = ""
                added
            }
        }
    }
}

@Composable
private fun SniDomainRow(
    name: String,
    selected: Boolean,
    accent: Color,
    onSelect: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 46.dp)
            .background(if (selected) accent.copy(alpha = 0.12f) else Color.Transparent)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .padding(start = 12.dp, end = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = accent, unselectedColor = YosraColors.TextSecondary),
        )
        Text(
            text = name,
            modifier = Modifier.weight(1f).padding(vertical = 7.dp),
            color = if (selected) accent else YosraColors.TextPrimary,
            fontSize = 14.sp,
            style = LocalTextStyle.current.copy(
                fontFamily = FontFamily.Default,
                textDirection = TextDirection.Ltr,
                textAlign = if (LocalHomePersian.current) TextAlign.Right else TextAlign.Left,
            ),
        )
        if (onRemove != null) {
            IconButton(onClick = onRemove) {
                Icon(Icons.Outlined.DeleteOutline, homeText("Remove $name", "حذف ${homeLtr(name)}"), tint = YosraColors.TextSecondary)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SniAddSheet(accent: Color, onDismiss: () -> Unit, onAdd: (String) -> Int) {
    var draft by rememberSaveable { mutableStateOf("") }
    var nothingAdded by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = YosraColors.SettingsSurface) {
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text(homeText("Add SNI", "افزودن SNI"), color = YosraColors.TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text(
                homeText("Type or paste one domain per line.", "دامنه‌ها را بنویسید یا بچسبانید. هر دامنه در یک خط."),
                color = YosraColors.TextSecondary,
                fontSize = 13.sp,
            )
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it; nothingAdded = false },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Default, textDirection = TextDirection.Ltr),
                    placeholder = { Text("example.com", color = YosraColors.TextSecondary) },
                    colors = sniFieldColors(accent),
                )
            }
            if (nothingAdded) {
                Text(
                    homeText("Enter a valid domain that is new to the list.", "یک دامنهٔ معتبر وارد کنید که در فهرست نباشد."),
                    color = YosraColors.TextSecondary,
                    fontSize = 12.sp,
                )
            }
            Button(
                onClick = { if (onAdd(draft) > 0) onDismiss() else nothingAdded = true },
                enabled = draft.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF071523)),
            ) {
                Text(homeText("Add to list", "افزودن به فهرست"))
            }
        }
    }
}

@Composable
private fun sniFieldColors(accent: Color) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = YosraColors.TextPrimary,
    unfocusedTextColor = YosraColors.TextPrimary,
    cursorColor = accent,
    focusedBorderColor = accent,
    unfocusedBorderColor = YosraColors.TextSecondary.copy(alpha = 0.32f),
)
