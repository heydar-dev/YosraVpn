// YosraVpn main screen.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import java.util.Locale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.KeyboardDoubleArrowDown
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material3.Icon
import com.yosra.vpn.core.ConnectionState
import com.yosra.vpn.core.VpnController
import com.yosra.vpn.engine.EngineModeStore
import com.yosra.vpn.engine.pow.PowEngineStore
import com.yosra.vpn.engine.pow.PowRegions
import com.yosra.vpn.engine.personal.PersonalEngineStore
import com.yosra.vpn.engine.tor.TorEngineStore
import com.yosra.vpn.engine.tor.TorExitCountry
import com.yosra.vpn.profiles.ProfileStore
import com.yosra.vpn.profiles.ProfileLatencyCache
import com.yosra.vpn.profiles.CountryMetadata
import com.yosra.vpn.profiles.ProfileCountryRepository
import com.yosra.vpn.profiles.ProfileEndpoint
import com.yosra.vpn.profiles.ProxyProfile
import com.yosra.vpn.settings.AdvancedSettingsStore
import com.yosra.vpn.settings.BatterySettingsStore
import com.yosra.vpn.ui.theme.AppTheme
import com.yosra.vpn.ui.theme.styleTokens
import com.yosra.vpn.ui.theme.YosraColors
import com.yosra.vpn.ui.theme.YosraVpnTheme
import com.yosra.vpn.ui.theme.colorsFor
import com.yosra.vpn.ui.theme.neonDp
import com.yosra.vpn.ui.theme.orDefault
import com.yosra.vpn.update.AppRelease
import com.yosra.vpn.update.AppUpdateManager
import com.yosra.vpn.update.UpdateCheckResult
import com.yosra.vpn.update.UpdateUiState
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlin.math.abs

@Composable
fun MainScreen(
    state: ConnectionState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onSwitchProfile: () -> Unit,
    onMinimize: () -> Unit,
    onCloseApp: () -> Unit,
) {
    val context = LocalContext.current
    val profileStore = remember(context) { ProfileStore(context) }
    val profileLatencyCache = remember(context) { ProfileLatencyCache(context) }
    val countryRepository = remember(context) { ProfileCountryRepository.get(context) }
    val advancedSettings = remember(context) { AdvancedSettingsStore(context) }
    val batteryStore = remember(context) { BatterySettingsStore.get(context) }
    val batterySettings by batteryStore.settings.collectAsStateWithLifecycle()
    val engineModeStore = remember(context) { EngineModeStore.get(context) }
    val engineMode by engineModeStore.mode.collectAsStateWithLifecycle()
    val torEngineStore = remember(context) { TorEngineStore.get(context) }
    val torSettings by torEngineStore.settings.collectAsStateWithLifecycle()
    val powEngineStore = remember(context) { PowEngineStore.get(context) }
    val powSettings by powEngineStore.settings.collectAsStateWithLifecycle()
    val personalEngineStore = remember(context) { PersonalEngineStore.get(context) }
    val personalSettings by personalEngineStore.settings.collectAsStateWithLifecycle()
    val sniMakerController = remember(context.applicationContext) { SniMakerController(context) }
    val routeSpeedTestController = remember(context.applicationContext) { RouteSpeedTestController.get(context) }
    val updateManager = remember(context.applicationContext) { AppUpdateManager(context.applicationContext) }
    var selectedDestination by rememberSaveable { mutableStateOf(DrawerDestination.HOME) }
    var themeEditorEnabled by remember { mutableStateOf(false) }
    var openThemeEditor by remember { mutableStateOf(false) }
    // Where Back from PoW settings returns: Settings when opened from there, else the dashboard.
    var powSettingsBack by rememberSaveable { mutableStateOf(DrawerDestination.SETTINGS) }
    var torSettingsBack by rememberSaveable { mutableStateOf(DrawerDestination.SETTINGS) }
    var xraySettingsBack by rememberSaveable { mutableStateOf(DrawerDestination.SETTINGS) }
    var personalSettingsBack by rememberSaveable { mutableStateOf(DrawerDestination.HOME) }
    var connectFlowVisible by remember { mutableStateOf(false) }
    val languageStore = remember(context) { LanguageStore.get(context) }
    val selectedLanguage by languageStore.language.collectAsStateWithLifecycle()
    val settingsRevision by com.yosra.vpn.settings.SettingsBackup.revision.collectAsStateWithLifecycle()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    val homeRemoteFocus = remember { HomeRemoteFocus() }
    val drawerOpen = drawerState.currentValue == DrawerValue.Open ||
        drawerState.targetValue == DrawerValue.Open
    var drawerWidthPx by remember { mutableIntStateOf(0) }
    var homeMotionEnabled by remember { mutableStateOf(true) }
    var homeProfile by remember { mutableStateOf(profileStore.selectedProfile()) }
    var homeCountry by remember { mutableStateOf(homeProfile.country) }
    var homeConfigsVisible by remember { mutableStateOf(false) }
    var homeTorCountriesVisible by remember { mutableStateOf(false) }
    var homePowCountriesVisible by remember { mutableStateOf(false) }
    var homeXrayCountriesVisible by remember { mutableStateOf(false) }
    var homeProtonCountriesVisible by remember { mutableStateOf(false) }
    var pendingHomeChange by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var protonNoAccountVisible by remember { mutableStateOf(false) }
    val homeScope = rememberCoroutineScope()
    var homeConfigsLibrary by remember { mutableStateOf(profileStore.snapshot()) }
    var homeConfigLatencies by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var updateState by remember { mutableStateOf<UpdateUiState>(UpdateUiState.Idle) }
    var updateDialogVisible by remember { mutableStateOf(false) }
    var awaitingDownloadPermission by remember { mutableStateOf<AppRelease?>(null) }
    var pendingInstallRelease by remember { mutableStateOf<AppRelease?>(null) }
    var pendingReadyInstall by remember { mutableStateOf<UpdateUiState.Ready?>(null) }
    var installPermissionExplained by remember { mutableStateOf(false) }
    var backPromptVisible by remember { mutableStateOf(false) }
    var backPromptConnected by remember { mutableStateOf(false) }

    val guardedConnect: () -> Unit = {
        if (engineMode.isOpenVpn &&
            (personalSettings.protonUsername.isBlank() ||
                personalSettings.protonPassword.isBlank())
        ) {
            protonNoAccountVisible = true
        } else {
            onConnect()
        }
    }

    suspend fun performUpdateCheck() {
        updateState = UpdateUiState.Checking
        updateState = try {
            when (val result = updateManager.checkForUpdate()) {
                UpdateCheckResult.Current -> UpdateUiState.UpToDate
                is UpdateCheckResult.Available -> {
                    updateDialogVisible = true
                    UpdateUiState.Available(result.release)
                }
            }
        } catch (error: Throwable) {
            UpdateUiState.Error(error.message ?: "Could not check GitHub Releases")
        }
    }

    DisposableEffect(sniMakerController) {
        onDispose {
            sniMakerController.close()
        }
    }
    LaunchedEffect(updateManager) {
        performUpdateCheck()
    }
    val openDrawer: () -> Unit = { drawerScope.launch { drawerState.open() } }
    val closeDrawer: () -> Unit = { drawerScope.launch { drawerState.close() } }
    val checkForUpdates: () -> Unit = {
        if (updateState != UpdateUiState.Checking && updateState !is UpdateUiState.Downloading) {
            drawerScope.launch { performUpdateCheck() }
        }
    }
    fun downloadUpdate(release: AppRelease) {
        if (updateState !is UpdateUiState.Downloading) {
            drawerScope.launch {
                updateDialogVisible = true
                updateState = UpdateUiState.Downloading(release, 0)
                updateState = try {
                    val apkUri = updateManager.downloadUpdate(release) { progress ->
                        updateState = UpdateUiState.Downloading(release, progress)
                    }
                    UpdateUiState.Ready(
                        release,
                        apkUri,
                        "Update downloaded and verified. Tap Install to continue.",
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    UpdateUiState.Error(error.message ?: "The update could not be downloaded", release)
                }
            }
        }
    }
    // All permissions the install needs are asked for up front, in order:
    // notifications (download progress, Android 13+; optional, denial only
    // hides the progress notification) and then the system "install unknown
    // apps" grant for this app. Download/install only start once the install
    // grant is in place; returning from the settings page re-checks and
    // continues automatically.
    val installPermissionSettings = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val ready = pendingReadyInstall
        val release = pendingInstallRelease
        pendingReadyInstall = null
        pendingInstallRelease = null
        when {
            updateManager.canInstallPackages() -> {
                installPermissionExplained = false
                when {
                    ready != null -> {
                        updateState = ready
                        runCatching { updateManager.openInstaller(ready.apkUri) }
                            .onFailure {
                                updateState = ready.copy(
                                    message = "The installer could not open this APK. Open it from Downloads.",
                                )
                            }
                    }
                    release != null -> downloadUpdate(release)
                }
            }
            ready != null -> updateState = ready.copy(
                message = "Install permission was not granted, so the update was not installed.",
            )
            release != null -> updateState = UpdateUiState.Error(
                "Install permission was not granted, so the update was not downloaded.",
                release,
            )
        }
    }
    fun requestInstallPermission(release: AppRelease?, ready: UpdateUiState.Ready?) {
        pendingInstallRelease = release
        pendingReadyInstall = ready
        updateDialogVisible = true
        if (!installPermissionExplained) {
            // Explain first in the app's own language; the next tap opens the
            // Android settings page for this app's install permission.
            installPermissionExplained = true
            updateState = if (ready != null) {
                ready.copy(message = "Allow installs from this app; the installer will open when you return.")
            } else {
                UpdateUiState.Error(
                    "Allow installs from this app; the installer will open when you return.",
                    release,
                )
            }
        } else {
            runCatching { installPermissionSettings.launch(updateManager.installPermissionSettingsIntent()) }
                .onFailure {
                    updateState = UpdateUiState.Error(
                        "Android installer is unavailable",
                        release ?: ready?.release,
                    )
                }
        }
    }
    fun beginUpdateAfterPermissions(release: AppRelease) {
        if (updateManager.canInstallPackages()) {
            installPermissionExplained = false
            downloadUpdate(release)
        } else {
            requestInstallPermission(release, null)
        }
    }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        val release = awaitingDownloadPermission
        awaitingDownloadPermission = null
        // Denied notifications never block the update; progress stays in-app.
        if (release != null) beginUpdateAfterPermissions(release)
    }
    val beginUpdate: (AppRelease) -> Unit = { release ->
        if (awaitingDownloadPermission == null && updateState !is UpdateUiState.Downloading) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                awaitingDownloadPermission = release
                updateDialogVisible = true
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                beginUpdateAfterPermissions(release)
            }
        }
    }

    
    
    
    
    LaunchedEffect(drawerState, drawerWidthPx) {
        if (drawerWidthPx <= 0) return@LaunchedEffect
        var closedOffset = Float.NaN
        snapshotFlow {
            DrawerMotionSnapshot(
                offset = drawerState.currentOffset,
                currentValue = drawerState.currentValue,
                targetValue = drawerState.targetValue,
                animationRunning = drawerState.isAnimationRunning,
            )
        }.collect { snapshot ->
            if (!snapshot.offset.isFinite()) return@collect
            val semanticallyClosed =
                snapshot.currentValue == DrawerValue.Closed &&
                    snapshot.targetValue == DrawerValue.Closed &&
                    !snapshot.animationRunning
            if (closedOffset.isNaN() && semanticallyClosed) {
                closedOffset = snapshot.offset
            }
            val fullyClosed =
                semanticallyClosed &&
                    !closedOffset.isNaN() &&
                    abs(snapshot.offset - closedOffset) <= DRAWER_CLOSED_EPSILON_PX
            if (homeMotionEnabled != fullyClosed) homeMotionEnabled = fullyClosed
        }
    }

    LaunchedEffect(engineMode, selectedDestination) {
        if (!selectedDestination.visibleFor(engineMode)) {
            selectedDestination = when (selectedDestination) {
                DrawerDestination.ADVANCED_SETTINGS,
                DrawerDestination.POW_SETTINGS,
                DrawerDestination.TOR_SETTINGS,
                DrawerDestination.OPENVPN_SETTINGS,
                DrawerDestination.WIREGUARD_SETTINGS -> DrawerDestination.SETTINGS
                else -> DrawerDestination.HOME
            }
        }
        if (engineMode.isXray || engineMode.isPersonal) {
            homeTorCountriesVisible = false
            homePowCountriesVisible = false
            if (engineMode.isPersonal) homeXrayCountriesVisible = false
            if (!engineMode.isOpenVpn) homeProtonCountriesVisible = false
        } else {
            homeConfigsVisible = false
            homeXrayCountriesVisible = false
            if (engineMode.isTor) homePowCountriesVisible = false else homeTorCountriesVisible = false
        }
    }
    BackHandler(enabled = drawerState.isOpen) { closeDrawer() }
    BackHandler(enabled = drawerState.isClosed && selectedDestination != DrawerDestination.HOME) {
        selectedDestination = if (
            selectedDestination == DrawerDestination.POW_SETTINGS
        ) {
            powSettingsBack
        } else if (selectedDestination == DrawerDestination.TOR_SETTINGS) {
            torSettingsBack
        } else if (selectedDestination == DrawerDestination.ADVANCED_SETTINGS) {
            xraySettingsBack
        } else if (
            selectedDestination == DrawerDestination.OPENVPN_SETTINGS ||
            selectedDestination == DrawerDestination.WIREGUARD_SETTINGS
        ) {
            personalSettingsBack
        } else {
            DrawerDestination.HOME
        }
    }
    BackHandler(
        enabled = drawerState.isClosed &&
            selectedDestination == DrawerDestination.HOME &&
            !homeConfigsVisible &&
            !homeTorCountriesVisible &&
            !homePowCountriesVisible &&
            !homeXrayCountriesVisible &&
            !homeProtonCountriesVisible &&
            !updateDialogVisible,
    ) {
        val connected = state == ConnectionState.CONNECTED
        if (backPromptVisible && backPromptConnected == connected) {
            backPromptVisible = false
            if (connected) onMinimize() else onCloseApp()
        } else {
            backPromptConnected = connected
            backPromptVisible = true
        }
    }

    LaunchedEffect(backPromptVisible, backPromptConnected) {
        if (backPromptVisible) {
            delay(DOUBLE_BACK_WINDOW_MS)
            backPromptVisible = false
        }
    }

    LaunchedEffect(settingsRevision) {
        if (settingsRevision == 0) return@LaunchedEffect
        homeConfigsLibrary = profileStore.snapshot()
    }

    LaunchedEffect(selectedDestination, state, settingsRevision, engineMode, personalSettings) {
        val nextProfile = if (state == ConnectionState.CONNECTED) {
            profileStore.activeProfile() ?: profileStore.selectedProfile()
        } else if (engineMode.isPersonal) {
            profileStore.selectedPersonalProfile(engineMode.isOpenVpn)
                ?: profileStore.selectedProfile()
        } else {
            profileStore.selectedProfile()
        }
        homeProfile = nextProfile
        homeCountry = nextProfile.country
        val settings = advancedSettings.snapshot().validated()
        val endpoint = if (state == ConnectionState.CONNECTED) {
            profileStore.activeEndpoint()
        } else {
            null
        } ?: ProfileEndpoint(settings.primaryAddress, settings.primaryPort)
        homeCountry = if (engineMode.isOpenVpn) {
            // Proton country comes from the chosen catalog country,
            // never geoip on some endpoint (that reported US for Auto).
            val chosen = personalSettings.protonCountry
            val code = com.yosra.vpn.profiles.ProtonOpenVpnCatalog
                .servers(context)
                .firstOrNull { it.country == chosen }?.countryCode
            if (code.isNullOrBlank()) {
                com.yosra.vpn.profiles.CountryMetadata.UNKNOWN
            } else {
                com.yosra.vpn.profiles.CountryMetadata.resolve(code, chosen)
            }
        } else if (engineMode.isPersonal) {
            nextProfile.country
        } else {
            countryRepository.resolve(nextProfile, endpoint).country
        }
    }

    LaunchedEffect(drawerState.currentValue, selectedDestination, engineMode) {
        if (drawerState.currentValue != DrawerValue.Closed) return@LaunchedEffect
        if (selectedDestination != DrawerDestination.HOME) return@LaunchedEffect
        if (!KeyboardNavigationState.value) return@LaunchedEffect
        val guide = HomeGuideStore.get(context)
        if (
            HomeGuide.step(
                engineSeen = guide.engineSeen(),
                countrySeen = guide.countrySeen(),
                torMode = engineMode.isTor || engineMode.isPow,
                drawerOpen = false,
            ) != null
        ) {
            return@LaunchedEffect
        }
        delay(80)
        runCatching { homeRemoteFocus.connect.requestFocus() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = true,
        scrimColor = Color.Black.copy(alpha = 0.66f * YosraColors.DrawerSurface.orDefault(Color.Black).alpha),
        drawerContent = {
            AppDrawer(
                selectedDestination = selectedDestination,
                selectedLanguage = selectedLanguage,
                drawerOpen = drawerOpen,
                onDestinationSelected = {
                    if (it == DrawerDestination.POW_SETTINGS && selectedDestination != DrawerDestination.POW_SETTINGS) {
                        powSettingsBack = if (selectedDestination == DrawerDestination.SETTINGS) DrawerDestination.SETTINGS else DrawerDestination.HOME
                    }
                    if (it == DrawerDestination.ADVANCED_SETTINGS && selectedDestination != DrawerDestination.ADVANCED_SETTINGS) {
                        xraySettingsBack = if (selectedDestination == DrawerDestination.SETTINGS) DrawerDestination.SETTINGS else DrawerDestination.HOME
                    }
                    if (it == DrawerDestination.TOR_SETTINGS && selectedDestination != DrawerDestination.TOR_SETTINGS) {
                        torSettingsBack = if (selectedDestination == DrawerDestination.SETTINGS) DrawerDestination.SETTINGS else DrawerDestination.HOME
                    }
                    if (
                        (it == DrawerDestination.OPENVPN_SETTINGS ||
                            it == DrawerDestination.WIREGUARD_SETTINGS) &&
                        selectedDestination != it
                    ) {
                        personalSettingsBack = if (selectedDestination == DrawerDestination.SETTINGS) DrawerDestination.SETTINGS else DrawerDestination.HOME
                    }
                    selectedDestination = it
                    closeDrawer()
                },
                onLanguageSelected = { language ->
                    languageStore.set(language)
                },
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.80f)
                    .widthIn(max = 340.dp)
                    .onSizeChanged { size ->
                        if (drawerWidthPx != size.width) drawerWidthPx = size.width
                    }
                    .padding(start = 6.dp, top = 7.dp, bottom = 7.dp),
            )
        },
    ) {
        CompositionLocalProvider(
            LocalHomePersian provides (selectedLanguage == DrawerLanguage.PERSIAN),
            LocalHomeRemoteFocus provides homeRemoteFocus,
            LocalDrawerOpen provides drawerOpen,
            LocalWideShell provides rememberWideShell(),
        ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when (selectedDestination) {
                DrawerDestination.CONFIGS -> when {
                    engineMode.isTor -> TorCountryScreen(onMenuClick = openDrawer)
                    engineMode.isPow -> PowCountryScreen(onMenuClick = openDrawer)
                    engineMode.isOpenVpn -> ProtonCountryScreen(onMenuClick = openDrawer)
                    else -> ConfigsScreen(
                        onMenuClick = openDrawer,
                        connectionState = state,
                        activeProfileId = if (state == ConnectionState.CONNECTED) profileStore.activeProfile()?.id else null,
                        activeEndpoint = if (state == ConnectionState.CONNECTED) profileStore.activeEndpoint() else null,
                        onSwitchProfile = onSwitchProfile,
                        personalKind = when {
                            engineMode.isOpenVpn -> PersonalKind.OPENVPN
                            engineMode.isWireGuard -> PersonalKind.WIREGUARD
                            else -> null
                        },
                    )
                }
                DrawerDestination.SNI_SCANNER -> SniScannerScreen(engineMode, onMenuClick = openDrawer)
                DrawerDestination.SNI_MAKER -> SniMakerScreen(
                    onMenuClick = openDrawer,
                    controller = sniMakerController,
                )
                DrawerDestination.ROUTE_SPEED_TEST -> RouteSpeedTestScreen(
                    controller = routeSpeedTestController,
                    onBackClick = { selectedDestination = DrawerDestination.HOME },
                )
                DrawerDestination.LIVE_LOGS -> LiveLogsScreen(onMenuClick = openDrawer)
                DrawerDestination.APP_BYPASS -> AppBypassScreen(onMenuClick = openDrawer)
                DrawerDestination.BATTERY -> BatteryManagementScreen(engineMode, onMenuClick = openDrawer)
                DrawerDestination.SETTINGS -> SettingsScreen(
                    onMenuClick = openDrawer,
                    themeEditorEnabled = themeEditorEnabled,
                    onEditTheme = {
                        themeEditorEnabled = true
                        openThemeEditor = true
                    },
                    onAdvancedSettingsClick = {
                        xraySettingsBack = DrawerDestination.SETTINGS
                        selectedDestination = DrawerDestination.ADVANCED_SETTINGS
                    },
                    onPowSettingsClick = {
                        powSettingsBack = DrawerDestination.SETTINGS
                        selectedDestination = DrawerDestination.POW_SETTINGS
                    },
                    onTorSettingsClick = {
                        torSettingsBack = DrawerDestination.SETTINGS
                        selectedDestination = DrawerDestination.TOR_SETTINGS
                    },
                    onPersonalSettingsClick = {
                        personalSettingsBack = DrawerDestination.SETTINGS
                        selectedDestination = if (engineMode.isOpenVpn) {
                            DrawerDestination.OPENVPN_SETTINGS
                        } else {
                            DrawerDestination.WIREGUARD_SETTINGS
                        }
                    },
                )
                DrawerDestination.ADVANCED_SETTINGS -> XraySettingsScreen(
                    onBack = { selectedDestination = xraySettingsBack },
                )
                DrawerDestination.POW_SETTINGS -> PowSettingsScreen(
                    onBack = { selectedDestination = powSettingsBack },
                    onOpenCountries = { selectedDestination = DrawerDestination.CONFIGS },
                )
                DrawerDestination.TOR_SETTINGS -> TorSettingsScreen(
                    onBack = { selectedDestination = torSettingsBack },
                )
                DrawerDestination.OPENVPN_SETTINGS -> OpenVpnSettingsScreen(
                    onBack = { selectedDestination = personalSettingsBack },
                    onManageConfigs = { selectedDestination = DrawerDestination.CONFIGS },
                )
                DrawerDestination.WIREGUARD_SETTINGS -> WireGuardSettingsScreen(
                    onBack = { selectedDestination = personalSettingsBack },
                    onManageConfigs = { selectedDestination = DrawerDestination.CONFIGS },
                )
                DrawerDestination.SUPPORT -> SupportScreen(
                    onMenuClick = openDrawer,
                    updateState = updateState,
                    onCheckForUpdate = checkForUpdates,
                    onUpdate = beginUpdate,
                )
                else -> HomeScreenContent(
                        state = state,
                        profile = if (homeCountry.isKnown) homeProfile.copy(country = homeCountry) else homeProfile,
                        motionEnabled = homeMotionEnabled && !batterySettings.staticHomeEffects,
                        onPrimaryAction = when (state) {
                            ConnectionState.CONNECTED -> onDisconnect
                            ConnectionState.CONNECTING -> onDisconnect
                            ConnectionState.DISCONNECTING -> ({})
                            ConnectionState.DISCONNECTED,
                            ConnectionState.ERROR -> guardedConnect
                        },
                        onMenuClick = openDrawer,
                        showProfileSelector = true,
                        onConfigClick = {
                            when {
                                engineMode.isTor -> homeTorCountriesVisible = true
                                engineMode.isPow -> homePowCountriesVisible = true
                                engineMode.isOpenVpn -> homeProtonCountriesVisible = true
                                engineMode.isPersonal -> {
                                    homeConfigsLibrary = profileStore.snapshot()
                                    homeConfigsVisible = true
                                }
                                else -> homeXrayCountriesVisible = true
                            }
                        },
                    )
            }
            if (selectedDestination == DrawerDestination.HOME) {
                ConnectProgressOverlay(
                    state = state,
                    engine = when {
                        engineMode.isTor -> ConnectOverlayEngine.TOR
                        engineMode.isPow -> ConnectOverlayEngine.POW
                        else -> ConnectOverlayEngine.GENERIC
                    },
                    onOpenDetails = when {
                        engineMode.isTor -> ({ connectFlowVisible = true })
                        engineMode.isPow -> ({ connectFlowVisible = true })
                        engineMode.isXray || engineMode.isPersonal -> ({ connectFlowVisible = true })
                        else -> null
                    },
                    onRetry = guardedConnect,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(WindowInsets.safeDrawing.asPaddingValues())
                        .padding(horizontal = 16.dp)
                        .padding(top = 58.dp)
                        .zIndex(30f),
                )
            }
            TorLiveFlowDialog(
                visible = connectFlowVisible && engineMode.isTor,
                onDismissRequest = { connectFlowVisible = false },
            )
            XrayLiveFlowDialog(
                visible = connectFlowVisible && (engineMode.isXray || engineMode.isPersonal),
                onDismissRequest = { connectFlowVisible = false },
            )
            PowLivePathDialog(
                visible = connectFlowVisible && engineMode.isPow,
                onDismissRequest = { connectFlowVisible = false },
            )
            if (engineMode.isXray) {
                ConnectRescueOverlay(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(WindowInsets.safeDrawing.asPaddingValues())
                        .padding(bottom = 12.dp)
                        .zIndex(20f),
                )
            }
            HomeConfigsDialog(
                visible = homeConfigsVisible && (engineMode.isXray || engineMode.isPersonal),
                library = if (engineMode.isPersonal) {
                    // No snapshot parse in composition (lag/crash on
                    // large lists): derive from the loaded library.
                    homeConfigsLibrary.copy(
                        selectedId = homeConfigsLibrary.customProfiles.firstOrNull {
                            it.id == homeConfigsLibrary.selectedId &&
                                (if (engineMode.isOpenVpn) {
                                    it.protocol == com.yosra.vpn.profiles.ProxyProtocol.OPENVPN
                                } else {
                                    it.protocol == com.yosra.vpn.profiles.ProxyProtocol.WIREGUARD ||
                                        it.protocol == com.yosra.vpn.profiles.ProxyProtocol.AMNEZIAWG
                                })
                        }?.id ?: homeConfigsLibrary.selectedId,
                    )
                } else {
                    homeConfigsLibrary
                },
                profilesOverride = if (engineMode.isPersonal) {
                    homeConfigsLibrary.customProfiles.filter { profile ->
                        if (engineMode.isOpenVpn) {
                            profile.protocol == com.yosra.vpn.profiles.ProxyProtocol.OPENVPN
                        } else {
                            profile.protocol == com.yosra.vpn.profiles.ProxyProtocol.WIREGUARD ||
                                profile.protocol == com.yosra.vpn.profiles.ProxyProtocol.AMNEZIAWG
                        }
                    }
                } else {
                    homeConfigsLibrary.allProfiles.filter { it.isXrayConfig }
                },
                titleOverride = when {
                    engineMode.isOpenVpn -> "OpenVPN"
                    engineMode.isWireGuard -> "WireGuard"
                    else -> null
                },
                activeProfileId = if (state == ConnectionState.CONNECTED) profileStore.activeProfile()?.id else null,
                latencies = homeConfigLatencies,
                onSelect = { profile ->
                    val selectionChanged = homeConfigsLibrary.selectedId != profile.id
                    val activeChanged = profileStore.activeProfile()?.id != profile.id
                    if (selectionChanged) {
                        homeConfigsLibrary = if (engineMode.isPersonal) {
                            profileStore.selectPersonal(profile.id)
                        } else {
                            profileStore.select(profile.id)
                        }
                        homeProfile = profile
                        homeCountry = profile.country
                    }
                    homeConfigsVisible = false
                    if (state == ConnectionState.CONNECTED && activeChanged) onSwitchProfile()
                },
                onManage = {
                    homeConfigsVisible = false
                    selectedDestination = DrawerDestination.CONFIGS
                },
                onDismissRequest = { homeConfigsVisible = false },
            )
            if (protonNoAccountVisible) {
                ProtonNoAccountDialog(
                    onGoToAccountSettings = {
                        protonNoAccountVisible = false
                        personalSettingsBack = DrawerDestination.HOME
                        selectedDestination = DrawerDestination.OPENVPN_SETTINGS
                    },
                    onDismiss = { protonNoAccountVisible = false },
                )
            }
            pendingHomeChange?.let { (label, action) ->
                ReconnectConfirmDialog(
                    changeLabel = label,
                    connectOnly = !connectionLive(),
                    onConfirm = {
                        pendingHomeChange = null
                        action()
                        homeScope.launch { restartConnectionAfterChange(context) }
                    },
                    onDismiss = { pendingHomeChange = null },
                )
            }
            HomeXrayCountryDialog(
                visible = homeXrayCountriesVisible && engineMode.isXray,
                selectedCode = com.yosra.vpn.auto.AutoConfigStore(context).selectedCountry(),
                connected = state == ConnectionState.CONNECTED,
                onSelect = { code ->
                    homeXrayCountriesVisible = false
                    if (code.uppercase() != com.yosra.vpn.auto.AutoConfigStore(context).selectedCountry().uppercase()) {
                        pendingHomeChange = code.ifBlank { "Auto" } to {
                            com.yosra.vpn.auto.AutoConfigStore(context).setSelectedCountry(code)
                        }
                    }
                },
                onManage = {
                    homeXrayCountriesVisible = false
                    val latestLibrary = profileStore.snapshot()
                    homeConfigsLibrary = latestLibrary
                    homeConfigLatencies = profileLatencyCache.snapshot(
                        latestLibrary.allProfiles.mapTo(hashSetOf(), ProxyProfile::id),
                    )
                    homeConfigsVisible = true
                },
                onDismissRequest = { homeXrayCountriesVisible = false },
            )
            HomeTorCountryDialog(
                visible = homeTorCountriesVisible && engineMode.isTor,
                selectedCode = torSettings.exitCountryCode,
                connected = state == ConnectionState.CONNECTED,
                onSelect = { code ->
                    homeTorCountriesVisible = false
                    val next = torEngineStore.snapshot().copy(
                        exitCountryCode = code,
                        exitStrict = code.isNotEmpty(),
                    ).validated()
                    val changed = next.exitCountryCode != torSettings.exitCountryCode ||
                        next.exitStrict != torSettings.exitStrict
                    if (changed) {
                        pendingHomeChange = code.ifBlank { "Auto" } to {
                            torEngineStore.save(next)
                        }
                    }
                },
                onManage = {
                    homeTorCountriesVisible = false
                    selectedDestination = DrawerDestination.CONFIGS
                },
                onDismissRequest = { homeTorCountriesVisible = false },
            )
            HomePowCountryDialog(
                visible = homePowCountriesVisible && engineMode.isPow,
                selectedCode = powSettings.requestedExitCountry,
                connected = state == ConnectionState.CONNECTED,
                onSelect = { code ->
                    homePowCountriesVisible = false
                    val cur = powEngineStore.snapshot()
                    val next = cur.withRequestedExitCountry(code)
                    if (next != cur) {
                        pendingHomeChange = code.ifBlank { "Auto" } to {
                            powEngineStore.save(next)
                        }
                    }
                },
                onManage = {
                    homePowCountriesVisible = false
                    selectedDestination = DrawerDestination.CONFIGS
                },
                onDismissRequest = { homePowCountriesVisible = false },
            )
            HomeProtonCountryDialog(
                visible = homeProtonCountriesVisible && engineMode.isOpenVpn,
                onManage = {
                    homeProtonCountriesVisible = false
                    personalSettingsBack = DrawerDestination.HOME
                    selectedDestination = DrawerDestination.OPENVPN_SETTINGS
                },
                onDismissRequest = { homeProtonCountriesVisible = false },
                onApplied = { homeProtonCountriesVisible = false },
            )
            if (updateDialogVisible) {
                AppUpdateDialog(
                    state = updateState,
                    onUpdate = beginUpdate,
                    onInstall = { ready ->
                        if (updateManager.canInstallPackages()) {
                            installPermissionExplained = false
                            runCatching { updateManager.openInstaller(ready.apkUri) }
                                .onFailure {
                                    updateState = ready.copy(message = "The installer could not open this APK. Open it from Downloads.")
                                }
                        } else {
                            requestInstallPermission(null, ready)
                        }
                    },
                    onDismiss = { updateDialogVisible = false },
                )
            }
            // One-time maintainer announcement; only after connecting, and
            // never stacked on top of the update dialog.
            AnnouncementDialogHost(
                connected = state == ConnectionState.CONNECTED && !updateDialogVisible,
            )
            if (themeEditorEnabled) {
                NeonHomeTuner(
                    onHome = selectedDestination == DrawerDestination.HOME,
                    openRequested = openThemeEditor,
                    onRequestHandled = { openThemeEditor = false },
                    onDisable = {
                        openThemeEditor = false
                        themeEditorEnabled = false
                    },
                )
            }
            DoubleBackPrompt(
                visible = backPromptVisible,
                connected = backPromptConnected,
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(100f),
            )
        }
        }
    }
}

@Composable
private fun DoubleBackPrompt(
    visible: Boolean,
    connected: Boolean,
    modifier: Modifier = Modifier,
) {
    val accent = if (connected) YosraColors.ConnectedGreen else YosraColors.DisconnectedBlue
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(170)) +
            scaleIn(tween(220, easing = FastOutSlowInEasing), initialScale = 0.985f),
        exit = fadeOut(tween(140)) +
            scaleOut(tween(150), targetScale = 0.995f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xB8040A11))
                .padding(WindowInsets.safeDrawing.asPaddingValues()),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 22.dp)
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .shadow(32.dp, RoundedCornerShape(22.dp), ambientColor = accent, spotColor = accent)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color(0xFF07131F),
                                Color(0xFF0B232B),
                                Color(0xFF07131F),
                            ),
                        ),
                        RoundedCornerShape(22.dp),
                    )
                    .border(1.2.dp, accent.copy(alpha = 0.78f), RoundedCornerShape(22.dp))
                    .padding(horizontal = 18.dp, vertical = 17.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(accent.copy(alpha = 0.18f), CircleShape)
                        .border(1.2.dp, accent.copy(alpha = 0.62f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (connected) {
                            Icons.Outlined.KeyboardDoubleArrowDown
                        } else {
                            Icons.Outlined.PowerSettingsNew
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(Modifier.size(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (connected) "Keep VPN running" else "Close the app",
                        color = Color.White,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = if (connected) {
                            "Press back again to minimize"
                        } else {
                            "Press back again to exit completely"
                        },
                        color = Color(0xFFB8C8D4),
                        fontSize = 12.5.sp,
                    )
                }
                Box(Modifier.size(8.dp).background(accent, CircleShape))
            }
        }
    }
}

@Composable
private fun HomeScreenContent(
    state: ConnectionState,
    profile: ProxyProfile = ProxyProfile.ADVANCED_SETTINGS_TEMPLATE,
    motionEnabled: Boolean = true,
    onPrimaryAction: () -> Unit,
    onMenuClick: () -> Unit,
    showProfileSelector: Boolean = true,
    onConfigClick: () -> Unit = {},
) {
    val stateColors = colorsFor(state)
    val safeDrawingPadding = WindowInsets.safeDrawing.asPaddingValues()
    val context = LocalContext.current.applicationContext
    val engineStore = remember(context) { EngineModeStore.get(context) }
    val engineMode by engineStore.mode.collectAsStateWithLifecycle()
    val guideStore = remember(context) { HomeGuideStore.get(context) }
    val drawerOpen = LocalDrawerOpen.current
    var engineSeen by remember { mutableStateOf(guideStore.engineSeen()) }
    var countrySeen by remember { mutableStateOf(guideStore.countrySeen()) }
    var engineLayout by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var countryLayout by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var guideReady by remember { mutableStateOf(false) }
    val gotItFocus = remember { FocusRequester() }
    val guideScope = rememberCoroutineScope()
    val homeFocus = LocalHomeRemoteFocus.current
    LaunchedEffect(Unit) {
        delay(520)
        guideReady = true
    }
    LaunchedEffect(engineMode.isTor, engineMode.isPow) {
        if ((engineMode.isTor || engineMode.isPow) && !engineSeen) {
            guideStore.markEngineSeen()
            engineSeen = true
        }
    }
    val guideStep = if (guideReady) {
        HomeGuide.step(engineSeen, countrySeen, engineMode.isTor || engineMode.isPow, drawerOpen)
    } else {
        null
    }
    val guideTarget = when (guideStep) {
        HomeGuideStep.Engine -> engineLayout
        HomeGuideStep.Country -> countryLayout
        null -> null
    }
    val showGuide = guideStep != null && guideTarget?.isAttached == true
    val guideSession = guideStep?.takeIf { showGuide }?.let { HomeGuideSession(it, gotItFocus) }
    val neonHome = styleTokens()

    CompositionLocalProvider(
        LocalHomeGuideActive provides showGuide,
        LocalHomeGuideSession provides guideSession,
    ) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = if (neonHome != null) {
                        listOf(neonHome.bgTop, neonHome.bgMid, neonHome.bgBottom)
                    } else {
                        listOf(
                            YosraColors.BackgroundTop,
                            YosraColors.BackgroundMiddle,
                            YosraColors.BackgroundBottom,
                        )
                    },
                ),
            )
            .homeRemoteDpad(onMenuClick),
    ) {
        val innerHeight = maxHeight -
            safeDrawingPadding.calculateTopPadding() -
            safeDrawingPadding.calculateBottomPadding()
        val compact = innerHeight < 700.dp
        val tight = innerHeight < 620.dp
        val wide = LocalWideShell.current || WideShell.isWide(maxWidth, maxHeight)
        val contentMax = if (wide) WideShell.HomeContentMax else maxWidth
        val selectorMaxWidth = contentMax * (neonHome?.rowWidth ?: 0.80f)
        val headerPad = if (wide) WideShell.EdgePadding else if (compact) 20.dp else 24.dp
        val topSpacing = (innerHeight * 0.028f).coerceIn(
            if (tight) 6.dp else 10.dp,
            if (compact) 18.dp else 28.dp,
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val radius = size.width * 0.70f
                    val wash = if (neonHome == null || neonHome.bgGlowFollowState) stateColors.accent else neonHome.bgGlow
                    val center = Offset(size.width / 2f, size.height * 0.41f)
                    val brush = Brush.radialGradient(
                        colors = listOf(
                            wash.copy(alpha = neonHome?.bgGlowAlpha ?: 0.040f),
                            wash.copy(alpha = neonHome?.bgGlowMidAlpha ?: 0.016f),
                            wash.copy(alpha = 0f),
                        ),
                        center = center,
                        radius = radius,
                    )
                    onDrawBehind {
                        drawCircle(brush = brush, radius = radius, center = center)
                    }
                },
        )

        YosraLiveBackground(
            accent = stateColors.accent,
            motionEnabled = motionEnabled,
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(safeDrawingPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(topSpacing))
            HomeHeader(
                accent = stateColors.accent,
                compact = compact,
                onMenuClick = onMenuClick,
                engineToggleEnabled = true,
                onEngineLaidOut = { engineLayout = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = headerPad),
            )
            Spacer(Modifier.height(if (compact) 2.dp else 6.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                AnimatedContent(
                    targetState = engineMode,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = { engineSwitchTransition() },
                    contentAlignment = Alignment.TopCenter,
                    label = "engine-home-switch",
                ) { mode ->
                    CompositionLocalProvider(LocalDisplayedEngineMode provides mode) {
                        Column(
                            modifier = Modifier
                                .fillMaxHeight()
                                .then(
                                    if (wide) {
                                        Modifier.widthIn(max = contentMax).fillMaxWidth()
                                    } else {
                                        Modifier.fillMaxWidth()
                                    },
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.yosraEntrance(0)) {
                                AppTitle(compact = compact, accent = stateColors.accent)
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                BoxWithConstraints(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                ) {
                                    val halo = when {
                                        tight || maxHeight < 280.dp -> 22.dp
                                        compact -> 36.dp
                                        else -> 54.dp
                                    } + (neonHome?.glowExtra ?: 0f).dp
                                    val diameter = minOf(
                                        maxWidth * 0.54f,
                                        (maxHeight - halo).coerceAtLeast(0.dp),
                                        if (compact) 200.dp else 220.dp,
                                    ) * (neonHome?.buttonScale ?: 1f)
                                    Box(
                                        Modifier.fillMaxSize().yosraEntrance(1),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (diameter > 0.dp) {
                                            YosraPulseRings(
                                                state = state,
                                                accent = stateColors.accent,
                                                diameter = diameter,
                                                motionEnabled = motionEnabled,
                                                modifier = Modifier.size(diameter + halo * 2),
                                            )
                                            ConnectButton(
                                                state = state,
                                                accent = stateColors.accent,
                                                diameter = diameter,
                                                halo = halo,
                                                onClick = onPrimaryAction,
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(if (tight) 4.dp else if (compact) 7.dp else 11.dp))
                                ConnectionStatus(state = state, accent = stateColors.accent)
                                if (showProfileSelector) {
                                    Spacer(Modifier.height(if (tight) 2.dp else if (compact) 5.dp else 7.dp))
                                    SelectedProfileRow(
                                        profile = profile,
                                        onClick = onConfigClick,
                                        maxWidth = selectorMaxWidth,
                                        modifier = Modifier.onGloballyPositioned { countryLayout = it },
                                    )
                                }
                            }
                            Spacer(Modifier.height(if (compact) 6.dp else 9.dp))
                            TrafficStatsRow(
                                accent = stateColors.accent,
                                compact = compact,
                                modifier = Modifier.fillMaxWidth(neonHome?.trafficWidth ?: 0.86f).yosraEntrance(3),
                            )
                            Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
                            ConnectionAwareFeatureCard(
                                state = state,
                                profile = profile,
                                accent = stateColors.accent,
                                compact = compact,
                                modifier = Modifier.fillMaxWidth(neonHome?.insightWidth ?: 0.86f).yosraEntrance(4),
                            )
                            Spacer(Modifier.height(if (tight) 2.dp else if (compact) 3.dp else 6.dp))
                        }
                    }
                }
            }
            AnimatedDottedWave(
                accent = neonHome?.waveStart ?: stateColors.accent,
                secondary = neonHome?.waveEnd,
                glowBlurPx = neonHome?.waveGlowBlur ?: 8f,
                glowAlpha = neonHome?.waveGlowAlpha ?: 0.72f,
                motionEnabled = motionEnabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(
                        if (neonHome == null) {
                            if (tight) 14.dp else if (compact) 22.dp else 32.dp
                        } else if (tight) {
                            neonDp(true, 32f, 14f, neonHome.waveHeight)
                        } else {
                            neonDp(compact, 32f, 22f, neonHome.waveHeight)
                        },
                    )
                    .then(if (neonHome != null) Modifier.graphicsLayer { alpha = neonHome.waveAlpha } else Modifier)
                    .clip(RectangleShape),
            )
        }
        PowConnectSheet(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(
                    start = 18.dp,
                    end = 18.dp,
                    bottom = safeDrawingPadding.calculateBottomPadding() + 10.dp,
                )
                .zIndex(4f),
        )
        if (showGuide) {
            val step = checkNotNull(guideStep)
            HomeGuideOverlay(
                step = step,
                target = guideTarget,
                gotIt = gotItFocus,
                onDismiss = {
                    val nextEngineSeen = engineSeen || step == HomeGuideStep.Engine
                    val nextCountrySeen = countrySeen || step == HomeGuideStep.Country
                    when (step) {
                        HomeGuideStep.Engine -> {
                            guideStore.markEngineSeen()
                            engineSeen = true
                        }
                        HomeGuideStep.Country -> {
                            guideStore.markCountrySeen()
                            countrySeen = true
                        }
                    }
                    val next = HomeGuide.step(
                        engineSeen = nextEngineSeen,
                        countrySeen = nextCountrySeen,
                        torMode = engineMode.isTor || engineMode.isPow,
                        drawerOpen = false,
                    )
                    if (next == null && homeFocus != null) {
                        homeFocus.suppressConfirmUp = true
                        guideScope.launch {
                            delay(120)
                            runCatching { homeFocus.connect.requestFocus() }
                        }
                    }
                },
            )
        }
    }
    }
}

@Composable
private fun SelectedProfileRow(
    profile: ProxyProfile,
    onClick: () -> Unit,
    maxWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val localizedFont = homeLocalizedFont()
    val context = LocalContext.current
    val engineMode = rememberDisplayedEngineMode()
    val torStore = remember(context) { TorEngineStore.get(context) }
    val torSettings by torStore.settings.collectAsStateWithLifecycle()
    val powStore = remember(context) { PowEngineStore.get(context) }
    val powSettings by powStore.settings.collectAsStateWithLifecycle()
    val personalStore = remember(context) { PersonalEngineStore.get(context) }
    val personalSettings by personalStore.settings.collectAsStateWithLifecycle()
    val autoStore = remember(context) { com.yosra.vpn.auto.AutoConfigStore(context) }
    val xraySelectedCountry by com.yosra.vpn.auto.AutoConfigStore.selectedCountryFlow
        .collectAsStateWithLifecycle()
    LaunchedEffect(autoStore) { autoStore.selectedCountry() }
    val isPersian = LocalHomePersian.current
    val neonRow = styleTokens()
    val nameLocale = if (isPersian) Locale("fa") else Locale.ENGLISH
    val selectedLabel = when {
        engineMode.isTor -> if (torSettings.exitCountryCode.isEmpty()) {
            homeText("Automatic", "خودکار")
        } else {
            TorExitCountry.displayName(torSettings.exitCountryCode, nameLocale)
        }
        engineMode.isPow -> if (powSettings.requestedExitCountry.isEmpty()) {
            homeText("Automatic", "خودکار")
        } else {
            PowRegions.name(powSettings.requestedExitCountry, nameLocale)
        }
        engineMode.isOpenVpn -> when {
            personalSettings.protonUsername.isBlank() ||
                personalSettings.protonPassword.isBlank() ->
                homeText("Proton · OpenVPN username/password needed", "Proton · نام کاربری و رمز OpenVPN لازم است")
            else -> {
                val country = if (personalSettings.protonCountry.isBlank()) {
                    homeText("Auto", "خودکار")
                } else if (isPersian) {
                    com.yosra.vpn.profiles.ProtonOpenVpnCatalog
                        .countryNameFa(personalSettings.protonCountry)
                } else {
                    personalSettings.protonCountry
                }
                val proto = personalSettings.protonServerProtocol
                    .ifBlank { personalSettings.protonProtocol }.uppercase()
                "$country · $proto"
            }
        }
        engineMode.isPersonal -> {
            val matches = if (engineMode.isOpenVpn) {
                profile.protocol == com.yosra.vpn.profiles.ProxyProtocol.OPENVPN
            } else {
                profile.protocol == com.yosra.vpn.profiles.ProxyProtocol.WIREGUARD ||
                    profile.protocol == com.yosra.vpn.profiles.ProxyProtocol.AMNEZIAWG
            }
            if (matches) {
                profile.name
            } else {
                homeText("No config imported", "کانفیگی وارد نشده")
            }
        }
        profile.isAuto -> {
            val code = xraySelectedCountry.orEmpty()
            if (code.isEmpty()) homeText("Automatic", "خودکار")
            else PowRegions.name(code, nameLocale)
        }
        else -> profile.name
    }
    val selectionKey = when {
        engineMode.isTor -> "tor:${torSettings.exitCountryCode}"
        engineMode.isPow -> "pow:${powSettings.exitMode}:${powSettings.requestedExitCountry}"
        engineMode.isOpenVpn -> "proton:${personalSettings.protonCountry}:" +
            "${personalSettings.protonServerHostname}:${personalSettings.protonProtocol}"
        engineMode.isPersonal -> "personal:${engineMode.id}:${profile.id}"
        else -> "xray:${profile.id}:${xraySelectedCountry.orEmpty()}"
    }
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val guideSession = LocalHomeGuideSession.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pressedOffset = remember(density) { with(density) { 2.dp.toPx() } }
    val slideDistancePx = remember(density) { with(density) { 4.dp.roundToPx() } }
    val chevronOffset by animateFloatAsState(
        targetValue = if (pressed) pressedOffset else 0f,
        animationSpec = tween(durationMillis = 90, easing = FastOutSlowInEasing),
        label = "selected-config-chevron",
    )
    Row(
        modifier = modifier
            .widthIn(max = maxWidth)
            .height(neonRow?.rowHeight?.dp ?: 44.dp)
            .then(if (neonRow != null) Modifier.graphicsLayer { alpha = neonRow.rowAlpha } else Modifier)
            .semantics(mergeDescendants = true) { role = Role.Button }
            .then(
                if (guideSession?.step == HomeGuideStep.Country) {
                    Modifier.guideTargetDpad(guideSession.gotIt)
                } else {
                    Modifier
                },
            )
            .trackHomeSlot(HomeRemoteSlot.Profile)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .padding(horizontal = (neonRow?.rowPadH ?: 12f).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(neonRow?.dotSize?.dp ?: 6.5.dp).background(
                neonRow?.dotColor ?: YosraColors.DisconnectedBlue,
                CircleShape,
            ),
        )
        Spacer(Modifier.size(7.dp))
        Text(
            homeText("Selected", "انتخاب‌شده"),
            color = neonRow?.selectedLabelColor ?: YosraColors.TextSecondary,
            fontSize = (neonRow?.selectedLabelSize ?: 11f).sp,
            fontFamily = localizedFont,
            fontWeight = if (neonRow != null) {
                FontWeight(if (isPersian) neonRow.selectedLabelWeightFa else neonRow.selectedLabelWeight)
            } else if (isPersian) {
                FontWeight.Medium
            } else {
                null
            },
        )
        Spacer(Modifier.size(9.dp))
        Box(Modifier.size(width = 1.dp, height = 16.dp).background(Color.White.copy(alpha = 0.13f)))
        Spacer(Modifier.size(9.dp))
        AnimatedContent(
            targetState = selectedLabel,
            modifier = Modifier.widthIn(max = (maxWidth - 128.dp).coerceAtLeast(88.dp)),
            contentAlignment = Alignment.CenterStart,
            transitionSpec = {
                (fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                    slideInHorizontally(tween(200, easing = FastOutSlowInEasing)) { slideDistancePx })
                    .togetherWith(fadeOut(tween(120)))
                    .using(SizeTransform(clip = false))
            },
            contentKey = { selectionKey },
            label = "selected-config",
        ) { current ->
            Text(
                current,
                color = neonRow?.selectedValueColor ?: YosraColors.DisconnectedBlue,
                fontSize = (neonRow?.selectedValueSize ?: 13.5f).sp,
                fontWeight = if (neonRow != null) FontWeight(neonRow.selectedValueWeight) else FontWeight.Medium,
                fontFamily = localizedFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.size(7.dp))
        Icon(
            Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = neonRow?.selectedValueColor ?: YosraColors.DisconnectedBlue,
            modifier = Modifier
                .size((neonRow?.selectedChevron ?: 17f).dp)
                .graphicsLayer { translationX = chevronOffset },
        )
    }
}

private data class DrawerMotionSnapshot(
    val offset: Float,
    val currentValue: DrawerValue,
    val targetValue: DrawerValue,
    val animationRunning: Boolean,
)

private const val DRAWER_CLOSED_EPSILON_PX = 0.5f
private const val DOUBLE_BACK_WINDOW_MS = 2_200L

@Preview(name = "Home - Disconnected", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun DisconnectedPreview() {
    YosraVpnTheme {
        HomeScreenContent(ConnectionState.DISCONNECTED, onPrimaryAction = {}, onMenuClick = {})
    }
}

@Preview(name = "Home - Connected", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun ConnectedPreview() {
    YosraVpnTheme {
        HomeScreenContent(ConnectionState.CONNECTED, onPrimaryAction = {}, onMenuClick = {})
    }
}

@Preview(name = "Home - Compact 640", showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun CompactHomePreview() {
    YosraVpnTheme {
        HomeScreenContent(ConnectionState.CONNECTED, onPrimaryAction = {}, onMenuClick = {})
    }
}

@Preview(name = "Home - Short 568", showBackground = true, widthDp = 360, heightDp = 568)
@Composable
private fun ShortHomePreview() {
    YosraVpnTheme {
        HomeScreenContent(ConnectionState.CONNECTED, onPrimaryAction = {}, onMenuClick = {})
    }
}
