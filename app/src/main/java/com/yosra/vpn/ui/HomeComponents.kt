// YosraVpn.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.util.lerp
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.yosra.vpn.R
import com.yosra.vpn.ui.theme.NeonTokens
import com.yosra.vpn.ui.theme.styleTokens
import com.yosra.vpn.ui.theme.neonDp
import com.yosra.vpn.ui.theme.neonSp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yosra.vpn.core.ConnectionState
import com.yosra.vpn.core.ConnectionStateStore
import com.yosra.vpn.core.VpnController
import com.yosra.vpn.engine.EngineMode
import com.yosra.vpn.engine.EngineModeChangeResult
import com.yosra.vpn.engine.EngineModeStore
import com.yosra.vpn.engine.canChangeEngineMode
import com.yosra.vpn.engine.tor.TorStatusStore
import com.yosra.vpn.engine.pow.PowStatusStore
import com.yosra.vpn.engine.personal.ProtonStepStore
import com.yosra.vpn.engine.pow.PowStepState
import com.yosra.vpn.settings.AdvancedSettingsStore
import com.yosra.vpn.settings.CONNECTION_MODE_PROXY
import com.yosra.vpn.settings.NetworkGuardStore
import com.yosra.vpn.ui.theme.YosraColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun HomeHeader(
    accent: Color,
    compact: Boolean,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
    engineToggleEnabled: Boolean = false,
    onEngineLaidOut: ((LayoutCoordinates) -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val engineStore = remember(context) { EngineModeStore.get(context) }
    val engineMode by engineStore.mode.collectAsStateWithLifecycle()
    var pendingEngine by remember { mutableStateOf<EngineMode?>(null) }
    val neonMenu = styleTokens()
    val iconSize = if (neonMenu != null) neonDp(compact, 24f, 22f, neonMenu.menuIcon) else if (compact) 22.dp else 24.dp
    val buttonSize = if (neonMenu != null) neonDp(compact, 42f, 38f, neonMenu.menuButton) else if (compact) 38.dp else 42.dp
    val menuTint = neonMenu?.menuColor ?: YosraColors.TextPrimary
    val menuAlpha = neonMenu?.menuAlpha ?: 1f
    val drawerOpen = LocalDrawerOpen.current
    val guideSession = LocalHomeGuideSession.current

    LaunchedEffect(pendingEngine) {
        val target = pendingEngine ?: return@LaunchedEffect
        if (target == engineStore.snapshot()) {
            pendingEngine = null
            return@LaunchedEffect
        }
        val state = ConnectionStateStore.state.value
        val reconnect = state == ConnectionState.CONNECTED || state == ConnectionState.CONNECTING
        if (reconnect) {
            ConnectionStateStore.tryBeginDisconnect()
            runCatching { VpnController.stop(context) }
            val settled = withTimeoutOrNull(15_000L) {
                ConnectionStateStore.state.first { canChangeEngineMode(it) }
            }
            if (settled == null) {
                pendingEngine = null
                return@LaunchedEffect
            }
        }
        if (engineStore.setMode(target) == EngineModeChangeResult.APPLIED && reconnect) {
            delay(250)
            VpnController.start(context)
        }
        pendingEngine = null
    }

    val headerHeight = if (compact) 44.dp else 48.dp
    if (!engineToggleEnabled) {
        Row(
            modifier = modifier.height(headerHeight),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoteIconButton(
                onClick = onMenuClick,
                modifier = Modifier
                    .size(buttonSize)
                    .then(if (neonMenu != null && menuAlpha != 1f) Modifier.graphicsLayer { alpha = menuAlpha } else Modifier)
                    .focusProperties { canFocus = !drawerOpen }
                    .trackHomeSlot(HomeRemoteSlot.Menu)
                    .openDrawerOnDpadLeft(onMenuClick),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Menu,
                    contentDescription = "Open navigation menu",
                    tint = menuTint,
                    modifier = Modifier.size(iconSize),
                )
            }
            Icon(
                imageVector = Icons.Outlined.VerifiedUser,
                contentDescription = "Connection status",
                tint = accent,
                modifier = Modifier.size(iconSize),
            )
        }
        return
    }

    Box(
        modifier = modifier
            .height(headerHeight)
            .zIndex(8f),
    ) {
        RemoteIconButton(
            onClick = onMenuClick,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(buttonSize)
                .then(if (neonMenu != null && menuAlpha != 1f) Modifier.graphicsLayer { alpha = menuAlpha } else Modifier)
                .focusProperties { canFocus = !drawerOpen }
                .trackHomeSlot(HomeRemoteSlot.Menu)
                .openDrawerOnDpadLeft(onMenuClick),
        ) {
            Icon(
                imageVector = Icons.Rounded.Menu,
                contentDescription = "Open navigation menu",
                tint = menuTint,
                modifier = Modifier.size(iconSize),
            )
        }
        EngineSwitchRail(
            selected = engineMode,
            pending = pendingEngine,
            compact = compact,
            enabled = pendingEngine == null,
            onSelect = { target ->
                // EoW needs Android 10+; the rail greys it out and
                // explains, and the store refuses it as a backstop.
                if (!target.isAvailableOn(android.os.Build.VERSION.SDK_INT)) {
                    return@EngineSwitchRail
                }
                if (pendingEngine != null || target == engineStore.snapshot()) return@EngineSwitchRail
                if (canChangeEngineMode(ConnectionStateStore.state.value)) {
                    engineStore.setMode(target)
                } else {
                    pendingEngine = target
                }
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .wrapContentHeight(unbounded = true, align = Alignment.Top)
                .then(
                    if (onEngineLaidOut != null) {
                        Modifier.onGloballyPositioned(onEngineLaidOut)
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (guideSession?.step == HomeGuideStep.Engine) {
                        Modifier.guideTargetDpad(guideSession.gotIt)
                    } else {
                        Modifier
                    },
                ),
        )
    }
}

@Composable
internal fun AppTitle(compact: Boolean, accent: Color) {
    val engineMode = rememberDisplayedEngineMode()
    val neonTitle = styleTokens()
    // Animated shimmer sweep across the wordmark + breathing underline.
    val shimmerTransition = rememberInfiniteTransition(label = "yosra-title-shimmer")
    val shimmerPhase by shimmerTransition.animateFloat(
        initialValue = -0.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3_400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "yosra-title-shimmer-phase",
    )
    val underlineBreath by shimmerTransition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "yosra-title-underline",
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .padding(horizontal = if (neonTitle != null) neonDp(compact, 64f, 56f, neonTitle.titlePad) else if (compact) 56.dp else 64.dp)
            .then(if (neonTitle != null && neonTitle.titleAlpha != 1f) Modifier.graphicsLayer { alpha = neonTitle.titleAlpha } else Modifier),
    ) {
        // Yosra's photo sits physically left of the wordmark in every locale;
        // the whole header already enters with yosraEntrance(0) in MainScreen.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.yosra_avatar),
                contentDescription = "Yosra",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(if (compact) 38.dp else 42.dp)
                    .shadow(
                        elevation = 6.dp,
                        shape = CircleShape,
                        ambientColor = Color(0xFFE8B84B),
                        spotColor = Color(0xFFE8B84B),
                    )
                    .clip(CircleShape)
                    .border(1.5.dp, Color(0xFFF28BB4), CircleShape),
            )
            Spacer(Modifier.width(10.dp))
        Text(
            text = "YosraVpn",
            fontSize = if (neonTitle != null) neonSp(compact, 23f, 20f, neonTitle.titleSize) else if (compact) 20.sp else 23.sp,
            fontWeight = if (neonTitle != null) FontWeight(neonTitle.titleWeight) else FontWeight.ExtraBold,
            letterSpacing = 0.55.sp,
            textAlign = TextAlign.Center,
            style = TextStyle(
                brush = if (neonTitle != null) {
                    Brush.horizontalGradient(
                        0f to neonTitle.titleStart,
                        0.45f to neonTitle.titleMid,
                        1f to neonTitle.titleEnd,
                    )
                } else {
                    val band = shimmerPhase.coerceIn(0f, 1f)
                    // Wordmark stays rose-pink (from Yosra's photo) on the
                    // complementary deep-emerald home screen.
                    Brush.horizontalGradient(
                        0f to Color(0xFFF7A8C4),
                        (band - 0.18f).coerceIn(0f, 1f) to Color(0xFFFFE3EE),
                        band to Color.White,
                        (band + 0.18f).coerceIn(0f, 1f) to Color(0xFFF7A8C4),
                        1f to Color(0xFFF28BB4),
                    )
                },
                shadow = Shadow(
                    color = (if (neonTitle != null) neonTitle.titleGlow else Color(0xFFF28BB4)).copy(alpha = neonTitle?.titleGlowAlpha ?: 0.62f),
                    offset = Offset(0f, 1.5f),
                    blurRadius = neonTitle?.titleGlowBlur ?: 16f,
                ),
            ),
        )
        }
        }
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = underlineBreath
                    alpha = 0.55f + 0.45f * underlineBreath
                }
                .width(if (neonTitle != null) neonDp(compact, 154f, 132f, neonTitle.underlineWidth) else if (compact) 132.dp else 154.dp)
                .height(if (neonTitle != null) neonTitle.underlineHeight.dp else 2.dp)
                .background(
                    if (neonTitle != null) {
                        Brush.horizontalGradient(
                            listOf(Color.Transparent, neonTitle.underlineStart, neonTitle.underlineMid, neonTitle.underlineStart, Color.Transparent),
                        )
                    } else {
                        Brush.horizontalGradient(
                            listOf(Color.Transparent, Color(0xFFF28BB4).copy(alpha = 0.95f), Color.White, Color(0xFFF7A8C4).copy(alpha = 0.95f), Color.Transparent),
                        )
                    },
                    RoundedCornerShape(50),
                ),
        )
        Spacer(Modifier.height(7.dp))
        Text(
            text = when {
                engineMode.isTor -> "TOR BRIDGE"
                engineMode.isPow -> "EoW ENGINE"
                engineMode.isOpenVpn -> "PROTON"
                engineMode.isWireGuard -> "WIREGUARD"
                else -> "SECURE TUNNEL"
            },
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 3.2.sp,
            textAlign = TextAlign.Center,
            color = accent.copy(alpha = 0.85f),
        )
    }
}

@Composable
internal fun ConnectButton(
    state: ConnectionState,
    accent: Color,
    diameter: Dp,
    onClick: () -> Unit,
    halo: Dp = 54.dp,
) {
    val isPersian = LocalHomePersian.current
    val localizedFont = homeLocalizedFont()
    val interactionDisabled = state == ConnectionState.DISCONNECTING
    val styledTokens = styleTokens()
    val connectExit = animateFloatAsState(
        targetValue = if (styledTokens != null && state == ConnectionState.CONNECTING) 1f else 0f,
        animationSpec = tween(durationMillis = 300),
        label = "connect-comet-fade",
    )
    // Read only the fade boundary in composition, not its value every frame.
    val cometVisible by remember(connectExit) { derivedStateOf { connectExit.value > 0.001f } }
    val classicMotion = styledTokens == null && state == ConnectionState.CONNECTING
    val styledMotion = styledTokens != null && (state == ConnectionState.CONNECTING || cometVisible)
    val transition = if (classicMotion || styledMotion) rememberInfiniteTransition(label = "connect-glow") else null
    val stillOne = remember { mutableFloatStateOf(1f) }
    val stillZero = remember { mutableFloatStateOf(0f) }
    val animatedGlow = if (classicMotion) transition!!.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.16f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 920, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "connect-glow-intensity",
    ) else stillOne
    val loadingRotation = if (classicMotion) transition!!.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_350, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "connect-loading-rotation",
    ) else stillZero
    val loadingSweep = if (classicMotion) transition!!.animateFloat(
        initialValue = 58f,
        targetValue = 292f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 880, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "connect-loading-sweep",
    ) else stillZero
    val orbitMs = styledTokens?.connectOrbitMs?.toInt()?.coerceIn(300, 8_000) ?: 2_000
    val sweepLo = styledTokens?.connectSweepMin ?: 100f
    val sweepHi = styledTokens?.connectSweepMax ?: 150f
    val ringBreath = if (styledMotion) transition!!.animateFloat(
        initialValue = 0.75f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "connect-ring-breath",
    ) else stillOne
    val iconBreath = if (styledMotion) transition!!.animateFloat(
        initialValue = 0.8f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "connect-icon-breath",
    ) else stillOne
    val cometOrbit = if (styledMotion) transition!!.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = orbitMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "connect-comet-orbit",
    ) else stillZero
    val cometSweep = if (styledMotion) transition!!.animateFloat(
        initialValue = minOf(sweepLo, sweepHi),
        targetValue = maxOf(sweepLo, sweepHi),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "connect-comet-sweep",
    ) else stillZero
    val pressInteraction = remember { MutableInteractionSource() }
    val pressed by pressInteraction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
        label = "yosra-connect-press",
    )
    val ringBrushes = remember { SweepRingBrushes() }
    val emphasizePersianLabel = isPersian
    val buttonLabel = when (state) {
        ConnectionState.DISCONNECTED -> homeText("CONNECT", "اتصال")
        ConnectionState.CONNECTING -> homeText("CANCEL", "لغو")
        ConnectionState.CONNECTED -> homeText("DISCONNECT", "قطع اتصال")
        ConnectionState.DISCONNECTING -> homeText("DISCONNECTING...", "در حال قطع...")
        ConnectionState.ERROR -> homeText("RETRY", "تلاش دوباره")
    }

    val neonTokens = styledTokens
    val gpuGlow = neonTokens != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val density = LocalDensity.current
    val outerGlow = remember { NeonGlowBuffer() }
    val innerGlow = remember { NeonGlowBuffer() }
    val buttonAlpha = neonTokens?.buttonAlpha ?: 1f
    val neonGlowBox = neonTokens?.let { tuned ->
        val blurDp = maxOf(tuned.glowBlur, tuned.glowBlurConnected, tuned.connectFarBlur, 0f)
        val outerReach = tuned.ringWidth / 2f +
            tuned.hairlineStart +
            tuned.hairlineGap * (tuned.hairlineCount - 1).coerceAtLeast(0) +
            tuned.hairlineWidth / 2f
        diameter + (outerReach * 2f).dp + (blurDp * 2f).dp + 24.dp
    }
    Box(
        modifier = Modifier
            .size(neonGlowBox?.let { maxOf(diameter + halo, it) } ?: (diameter + halo))
            .then(
                if (neonTokens != null && buttonAlpha != 1f) {
                    Modifier.graphicsLayer {
                        alpha = buttonAlpha
                        clip = false
                    }
                } else {
                    Modifier
                },
            )
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .trackHomeSlot(HomeRemoteSlot.Connect)
            .clickable(
                interactionSource = pressInteraction,
                indication = null,
                enabled = !interactionDisabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val outerAwake = state == ConnectionState.CONNECTED
        if (gpuGlow && neonTokens != null && outerAwake) {
            val tuned = neonTokens
            val outerBlurPx = with(density) { tuned.glowBlurConnected.dp.toPx() }
            GpuBlurredRing(
                modifier = Modifier.matchParentSize(),
                blurPx = outerBlurPx,
                pulse = null,
                resting = 1f,
                glide = connectExit,
                glideIdle = 0f,
                glideSettled = 1f,
                colorAlpha = tuned.glowAlpha,
            ) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val surfaceRadius = diameter.toPx() / 2f
                val tube = tuned.ringWidth.dp.toPx()
                val tubeRadius = surfaceRadius + tube / 2f
                rotate(tuned.gradientAngle, center) {
                    drawCircle(
                        brush = neonSweep(tuned.gradientStart, tuned.gradientEnd, center),
                        radius = tubeRadius + tuned.glowSpread.dp.toPx(),
                        center = center,
                        style = Stroke(width = tube),
                    )
                }
            }
        }
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .then(
                    if (neonTokens != null && cometVisible) {
                        Modifier.graphicsLayer {
                            val exit = connectExit.value
                            alpha = if (exit > 0.001f) lerp(1f, ringBreath.value, exit) else 1f
                            clip = false
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val surfaceRadius = diameter.toPx() / 2f
            val atmosphericRadius = size.minDimension / 2f
            val haloPx = halo.toPx()
            val neon = com.yosra.vpn.ui.theme.YosraThemeState.isNeon
            fun ring(alpha: Float): Brush {
                val tuned = neonTokens
                if (!neon || tuned == null) return SolidColor(accent.copy(alpha = alpha))
                return ringBrushes.sweep(alpha, center, tuned.gradientStart, tuned.gradientEnd)
            }

            if (neon && neonTokens != null) {
                val tuned = neonTokens
                val exit = connectExit.value
                val tube = tuned.ringWidth.dp.toPx()
                val tubeRadius = surfaceRadius + tube / 2f
                val idle = tuned.glowDisconnected
                val settled = if (state == ConnectionState.CONNECTED) 1f else idle
                val tubeGain = lerp(settled, idle, exit)
                val hairSettled = if (state == ConnectionState.CONNECTED) settled else idle * 0.18f
                val hairGain = lerp(hairSettled, idle * 0.18f, exit)
                rotate(tuned.gradientAngle, center) {
                if (!gpuGlow && state == ConnectionState.CONNECTED) drawBlurredNeonRing(
                    center = center,
                        radius = tubeRadius + tuned.glowSpread.dp.toPx(),
                    stroke = tube,
                        blur = tuned.glowBlurConnected.dp.toPx(),
                        alpha = (tuned.glowAlpha * (1f - exit)).toInt().coerceIn(0, 255),
                    buffer = outerGlow,
                        gradientStart = tuned.gradientStart,
                        gradientEnd = tuned.gradientEnd,
                )
                drawCircle(
                    brush = ring(tubeGain),
                    radius = tubeRadius,
                    center = center,
                    style = Stroke(width = tube),
                )
                drawCircle(
                        color = tuned.ringCore.copy(alpha = tuned.ringCore.alpha * tuned.ringCoreAlpha * tubeGain),
                    radius = tubeRadius,
                    center = center,
                        style = Stroke(width = tuned.ringCoreWidth.dp.toPx()),
                    )
                    val hairAlphas = floatArrayOf(
                        tuned.hairlineAlpha1,
                        tuned.hairlineAlpha2,
                        tuned.hairlineAlpha3,
                        tuned.hairlineAlpha4,
                    )
                    repeat(tuned.hairlineCount.coerceIn(0, hairAlphas.size)) { index ->
                        val gap = (tuned.hairlineStart + tuned.hairlineGap * index).dp.toPx()
                        drawCircle(
                            brush = ring(hairAlphas[index] * hairGain),
                            radius = tubeRadius + gap,
                            center = center,
                            style = Stroke(width = tuned.hairlineWidth.dp.toPx()),
                            blendMode = BlendMode.Plus,
                        )
                    }
                }
            } else {
            val glowIntensity = if (state == ConnectionState.CONNECTING) animatedGlow.value else 1f
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0f to Color.Transparent,
                        0.54f to accent.copy(alpha = 0.015f * glowIntensity),
                        0.67f to accent.copy(alpha = 0.20f * glowIntensity),
                        0.76f to accent.copy(alpha = 0.34f * glowIntensity),
                        0.87f to accent.copy(alpha = 0.14f * glowIntensity),
                        1f to Color.Transparent,
                    ),
                    center = center,
                    radius = atmosphericRadius,
                ),
                center = center,
                radius = atmosphericRadius,
            )
            drawCircle(
                brush = ring(0.075f * glowIntensity),
                radius = surfaceRadius + haloPx * 0.50f,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
            drawCircle(
                brush = ring(0.13f * glowIntensity),
                radius = surfaceRadius + haloPx * 0.33f,
                center = center,
                style = Stroke(width = 1.4.dp.toPx()),
            )
            drawCircle(
                brush = ring(0.29f * glowIntensity),
                radius = surfaceRadius + haloPx * 0.15f,
                center = center,
                style = Stroke(width = (7.dp.toPx() * (haloPx / 54.dp.toPx()).coerceIn(0.55f, 1f))),
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.10f * glowIntensity),
                radius = surfaceRadius + haloPx * 0.07f,
                center = center,
                style = Stroke(width = 1.2.dp.toPx()),
            )
            if (!neon && state == ConnectionState.CONNECTING) {
                val progressRadius = surfaceRadius + haloPx * 0.15f
                val progressTopLeft = Offset(center.x - progressRadius, center.y - progressRadius)
                val progressSize = Size(progressRadius * 2f, progressRadius * 2f)
                drawArc(
                    brush = ring(0.09f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = progressTopLeft,
                    size = progressSize,
                    style = Stroke(width = 11.dp.toPx()),
                )
                drawArc(
                    brush = ring(0.18f * glowIntensity),
                    startAngle = loadingRotation.value,
                    sweepAngle = loadingSweep.value,
                    useCenter = false,
                    topLeft = progressTopLeft,
                    size = progressSize,
                    style = Stroke(width = 15.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    brush = Brush.sweepGradient(
                        colorStops = if (neon) {
                            arrayOf(
                                0f to Color(0xFFFF2BD6).copy(alpha = 0.15f),
                                0.55f to Color(0xFF22D3EE),
                                0.82f to Color.White,
                                1f to Color(0xFFFF2BD6).copy(alpha = 0.20f),
                            )
                        } else {
                            arrayOf(
                                0f to accent.copy(alpha = 0.15f),
                                0.55f to accent,
                                0.82f to Color.White,
                                1f to accent.copy(alpha = 0.20f),
                            )
                        },
                        center = center,
                    ),
                    startAngle = loadingRotation.value,
                    sweepAngle = loadingSweep.value,
                    useCenter = false,
                    topLeft = progressTopLeft,
                    size = progressSize,
                    style = Stroke(width = 4.6.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    color = Color.White.copy(alpha = 0.96f),
                    startAngle = loadingRotation.value + loadingSweep.value - 7f,
                    sweepAngle = 7f,
                    useCenter = false,
                    topLeft = progressTopLeft,
                    size = progressSize,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )
            }
            }
        }

        Box(
            modifier = Modifier
                .size(diameter)
                .clip(CircleShape)
                .background(
                    brush = Brush.radialGradient(
                        listOf(
                            neonTokens?.centerInner ?: YosraColors.ButtonCenter,
                            neonTokens?.centerOuter ?: YosraColors.ButtonEdge,
                        ),
                    ),
                    shape = CircleShape,
                )
                .semantics { contentDescription = buttonLabel },
            contentAlignment = Alignment.Center,
        ) {
            if (gpuGlow && neonTokens != null) {
                val tuned = neonTokens
                val innerBlurPx = with(density) { tuned.innerGlowBlur.dp.toPx() }
                GpuBlurredRing(
                    modifier = Modifier.matchParentSize(),
                    blurPx = innerBlurPx,
                    pulse = null,
                    resting = tuned.glowDisconnected,
                    glide = connectExit,
                    glideBreath = ringBreath,
                    glideIdle = tuned.glowDisconnected,
                    glideSettled = if (state == ConnectionState.CONNECTED) 1f else tuned.glowDisconnected,
                    colorAlpha = tuned.innerGlowAlpha,
                ) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val outerRadius = size.minDimension / 2f - 2.dp.toPx()
                    rotate(tuned.gradientAngle, center) {
                        drawCircle(
                            brush = neonSweep(tuned.gradientStart, tuned.gradientEnd, center),
                            radius = outerRadius - tuned.innerGlowInset.dp.toPx(),
                            center = center,
                            style = Stroke(width = tuned.ringWidth.dp.toPx()),
                        )
                    }
                }
            }
            Canvas(modifier = Modifier.matchParentSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val outerRadius = size.minDimension / 2f - 2.dp.toPx()
                val neonDisc = com.yosra.vpn.ui.theme.YosraThemeState.isNeon
                if (neonDisc) {
                    val tuned = neonTokens
                    if (tuned != null && !gpuGlow) {
                    val exit = connectExit.value
                    val breath = if (exit > 0.001f) ringBreath.value else 1f
                    val idle = tuned.glowDisconnected
                    val settled = if (state == ConnectionState.CONNECTED) 1f else idle
                    val inward = lerp(settled, idle * breath, exit)
                        rotate(tuned.gradientAngle, center) {
                    drawBlurredNeonRing(
                        center = center,
                                radius = outerRadius - tuned.innerGlowInset.dp.toPx(),
                                stroke = tuned.ringWidth.dp.toPx(),
                                blur = tuned.innerGlowBlur.dp.toPx(),
                                alpha = (tuned.innerGlowAlpha * inward).toInt().coerceIn(0, 255),
                        buffer = innerGlow,
                                gradientStart = tuned.gradientStart,
                                gradientEnd = tuned.gradientEnd,
                    )
                        }
                    }
                    return@Canvas
                }
                val glowIntensity = if (!gpuGlow && state == ConnectionState.CONNECTING) animatedGlow.value else 1f
                fun discRingBrush(alpha: Float): Brush {
                    if (!neonDisc) return SolidColor(accent.copy(alpha = alpha))
                    val magenta = Color(0xFFFF2BD6).copy(alpha = alpha)
                    val cyan = Color(0xFF22D3EE).copy(alpha = alpha)
                    return Brush.sweepGradient(
                        colorStops = arrayOf(
                            0.00f to magenta,
                            0.22f to magenta,
                            0.42f to cyan,
                            0.72f to cyan,
                            0.90f to magenta,
                            1.00f to magenta,
                        ),
                        center = center,
                    )
                }
                val inwardGain = when (state) {
                    ConnectionState.CONNECTED -> 1.15f
                    ConnectionState.CONNECTING -> glowIntensity
                    else -> 0.62f
                }
                if (neonDisc) {
                    listOf(
                        40.dp to 0.08f,
                        28.dp to 0.18f,
                        16.dp to 0.30f,
                        8.dp to 0.50f,
                    ).forEach { (width, alpha) ->
                        drawCircle(
                            brush = discRingBrush(alpha * inwardGain),
                            radius = outerRadius,
                            center = center,
                            style = Stroke(width = width.toPx()),
                            blendMode = BlendMode.Plus,
                        )
                    }
                }
                val discGlow = if (neonDisc) {
                    discRingBrush(0.34f * glowIntensity)
                } else {
                    SolidColor(accent.copy(alpha = 0.34f * glowIntensity))
                }
                val discRing = if (neonDisc) {
                    discRingBrush(1f)
                } else {
                    Brush.sweepGradient(
                        listOf(
                            accent,
                            Color.White.copy(alpha = 0.90f),
                            accent,
                            accent.copy(alpha = 0.76f),
                            accent,
                        ),
                        center = center,
                    )
                }
                drawCircle(
                    brush = discGlow,
                    radius = outerRadius,
                    center = center,
                    style = Stroke(width = 10.dp.toPx()),
                )
                drawCircle(
                    brush = discRing,
                    radius = outerRadius,
                    center = center,
                    style = Stroke(width = 3.2.dp.toPx()),
                )
                val arcBounds = androidx.compose.ui.geometry.Size(
                    size.width - 4.dp.toPx(),
                    size.height - 4.dp.toPx(),
                )
                val arcTopLeft = Offset(2.dp.toPx(), 2.dp.toPx())
                if (neonDisc) {
                    drawArc(
                        brush = discRingBrush(0.20f * inwardGain),
                        startAngle = 208f,
                        sweepAngle = 104f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcBounds,
                        style = Stroke(width = 4.dp.toPx()),
                        blendMode = BlendMode.Plus,
                    )
                }
                drawArc(
                    brush = if (neonDisc) discRingBrush(0.70f) else SolidColor(Color.White.copy(alpha = 0.34f)),
                    startAngle = 208f,
                    sweepAngle = 104f,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcBounds,
                    style = Stroke(width = 0.9.dp.toPx()),
                )
                if (neonDisc) {
                    drawCircle(
                        brush = discRingBrush(0.18f * inwardGain),
                        radius = outerRadius - 6.dp.toPx(),
                        center = center,
                        style = Stroke(width = 4.dp.toPx()),
                        blendMode = BlendMode.Plus,
                    )
                }
                drawCircle(
                    brush = if (neonDisc) discRingBrush(0.95f) else SolidColor(YosraColors.ButtonInnerRing),
                    radius = outerRadius - 6.dp.toPx(),
                    center = center,
                    style = Stroke(width = 1.1.dp.toPx()),
                )
            }

            val neonFace = neonTokens != null
            val iconTint = when {
                neonTokens == null -> accent
                state == ConnectionState.CONNECTED || state == ConnectionState.DISCONNECTING -> neonTokens.iconActive
                else -> neonTokens.iconIdle
            }
            val labelColor = when {
                neonTokens == null -> accent
                state == ConnectionState.CONNECTED || state == ConnectionState.DISCONNECTING -> neonTokens.labelActive
                else -> neonTokens.labelIdle
            }
            val labelBase = when {
                emphasizePersianLabel && diameter < 150.dp -> 14f
                emphasizePersianLabel -> 18f
                buttonLabel.length > 11 -> 10.5f
                else -> 13f
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier
                        .size(diameter * (neonTokens?.iconScale ?: 0.21f))
                        .then(
                            if (neonTokens != null && cometVisible) {
                                Modifier.graphicsLayer {
                                    val exit = connectExit.value
                                    alpha = if (exit > 0.001f) lerp(1f, iconBreath.value, exit) else 1f
                                }
                            } else {
                                Modifier
                            },
                        ),
                )
                Spacer(Modifier.height(if (diameter < 150.dp) 4.dp else 8.dp))
                Text(
                    text = buttonLabel,
                    color = labelColor,
                    fontSize = (labelBase * ((neonTokens?.labelSize ?: 13f) / 13f)).sp,
                    fontWeight = if (neonTokens != null) {
                        FontWeight(if (emphasizePersianLabel) neonTokens.labelWeightFa else neonTokens.labelWeight)
                    } else if (emphasizePersianLabel) {
                        FontWeight.Bold
                    } else {
                        FontWeight.SemiBold
                    },
                    fontFamily = localizedFont,
                    letterSpacing = if (isPersian) 0.sp else 0.55.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        textDirection = if (isPersian) TextDirection.Rtl else TextDirection.Content,
                        shadow = when {
                            neonFace -> Shadow(
                                color = labelColor.copy(alpha = neonTokens?.labelGlowAlpha ?: 0.55f),
                                offset = Offset.Zero,
                                blurRadius = neonTokens?.labelGlowBlur ?: 10f,
                            )
                            emphasizePersianLabel -> Shadow(
                                color = accent.copy(alpha = 0.42f),
                                offset = Offset.Zero,
                                blurRadius = 9f,
                            )
                            else -> null
                        },
                    ),
                )
            }
        }

        if (neonTokens != null) {
            ConnectingComet(neonTokens, diameter, cometOrbit, cometSweep, connectExit)
        }
    }
}

@Composable
internal fun ConnectionStatus(state: ConnectionState, accent: Color) {
    val isPersian = LocalHomePersian.current
    val localizedFont = homeLocalizedFont()
    val context = LocalContext.current
    val panelStore = remember(context) { ConnectPanelStore.get(context) }
    val engineMode = rememberDisplayedEngineMode()
    val statusPanel by panelStore.status.collectAsStateWithLifecycle()
    val stepsPanel by panelStore.steps.collectAsStateWithLifecycle()
    val advancedStore = remember(context) { AdvancedSettingsStore(context) }
    val advanced by advancedStore.state.collectAsStateWithLifecycle()
    val torStatus by TorStatusStore.status.collectAsStateWithLifecycle()
    val powStatus by PowStatusStore.status.collectAsStateWithLifecycle()
    val routeProgress by ConnectionStateStore.routeProgress.collectAsStateWithLifecycle()
    val killSwitchBlocking by NetworkGuardStore.blocking.collectAsStateWithLifecycle()
    var showRouteProgress by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state) {
        if (state != ConnectionState.CONNECTING) {
            showRouteProgress = false
            return@LaunchedEffect
        }
        showRouteProgress = false
        delay(CONNECTING_ROUTE_HINT_DELAY_MS)
        showRouteProgress = true
    }
    val status = when {
        killSwitchBlocking && state == ConnectionState.ERROR ->
            homeText("Internet blocked", "اینترنت مسدود است")
        else -> when (state) {
            ConnectionState.DISCONNECTED -> homeText("Disconnected", "وصل نیست")
            ConnectionState.CONNECTING -> {
                val detail = powStatus.detail.trim()
                when {
                    engineMode.isPow && detail.startsWith("SIM changed") ->
                        homeText("SIM changed…", "سیم‌کارت عوض شد…")
                    else -> homeText("Connecting...", "در حال اتصال…")
                }
            }
            ConnectionState.CONNECTED -> homeText("Connected", "وصل شد")
            ConnectionState.DISCONNECTING -> homeText("Disconnecting...", "در حال قطع...")
            ConnectionState.ERROR -> homeText("Connection failed", "اتصال برقرار نشد")
        }
    }
    val connectingHint = when {
        engineMode.isTor -> homeText(
            TorStatusCopy.connectingHint(
                persian = false,
                percent = torStatus.bootstrapPercent,
                phase = torStatus.phase,
                detail = torStatus.detail,
                showRouteProgress = showRouteProgress,
            ),
            TorStatusCopy.connectingHint(
                persian = true,
                percent = torStatus.bootstrapPercent,
                phase = torStatus.phase,
                detail = torStatus.detail,
                showRouteProgress = showRouteProgress,
            ),
        )
        engineMode.isPow -> homeText(
            PowStatusCopy.connectingHint(
                persian = false,
                percent = powStatus.progressPercent,
                phase = powStatus.phase,
                detail = powStatus.detail,
                showRouteProgress = showRouteProgress,
            ),
            PowStatusCopy.connectingHint(
                persian = true,
                percent = powStatus.progressPercent,
                phase = powStatus.phase,
                detail = powStatus.detail,
                showRouteProgress = showRouteProgress,
            ),
        )
        else -> when {
            showRouteProgress && routeProgress.isActive -> homeText(
                "Connecting with route ${routeProgress.current}/${routeProgress.total}",
                "اتصال با مسیر ${routeProgress.current}/${routeProgress.total}",
            )
            else -> homeText("Establishing a secure tunnel", "در حال ساخت اتصال امن")
        }
    }
    val hint = when {
        killSwitchBlocking && state == ConnectionState.ERROR -> homeText(
            "Kill switch is on · tap to reconnect",
            "کلید قطع اضطراری روشن است · برای وصل دوباره بزن",
        )
        else -> when (state) {
        ConnectionState.DISCONNECTED -> homeText("Tap the button to connect", "برای وصل شدن، دکمه رو بزن")
        ConnectionState.CONNECTING -> connectingHint
        ConnectionState.CONNECTED -> when {
            engineMode.isTor -> if (advanced.connectionMode == CONNECTION_MODE_PROXY) {
                homeText("Local Tor SOCKS only · no device VPN", "فقط SOCKS محلی Tor · بدون VPN دستگاه")
            } else {
                homeText("Device VPN is routing through Tor", "VPN دستگاه از Tor می‌گذره")
            }
            engineMode.isPow -> if (advanced.connectionMode == CONNECTION_MODE_PROXY) {
                homeText("Local Yosra EoW SOCKS only · no device VPN", "فقط SOCKS محلی Yosra EoW · بدون VPN دستگاه")
            } else {
                homeText("Device VPN is routing through Yosra EoW", "VPN دستگاه از Yosra EoW می‌گذره")
            }
            engineMode.isOpenVpn -> homeText(
                "Device VPN is routing through your OpenVPN config",
                "VPN دستگاه از کانفیگ OpenVPN تو می‌گذره",
            )
            engineMode.isWireGuard -> homeText(
                "Device VPN is routing through your WireGuard config",
                "VPN دستگاه از کانفیگ WireGuard تو می‌گذره",
            )
            else -> if (advanced.connectionMode == CONNECTION_MODE_PROXY) {
                homeText("Local SOCKS only · no device VPN", "فقط SOCKS محلی · بدون VPN دستگاه")
            } else {
                homeText("Your connection is secure", "اتصال شما امنه")
            }
        }
        ConnectionState.DISCONNECTING -> homeText("Closing the secure tunnel", "در حال بستن اتصال امن")
        ConnectionState.ERROR -> when {
            engineMode.isTor && torStatus.detail.isNotBlank() -> homeText(
                torStatus.detail,
                TorStatusCopy.errorHint(true, torStatus.detail) ?: torStatus.detail,
            )
            engineMode.isPow && powStatus.detail.isNotBlank() -> homeText(
                powStatus.detail,
                PowStatusCopy.errorHint(true, powStatus.detail) ?: powStatus.detail,
            )
            else -> homeText("Tap retry to try again", "دوباره امتحان کن")
        }
        }
    }

    val neonStatus = styleTokens()
    val statusColor = if (neonStatus != null && !neonStatus.statusUseAccent) neonStatus.statusColor else accent
    val showProgressInfo = (state == ConnectionState.CONNECTING || state == ConnectionState.ERROR) &&
        (statusPanel == ConnectPanelMode.CLOSED ||
            (engineMode.isPow && stepsPanel == ConnectPanelMode.CLOSED))
    val reopen = connectPanelText(R.string.connect_panel_reopen)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedContent(
                targetState = status,
                transitionSpec = {
                    (fadeIn(tween(260)) + scaleIn(initialScale = 0.92f, animationSpec = tween(260)))
                        .togetherWith(fadeOut(tween(180)) + scaleOut(targetScale = 1.05f, animationSpec = tween(180)))
                },
                label = "yosra-status-text",
            ) { animatedStatus ->
            Text(
                text = animatedStatus,
                color = statusColor,
                fontSize = neonStatus?.statusSize?.sp ?: 15.sp,
                fontWeight = if (neonStatus != null) FontWeight(neonStatus.statusWeight) else FontWeight.Medium,
                fontFamily = localizedFont,
                textAlign = TextAlign.Center,
                style = TextStyle(
                    textDirection = if (isPersian) TextDirection.Rtl else TextDirection.Content,
                ),
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 48.dp)
                    .then(if (neonStatus != null) Modifier.graphicsLayer { alpha = neonStatus.statusAlpha } else Modifier),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = hint,
                color = neonStatus?.hintColor ?: YosraColors.TextSecondary,
                fontSize = neonStatus?.hintSize?.sp ?: 11.5.sp,
                fontWeight = if (neonStatus != null) FontWeight(neonStatus.hintWeight) else FontWeight.Normal,
                fontFamily = localizedFont,
                textAlign = TextAlign.Center,
                style = TextStyle(
                    textDirection = if (isPersian) TextDirection.Rtl else TextDirection.Content,
                ),
                modifier = Modifier
                    .padding(horizontal = (neonStatus?.hintPad ?: 28f).dp)
                    .then(if (neonStatus != null) Modifier.graphicsLayer { alpha = neonStatus.hintAlpha } else Modifier),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // The overlay is measured after the text so the icon cannot resize the status area.
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 320.dp).fillMaxWidth()) {
                AnimatedVisibility(
                    visible = showProgressInfo,
                    modifier = Modifier.align(Alignment.TopEnd).offset(y = (-8).dp),
                    enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.8f, animationSpec = tween(200)),
                    exit = fadeOut(tween(200)) + scaleOut(targetScale = 0.8f, animationSpec = tween(200)),
                ) {
                    ReopenPanelsButton(
                        label = reopen,
                        onClick = {
                            if (statusPanel == ConnectPanelMode.CLOSED) {
                                panelStore.setStatus(ConnectPanelMode.COLLAPSED)
                            }
                            if (stepsPanel == ConnectPanelMode.CLOSED) {
                                panelStore.setSteps(ConnectPanelMode.COLLAPSED)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ReopenPanelsButton(label: String, onClick: () -> Unit) {
    val tokens = styleTokens()
    val accent = tokens?.gradientEnd ?: YosraColors.ConnectingCyan
    val shape = RoundedCornerShape(8.dp)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .sizeIn(minWidth = 40.dp, minHeight = 40.dp)
            .semantics { contentDescription = label }
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = false, radius = 18.dp, color = accent.copy(alpha = 0.22f)),
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(24.dp)
                .background(accent.copy(alpha = if (pressed) 0.20f else 0.08f), shape)
                .border(1.dp, accent.copy(alpha = 0.42f), shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.ListAlt,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

private const val CONNECTING_ROUTE_HINT_DELAY_MS = 2_000L

@Composable
internal fun PowConnectSheet(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val panelStore = remember(context) { ConnectPanelStore.get(context) }
    val panelMode by panelStore.steps.collectAsStateWithLifecycle()
    val engineMode = rememberDisplayedEngineMode()
    val powStatus by PowStatusStore.status.collectAsStateWithLifecycle()
    val protonStatus by ProtonStepStore.status.collectAsStateWithLifecycle()
    val status = if (engineMode.isOpenVpn) protonStatus else powStatus
    val connection by ConnectionStateStore.state.collectAsStateWithLifecycle()
    val previousConnection = remember { mutableStateOf(connection) }
    LaunchedEffect(connection, engineMode.isPow, engineMode.isOpenVpn) {
        val enteredError = connection == ConnectionState.ERROR &&
            previousConnection.value != ConnectionState.ERROR
        previousConnection.value = connection
        if ((engineMode.isPow || engineMode.isOpenVpn) && enteredError) {
            panelStore.setSteps(ConnectPanelMode.OPEN)
        }
    }
    if (!engineMode.isPow && !engineMode.isOpenVpn) return
    val visible = connection == ConnectionState.CONNECTING || connection == ConnectionState.ERROR
    if (!visible || status.steps.isEmpty() || panelMode == ConnectPanelMode.CLOSED) return
    val persian = LocalHomePersian.current
    val font = homeLocalizedFont()
    val rows = remember(status.steps, persian) { powStepRows(status.steps, persian) }
    val scroll = rememberScrollState()
    LaunchedEffect(rows.size, rows.lastOrNull()) {
        scroll.animateScrollTo(scroll.maxValue)
    }
    val shape = RoundedCornerShape(18.dp)
    val paint = connectPanelPaint(primary = true)
    val done = rows.count { it.state == PowStepState.DONE }
    val current = rows.firstOrNull { it.state == PowStepState.RUNNING }
        ?: rows.firstOrNull { it.state == PowStepState.FAILED }
        ?: rows.lastOrNull()
    var dragDown by remember { mutableFloatStateOf(0f) }
    CompositionLocalProvider(
        LocalLayoutDirection provides if (persian) LayoutDirection.Rtl else LayoutDirection.Ltr,
    ) {
        Box(
            modifier
                .fillMaxWidth()
                .animateContentSize(tween(250, easing = FastOutSlowInEasing)),
            contentAlignment = Alignment.BottomCenter,
        ) {
        AnimatedContent(
            targetState = panelMode == ConnectPanelMode.OPEN,
            transitionSpec = {
                ContentTransform(
                    fadeIn(tween(250)),
                    fadeOut(tween(250)),
                    sizeTransform = null,
                )
            },
            label = "steps-panel-fold",
        ) { expanded ->
        if (!expanded) {
            CollapsedConnectSteps(
                title = current?.title.orEmpty(),
                scanAccepted = current?.scanAccepted,
                state = when (current?.state) {
                    PowStepState.DONE -> MiniStepState.DONE
                    PowStepState.FAILED -> MiniStepState.FAILED
                    PowStepState.RUNNING -> MiniStepState.RUNNING
                    null -> null
                },
                done = done,
                total = rows.size,
                paint = paint,
                onExpand = { panelStore.setSteps(ConnectPanelMode.OPEN) },
            )
        } else Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(paint.background)
                .border(1.dp, paint.border.copy(alpha = 0.75f), shape)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragStart = { dragDown = 0f },
                            onVerticalDrag = { _, dy -> if (dy > 0f) dragDown += dy },
                            onDragEnd = {
                                if (dragDown > 48.dp.toPx()) panelStore.setSteps(ConnectPanelMode.COLLAPSED)
                                dragDown = 0f
                            },
                            onDragCancel = { dragDown = 0f },
                        )
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = homeText("Connection steps", "مراحل اتصال"),
                    color = YosraColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = font,
                    textAlign = TextAlign.Start,
                    style = TextStyle(textDirection = if (persian) TextDirection.Rtl else TextDirection.Ltr),
                )
                ConnectPanelCount(done, rows.size, paint.border)
                Spacer(Modifier.weight(1f))
                ConnectPanelActions(
                    onCollapse = { panelStore.setSteps(ConnectPanelMode.COLLAPSED) },
                    onClose = { panelStore.setSteps(ConnectPanelMode.CLOSED) },
                )
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(YosraColors.Divider),
            )
            Column(
                modifier = Modifier
                    .heightIn(max = 220.dp)
                    .verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rows.forEach { row -> PowStepLine(row, persian, font) }
            }
        }
        }
        }
    }
}

@Composable
internal fun CollapsedConnectSteps(
    title: String,
    state: MiniStepState?,
    scanAccepted: Boolean? = null,
    done: Int,
    total: Int,
    paint: ConnectPanelPaint,
    onExpand: () -> Unit,
) {
    val fraction = if (total == 0) 0f else done.toFloat() / total.toFloat()
    val expandLabel = connectPanelText(R.string.connect_panel_expand)
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(paint.background)
            .border(1.dp, paint.border.copy(alpha = 0.75f), shape)
            .clickable(role = Role.Button, onClickLabel = expandLabel, onClick = onExpand),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state != null && state != MiniStepState.PENDING && state != MiniStepState.SKIPPED) {
                Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                    when (state) {
                        MiniStepState.DONE -> Icon(
                            Icons.Rounded.Check, null, tint = YosraColors.ScanAcceptedGreen, modifier = Modifier.size(14.dp),
                        )
                        MiniStepState.FAILED -> Icon(
                            Icons.Rounded.Close, null, tint = YosraColors.ScanRejectedRed, modifier = Modifier.size(14.dp),
                        )
                        MiniStepState.RUNNING -> CircularProgressIndicator(
                            color = paint.border,
                            trackColor = paint.border.copy(alpha = 0.15f),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp),
                        )
                        else -> Unit
                    }
                }
            }
            Text(
                text = title,
                color = when (scanAccepted) {
                    true -> YosraColors.ScanAcceptedGreen
                    false -> YosraColors.ScanRejectedRed
                    null -> YosraColors.TextPrimary
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = homeLocalizedFont(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(textDirection = if (LocalHomePersian.current) TextDirection.Rtl else TextDirection.Ltr),
                modifier = Modifier.weight(1f),
            )
            ConnectPanelCount(done, total, paint.border)
            Icon(
                Icons.Rounded.ExpandLess,
                null,
                tint = YosraColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.08f))) {
            Box(
                Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .height(3.dp)
                    .background(paint.border),
            )
        }
    }
}

private data class PowStepCopy(val title: String, val detail: String = "")

/**
 * Maps raw engine steps to concise display rows: diagnostic-only steps are
 * demoted to the raw log, per-candidate scan rows collapse into one counts
 * summary and details keep only carrier/exit, country, IP family and counts.
 */
private fun powStepRows(
    steps: List<com.yosra.vpn.engine.pow.PowStep>,
    persian: Boolean,
): List<ConciseStepRow> = ConciseStepCopy.powRows(steps, persian) { text, fa ->
    val copy = stageLabel(text, fa)
    copy.title to copy.detail
}

@Composable
private fun PowStepLine(row: ConciseStepRow, persian: Boolean, font: androidx.compose.ui.text.font.FontFamily?) {
    // Scanned candidates carry their outcome in colour, as asked:
    // accepted green, rejected red, in both themes via theme tokens.
    val titleColor = when (row.scanAccepted) {
        true -> YosraColors.ScanAcceptedGreen
        false -> YosraColors.ScanRejectedRed
        null -> when (row.state) {
            PowStepState.DONE -> YosraColors.TextPrimary.copy(alpha = 0.88f)
            PowStepState.FAILED -> YosraColors.TextPrimary.copy(alpha = 0.88f)
            PowStepState.RUNNING -> YosraColors.TextPrimary
        }
    }
    val direction = TextStyle(textDirection = if (persian) TextDirection.Rtl else TextDirection.Ltr)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
                .background(
                    when (row.state) {
                        PowStepState.DONE -> YosraColors.ScanAcceptedGreen.copy(alpha = 0.14f)
                        PowStepState.FAILED -> YosraColors.ScanRejectedRed.copy(alpha = 0.14f)
                        PowStepState.RUNNING -> Color.Transparent
                    },
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            when (row.state) {
                PowStepState.DONE -> Icon(
                    Icons.Rounded.Check,
                    contentDescription = null,
                    tint = YosraColors.ScanAcceptedGreen,
                    modifier = Modifier.size(13.dp),
                )
                PowStepState.FAILED -> Icon(
                    Icons.Rounded.Close,
                    contentDescription = null,
                    tint = YosraColors.ScanRejectedRed,
                    modifier = Modifier.size(13.dp),
                )
                PowStepState.RUNNING -> CircularProgressIndicator(
                    color = YosraColors.ConnectingCyan,
                    trackColor = YosraColors.ConnectingCyan.copy(alpha = 0.15f),
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            val title = if (row.repeats > 1) {
                row.title + " " + homeLtr("×${row.repeats}")
            } else {
                row.title
            }
            Text(
                text = homeLatinDigits(if (persian) localizePersian(title) else title),
                color = titleColor,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                fontWeight = if (row.state == PowStepState.RUNNING) FontWeight.Medium else FontWeight.Normal,
                fontFamily = font,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Start,
                style = direction,
            )
            if (row.detail.isNotBlank()) {
                Text(
                    text = homeLatinDigits(if (persian) localizePersian(row.detail) else row.detail),
                    color = when (row.scanAccepted) {
                        true -> YosraColors.ScanAcceptedGreen
                        false -> YosraColors.ScanRejectedRed
                        null -> if (row.state == PowStepState.FAILED) {
                            YosraColors.ScanRejectedRed.copy(alpha = 0.8f)
                        } else {
                            YosraColors.TextSecondary
                        }
                    },
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Default,
                    maxLines = if (row.ipv6Hint) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    style = direction,
                )
            }
            if (row.ipv6Hint) {
                val context = LocalContext.current
                Text(
                    text = homeText("Open APN settings", "باز کردن تنظیمات APN"),
                    color = YosraColors.ConnectingCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = font,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .border(0.75.dp, YosraColors.CardBorder, RoundedCornerShape(8.dp))
                        .clickable {
                            val actions = listOf(
                                Settings.ACTION_APN_SETTINGS,
                                Settings.ACTION_WIRELESS_SETTINGS,
                                Settings.ACTION_SETTINGS,
                            )
                            for (action in actions) {
                                val opened = runCatching {
                                    context.startActivity(
                                        Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }.isSuccess
                                if (opened) break
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

private fun lastWord(text: String): String = text.trim().substringAfterLast(" ").trimEnd('.')

private fun scanLabel(body: String): PowStepCopy {
    val parts = body.split(' ')
    val address = parts.firstOrNull().orEmpty()
    val reason = when (parts.getOrNull(1)) {
        "trying" -> return PowStepCopy("اسکن آدرس", address)
        "400" -> "این آدرس دروازه MASQUE نیست"
        "access-denied" -> "گواهی دستگاه پذیرفته نشد"
        "certificate" -> "گواهی ناشناخته"
        "timeout" -> "پاسخی نیامد"
        "reset" -> "اتصال وسط دست‌دهی قطع شد"
        "eof" -> "دست‌دهی TLS نیمه‌کاره ماند"
        else -> "آدرس رد شد"
    }
    return PowStepCopy("رد شد: $reason", address)
}

private fun psiphonRoute(label: String): String = when {
    label.startsWith("domain-fronted") -> "Psiphon · CDN"
    label.startsWith("direct through WARP") -> "Psiphon · WARP"
    else -> label
}

private fun handshakeCountryFa(detail: String): String = when (detail) {
    "DE" -> "آلمان"
    "NL" -> "هلند"
    "FR" -> "فرانسه"
    "GB" -> "انگلیس"
    "US" -> "آمریکا"
    "CA" -> "کانادا"
    "SE" -> "سوئد"
    else -> "خاموش، چون خروجی سایفون یا خروجی خارجی WARP انتخاب شده"
}

private fun carrierDetailFa(detail: String): String = detail
    .replace("auto (H3 first, H2 fallback)", "خودکار (H3 اول، H2 جایگزین)")
    .replace("MASQUE HTTP/2", "MASQUE روی HTTP/2")
    .replace("MASQUE HTTP/3", "MASQUE روی HTTP/3")
    .replace("gool foreign WARP exit auto", "گول، خروجی خارجی WARP، کشور خودکار")
    .replace("gool foreign WARP exit NL", "گول، خروجی خارجی WARP، هلند")
    .replace("gool foreign WARP exit GB", "گول، خروجی خارجی WARP، انگلیس")
    .replace("gool foreign WARP exit FI", "گول، خروجی خارجی WARP، فنلاند")
    .replace("gool foreign WARP exit US", "گول، خروجی خارجی WARP، آمریکا")
    .trim()

private fun stageLabel(text: String, persian: Boolean): PowStepCopy {
    if (!persian) {
        return when {
            text.startsWith("Proton test started") -> PowStepCopy("Testing Proton servers", text.removePrefix("Proton test started · ").trim())
            text.startsWith("Proton server selected") -> PowStepCopy("Proton server selected", text.removePrefix("Proton server selected ").trim())
            text.startsWith("Proton test failed") -> PowStepCopy("No Proton server answered")
            text.startsWith("Proton test cancelled") -> PowStepCopy("Proton test cancelled")
            text.startsWith("Proton connecting") -> PowStepCopy("Connecting to Proton", text.removePrefix("Proton connecting · ").trim())
            text.startsWith("Proton handshake") -> PowStepCopy("Proton handshake verified", text.removePrefix("Proton handshake verified · ").trim())
            text.startsWith("Proton TUN") -> PowStepCopy("Proton tunnel", text.removePrefix("Proton TUN ").trim())
            text.startsWith("Proton speed accepted") -> PowStepCopy("Proton speed accepted", text.removePrefix("Proton speed accepted ").trim())
            text.startsWith("Proton speed below") -> PowStepCopy("Proton speed below minimum", text.removePrefix("Proton speed below minimum ").trim())
            text.startsWith("Proton speed not measured") -> PowStepCopy("Proton speed not measured")
            text.startsWith("Proton data verified") -> PowStepCopy("Proton data verified", text.removePrefix("Proton data verified · ").trim())
            text.startsWith("Proton connected") -> PowStepCopy("Proton connected", text.removePrefix("Proton connected · ").trim())
            text.startsWith("Proton failed") -> PowStepCopy("Proton connection failed", text.removePrefix("Proton failed · ").trim())
            text.startsWith("MASQUE accepted") -> PowStepCopy("MASQUE connected", lastWord(text))
            text.startsWith("MASQUE gateway selected") ->
                PowStepCopy("Gateway selected", lastWord(text))
            text.startsWith("Gateway scan started") ->
                PowStepCopy("Gateway scan started", text.removePrefix("Gateway scan started").trim().trimStart('·').trim())
            text.startsWith("Gateway scan progress") ->
                PowStepCopy("Scanning gateways", text.removePrefix("Gateway scan progress ").trim())
            text.startsWith("WARP exit location") ->
                PowStepCopy("WARP exit location", text.removePrefix("WARP exit location ").trim())
            text.startsWith("WARP identity refused") ->
                PowStepCopy("WARP identity refused; requesting a new one")
            text.startsWith("Registering WARP identity") -> PowStepCopy("Registering WARP identity")
            text.startsWith("WARP identity ready") -> PowStepCopy("WARP identity ready")
            text.startsWith("Trying saved gateway") -> PowStepCopy("Trying saved gateway")
            text.startsWith("Saved gateways did not answer") -> PowStepCopy(
                "Saved gateways did not answer; scanning fresh",
            )
            text.startsWith("IPv6 unavailable") -> PowStepCopy(
                "IPv6 is not available on this network; scanning with IPv4",
            )
            text.startsWith("IPv6 scan found no gateway") -> PowStepCopy(
                "IPv6 scan found no gateway; scanning with IPv4",
            )
            text.startsWith("Reconnecting: scanning") -> PowStepCopy(
                "Reconnecting: scanning for a gateway",
            )
            text.startsWith("Bigger-pool scan") -> PowStepCopy(
                "Bigger-pool scan: fast scan returned only rejected gateways",
            )
            text.startsWith("No usable gateway found") -> PowStepCopy("No usable gateway found")
            text.startsWith("WARP tunnel established") -> PowStepCopy("WARP tunnel established")
            text.startsWith("WARP SOCKS listening") -> PowStepCopy("WARP tunnel ready")
            text.startsWith("Trying saved clean address") -> PowStepCopy("Trying saved address", lastWord(text))
            text.startsWith("Saved clean address accepted") -> PowStepCopy("Saved address answered", lastWord(text))
            text.startsWith("Saved clean HTTP/2 address") -> PowStepCopy("New clean address saved", lastWord(text))
            text.startsWith("MASQUE start via") -> PowStepCopy(
                "Starting MASQUE over " + text.removePrefix("MASQUE start via ").substringBefore(" with"),
            )
            text.startsWith("Scan ") && !text.startsWith("Scan finished") -> {
                val parts = text.removePrefix("Scan ").split(' ')
                val title = if (parts.getOrNull(1) == "trying") "Scanning address" else "Rejected: ${parts.drop(1).joinToString(" ")}"
                PowStepCopy(title, parts.firstOrNull().orEmpty())
            }
            text.startsWith("Turbo scan again") -> PowStepCopy(
                "Turbo scan again: previous gateway did not pass",
            )
            text.startsWith("Previously rejected gateway rechecked") -> PowStepCopy(
                "Previously rejected gateway returned; checking again (" +
                    text.substringAfterLast("(").removeSuffix(")") + ")",
                text.removePrefix("Previously rejected gateway rechecked ")
                    .substringBefore(" (").trim(),
            )
            text.startsWith("Balanced pool scan: stopping") -> PowStepCopy(
                "Balanced pool scan: stopping after 10 accepted or 45s",
            )
            text.startsWith("Balanced pool scan stopped") -> PowStepCopy(
                "Balanced pool scan stopped",
                text.substringAfter(":").trim(),
            )
            text.startsWith("Gateway pool ready") -> PowStepCopy(
                "Candidate pool from this scan",
                text.substringAfter(":").trim(),
            )
            text.startsWith("Gateway from same scan pool") -> PowStepCopy(
                "Gateway from the same scan pool; no new scan",
                text.removePrefix("Gateway from same scan pool ")
                    .substringBefore(";").trim(),
            )
            text.startsWith("Cached gateway failed; scanning once") -> PowStepCopy(
                "Cached gateway failed; scanning once to build the candidate pool",
            )
            text.startsWith("Gateway slow") -> PowStepCopy(
                "Gateway slow (" + text.substringAfter("(").substringBefore(")") +
                    if ("scanning again (turbo)" in text) {
                        "); scanning again (turbo)"
                    } else {
                        "); trying the next gateway from the same scan pool"
                    },
                text.substringAfter(") ").substringBefore(";").trim(),
            )
            text.startsWith("Gateway speed accepted") -> PowStepCopy(
                "Gateway speed accepted (" +
                    text.substringAfter("(").substringBefore(")") + ")",
                text.substringAfter(") ").trim(),
            )
            text.startsWith("Gateway speed check failed; retrying") -> PowStepCopy(
                "Gateway speed check failed; retrying the same gateway",
            )
            text.startsWith("Gateway speed check failed") -> PowStepCopy(
                if ("scanning again (turbo)" in text) {
                    "Gateway speed check failed; scanning again (turbo)"
                } else {
                    "Gateway speed check failed; trying the next gateway from the same scan pool"
                },
            )
            text.startsWith("Carrier TLS handshake failed") -> PowStepCopy(
                if ("scanning again (turbo)" in text) {
                    "Carrier TLS handshake failed; scanning again (turbo)"
                } else {
                    "Carrier TLS handshake failed; trying the next gateway from the same scan pool"
                },
                text.removePrefix("Carrier TLS handshake failed ")
                    .substringBefore(";").trim(),
            )
            text.startsWith("No gateway passed the speed check") -> PowStepCopy(
                "No gateway passed the speed check; connection not started",
            )
            text.startsWith("No gateway passed verification") -> PowStepCopy(
                "No gateway passed verification; connection not started",
            )
            text.startsWith("MASQUE carrier start") -> PowStepCopy(
                "MASQUE carrier: " + text.removePrefix("MASQUE carrier start ").substringBefore(" ·"),
            )
            text.startsWith("Carrier type") -> PowStepCopy("Carrier type", text.removePrefix("Carrier type ").trim())
            text.startsWith("STUN opener") -> PowStepCopy(
                "STUN opener",
                when (text.removePrefix("STUN opener ").trim()) {
                    "stun" -> "always STUN"
                    "quic-v2" -> "QUIC v2 only, no STUN"
                    "off" -> "off"
                    else -> "auto"
                },
            )
            text.startsWith("Carrier priority") -> PowStepCopy("Carrier priority", text.removePrefix("Carrier priority").trim().trimStart(':').trim())
            text.startsWith("Network IPv6") -> PowStepCopy(
                "Network IPv6: " + text.removePrefix("Network IPv6 ").trim(),
            )
            text.startsWith("IPv6 hint") -> PowStepCopy(
                "Suggestion: IPv6 is off on this network",
                "Turning IPv6 on in the APN (protocol IPv4/IPv6) may help",
            )
            text.startsWith("Network handover") -> PowStepCopy("Network handover", "path carries nothing")
            text.startsWith("Chained exit: raising") -> PowStepCopy("Chained exit", "raising WARP entry")
            text.startsWith("Chained exit: WARP entry up") -> PowStepCopy("Chained exit", "testing exit inside tunnel")
            text.contains("exit verified:") ->
                PowStepCopy(text.substringBefore(" exit verified") + " exit verified", text.substringAfter("exit verified:").trim())
            text.startsWith("Exit country requested") -> PowStepCopy("Exit country", text.removePrefix("Exit country ").trim())
            text.startsWith("Psiphon country") && "retrying same country" in text ->
                PowStepCopy("Psiphon country not connected yet", "retrying same country")
            text.startsWith("MASQUE scan wave") && "result:" in text ->
                PowStepCopy("MASQUE scan wave result", text.substringAfter("result:").trim())
            text.startsWith("MASQUE scan wave") ->
                PowStepCopy("MASQUE deep scan wave", text.substringAfter(":").trim())
            text.startsWith("MASQUE scan result") ->
                PowStepCopy("MASQUE scan result", text.substringAfter(":").trim())
            text.startsWith("MASQUE known gateways result") ->
                PowStepCopy("Known gateways result", text.substringAfter(":").trim())
            text.startsWith("MASQUE clean edges result") ->
                PowStepCopy("Clean edges result", text.substringAfter(":").trim())
            text.startsWith("MASQUE H2 scan") ->
                PowStepCopy("MASQUE HTTP/2 scan", text.substringAfter(":").trim())
            text.startsWith("MASQUE HTTP/3 pin") ->
                PowStepCopy("HTTP/3 pin kept", text.substringAfter(":").trim())
            else -> PowStepCopy(text)
        }
    }
    return when {
        text.startsWith("Proton test started") -> PowStepCopy("تست سرورهای Proton", text.removePrefix("Proton test started · ").trim())
        text.startsWith("Proton server selected") -> PowStepCopy("سرور Proton انتخاب شد", text.removePrefix("Proton server selected ").trim())
        text.startsWith("Proton test failed") -> PowStepCopy("هیچ سرور Proton جواب نداد")
        text.startsWith("Proton test cancelled") -> PowStepCopy("تست Proton لغو شد")
        text.startsWith("Proton connecting") -> PowStepCopy("اتصال به Proton", text.removePrefix("Proton connecting · ").trim())
        text.startsWith("Proton handshake") -> PowStepCopy("هندشیک Proton تأیید شد", text.removePrefix("Proton handshake verified · ").trim())
        text.startsWith("Proton TUN") -> PowStepCopy("تونل Proton", text.removePrefix("Proton TUN ").trim())
        text.startsWith("Proton speed accepted") -> PowStepCopy("سرعت Proton قبول شد", text.removePrefix("Proton speed accepted ").trim())
        text.startsWith("Proton speed below") -> PowStepCopy("سرعت Proton زیر حداقل است", text.removePrefix("Proton speed below minimum ").trim())
        text.startsWith("Proton speed not measured") -> PowStepCopy("سرعت Proton سنجیده نشد")
        text.startsWith("Proton data verified") -> PowStepCopy("دادهٔ Proton تأیید شد", text.removePrefix("Proton data verified · ").trim())
        text.startsWith("Proton connected") -> PowStepCopy("Proton وصل شد", text.removePrefix("Proton connected · ").trim())
        text.startsWith("Proton failed") -> PowStepCopy("اتصال Proton ناموفق بود", text.removePrefix("Proton failed · ").trim())
        text.startsWith("Starting Yosra EoW") -> PowStepCopy("راه‌اندازی Yosra EoW")
        text.startsWith("Reconnecting for country") -> PowStepCopy("اتصال دوباره برای کشور انتخاب‌شده", lastWord(text))
        text.startsWith("Connecting MASQUE") -> PowStepCopy("اتصال به MASQUE")
        text.startsWith("Starting Psiphon directly") -> PowStepCopy("راه‌اندازی تونل امن", "Psiphon")
        text.startsWith("Starting Psiphon through") ->
            PowStepCopy("راه‌اندازی تونل امن", "Psiphon · " + text.removePrefix("Starting Psiphon through ").trim())
        text.startsWith("Starting Psiphon") -> PowStepCopy("راه‌اندازی تونل امن")
        text.startsWith("Trying UDP/1701") -> PowStepCopy("امتحان UDP/1701")
        text.startsWith("Trying saved clean address") -> PowStepCopy("امتحان آی‌پی ذخیره‌شده", lastWord(text))
        text.startsWith("Trying ") -> PowStepCopy("امتحان مسیر بعدی", psiphonRoute(text.removePrefix("Trying ").trim()))
        text.startsWith("Creating device") -> PowStepCopy("ساخت VPN دستگاه")
        text.startsWith("Routing device") -> PowStepCopy("هدایت ترافیک به تونل")
        text.startsWith("Yosra EoW ready") -> PowStepCopy("اتصال برقرار شد")
        text.startsWith("Clean HTTP/2 list:") -> PowStepCopy("آی‌پی‌های تمیز HTTP/2", text.substringAfter(":").trim())
        text.startsWith("Clean list empty") -> PowStepCopy("آی‌پی تمیزی نیست؛ شروع اسکن HTTP/2")
        text.startsWith("Every saved address failed. Scan was not started") ->
            PowStepCopy("همه آی‌پی‌های ذخیره‌شده رد شدند (این حالت اسکن ندارد)")
        text.startsWith("Saved addresses failed") -> PowStepCopy("آی‌پی‌های ذخیره‌شده جواب ندادند؛ شروع اسکن HTTP/2")
        text.startsWith("Saved clean address accepted") -> PowStepCopy("آی‌پی ذخیره‌شده جواب داد", lastWord(text))
        text.startsWith("Saved clean address rejected") -> PowStepCopy("آی‌پی ذخیره‌شده جواب نداد")
        text.startsWith("Scanning HTTP/2") -> PowStepCopy("اسکن HTTP/2 برای آی‌پی جدید")
        text.startsWith("Saved clean HTTP/2 address") -> PowStepCopy("آی‌پی تمیز جدید ذخیره شد", lastWord(text))
        text.startsWith("HTTP/2 started") -> PowStepCopy("انتخاب HTTP/2")
        text.startsWith("Scan finished") -> PowStepCopy("اسکن تمام شد؛ همین روش ادامه دارد")
        text.startsWith("Scan ") -> scanLabel(text.removePrefix("Scan "))
        text.startsWith("MASQUE accepted") -> PowStepCopy("اتصال MASQUE برقرار شد", lastWord(text))
        text.startsWith("MASQUE start via") ->
            PowStepCopy("شروع MASQUE روی " + text.removePrefix("MASQUE start via ").substringBefore(" with").trim())
        text.startsWith("MASQUE start") -> PowStepCopy("شروع MASQUE")
        text.startsWith("No usable MASQUE") ->
            PowStepCopy("هیچ دروازه MASQUE جواب نداد", text.substringAfter("(", "").substringBefore(")"))
        text.startsWith("Certificate refused during") || text.startsWith("This certificate was refused") ->
            PowStepCopy("گواهی وسط اسکن رد شد؛ گرفتن گواهی جدید")
        text.startsWith("Certificate refused") -> PowStepCopy("گواهی رد شد؛ گرفتن گواهی جدید")
        text.startsWith("Certificate ") -> PowStepCopy("این گواهی هم رد شد؛ گرفتن گواهی بعدی")
        text.startsWith("New certificate saved") -> PowStepCopy("گواهی جدید ذخیره شد؛ ادامه جستجو")
        text.startsWith("New certificate issued") -> PowStepCopy("گواهی جدید صادر شد؛ امتحان دوباره دروازه‌ها")
        text.startsWith("Could not refresh the MASQUE certificate") -> PowStepCopy("تمدید گواهی MASQUE نشد")
        text.startsWith("Tunnel did not stay up") -> PowStepCopy(
            "تونل روی این آدرس پایدار نماند؛ اسکن دوباره",
            text.removePrefix("Tunnel did not stay up on ").substringBefore(". "),
        )
        text.startsWith("UDP/1701 did not answer, trying TCP") -> PowStepCopy("UDP/1701 جواب نداد؛ امتحان TCP")
        text.startsWith("UDP/1701 did not answer") -> PowStepCopy("UDP/1701 جواب نداد")
        text.startsWith("MASQUE carrier start") -> PowStepCopy(
            "حامل MASQUE: " + text.removePrefix("MASQUE carrier start ").substringBefore(" ·"),
        )
        text.startsWith("Carrier type") -> PowStepCopy("نوع حامل", carrierDetailFa(text.removePrefix("Carrier type ").trim()))
        text.startsWith("STUN opener") -> PowStepCopy(
            "بازکنندهٔ STUN",
            when (text.removePrefix("STUN opener ").trim()) {
                "stun" -> "همیشه STUN"
                "quic-v2" -> "فقط QUIC v2، بدون STUN"
                "off" -> "خاموش"
                else -> "خودکار"
            },
        )
        text.startsWith("Foreign WARP exit") -> PowStepCopy(
            "خروجی خارجی WARP",
            when (text.removePrefix("Foreign WARP exit ").trim()) {
                "auto" -> "کشور خودکار"
                "NL" -> "هلند"
                "GB" -> "انگلیس"
                "FI" -> "فنلاند"
                "US" -> "آمریکا"
                else -> "خاموش، چون خروجی سایفون انتخاب شده"
            },
        )
        text.startsWith("Waiting for handshake helper") -> PowStepCopy(
            "منتظر سایفون هندشیک",
            handshakeCountryFa(text.removePrefix("Waiting for handshake helper ").trim()),
        )
        text.startsWith("Handshake helper") -> PowStepCopy(
            "سایفون هندشیک",
            handshakeCountryFa(text.removePrefix("Handshake helper ").trim()),
        )
        text.startsWith("Carrier priority") -> PowStepCopy(
            "اولویت حامل",
            text.removePrefix("Carrier priority").trim().trimStart(':').trim()
                .replace("carried nothing, trying", "داده رد نکرد؛ امتحان")
                .replace("carried data", "داده رد کرد")
                .replace("neither H3 nor H2 carried data", "هیچ‌کدام داده رد نکردند"),
        )
        text.startsWith("Network IPv6") -> PowStepCopy(
            "IPv6 شبکه: " + when (text.removePrefix("Network IPv6 ").trim().substringBefore(" ")) {
                "on" -> "روشن"
                "off" -> "خاموش"
                else -> "نامشخص"
            },
            text.substringAfter("·", "").trim(),
        )
        text.startsWith("IPv6 hint") -> PowStepCopy(
            "پیشنهاد: IPv6 روی این شبکه خاموش است",
            "روشن‌کردن IPv6 در APN (پروتکل IPv4/IPv6) ممکن است کمک کند",
        )
        text.startsWith("Network handover") -> PowStepCopy("جابه‌جایی شبکه", "مسیر داده رد نمی‌کند")
        text.startsWith("Chained exit: raising") -> PowStepCopy("خروجی زنجیره‌ای", "بالا آوردن ورودی WARP")
        text.startsWith("Chained exit: WARP entry up") -> PowStepCopy("خروجی زنجیره‌ای", "تست خروجی از داخل تونل")
        text.contains("exit verified:") -> PowStepCopy(
            "خروجی " + text.substringBefore(" exit verified") + " تأیید شد",
            text.substringAfter("exit verified:").trim()
                .replace("requested", "درخواستی").replace("actual", "واقعی")
                .replace("automatic country", "کشور خودکار"),
        )
        text.startsWith("Exit country requested") -> PowStepCopy(
            "کشور خروجی",
            text.removePrefix("Exit country ").trim()
                .replace("requested", "درخواستی").replace("actual", "واقعی")
                .replace("automatic country", "کشور خودکار"),
        )
        text.startsWith("Psiphon country") && "retrying same country" in text ->
            PowStepCopy("سایفون هنوز در کشور انتخابی وصل نشده", "تلاش دوباره در همان کشور")
        text.startsWith("MASQUE scan wave") && "result:" in text ->
            PowStepCopy("نتیجهٔ موج اسکن MASQUE", text.substringAfter("result:").trim())
        text.startsWith("MASQUE scan wave") ->
            PowStepCopy("موج اسکن عمیق MASQUE", text.substringAfter(":").trim())
        text.startsWith("MASQUE scan result") ->
            PowStepCopy("نتیجهٔ اسکن MASQUE", text.substringAfter(":").trim())
        text.startsWith("MASQUE known gateways result") ->
            PowStepCopy("نتیجهٔ دروازه‌های شناخته‌شده", text.substringAfter(":").trim())
        text.startsWith("MASQUE clean edges result") ->
            PowStepCopy("نتیجهٔ لبه‌های تمیز", text.substringAfter(":").trim())
        text.startsWith("MASQUE H2 scan") ->
            PowStepCopy("اسکن HTTP/2", text.substringAfter(":").trim())
        text.startsWith("MASQUE HTTP/3 pin") ->
            PowStepCopy("حالت HTTP/3 ثابت ماند", text.substringAfter(":").trim())
        text.startsWith("Verifying carrier TLS handshake") ->
            PowStepCopy(
                "در حال تأیید هندشیک TLS حامل",
                text.removePrefix("Verifying carrier TLS handshake ").trim(),
            )
        text.startsWith("Verifying WARP data path") ->
            PowStepCopy("در حال بررسی مسیر دادهٔ WARP")
        text.startsWith("Carrier TLS handshake verified") ->
            PowStepCopy("هندشیک TLS حامل تأیید شد", lastWord(text))
        text.startsWith("Carrier TLS handshake failed") ->
            PowStepCopy(
                if ("scanning again (turbo)" in text) {
                    "هندشیک TLS حامل تأیید نشد؛ اسکن سریع دوباره"
                } else {
                    "هندشیک TLS حامل تأیید نشد؛ امتحان گیت‌وی بعدی از همان مخزن اسکن"
                },
                text.removePrefix("Carrier TLS handshake failed ").substringBefore(";").trim(),
            )
        text.startsWith("Turbo scan again") -> PowStepCopy(
            "اسکن سریع دوباره: گیت‌وی قبلی به حد نصاب نرسید",
        )
        text.startsWith("Previously rejected gateway rechecked") -> PowStepCopy(
            "گیت‌وی قبلاً ردشده برگشت؛ دوباره بررسی می‌شود (" + when (
                text.substringAfterLast("(").removeSuffix(")")
            ) {
                "speed" -> "سرعت کم"
                "tls" -> "هندشیک TLS"
                "dead" -> "پاسخ نداده بود"
                else -> "سنجش نامعتبر"
            } + ")",
            text.removePrefix("Previously rejected gateway rechecked ")
                .substringBefore(" (").trim(),
        )
        text.startsWith("Balanced pool scan: stopping") -> PowStepCopy(
            "اسکن متعادل با مخزن بزرگ‌تر: توقف بعد از ۱۰ قبول‌شده یا ۴۵ ثانیه",
        )
        text.startsWith("Balanced pool scan stopped") -> PowStepCopy(
            "اسکن متعادل متوقف شد",
            text.substringAfter(":").trim()
                .replace("no new gateway for", "بدون گیت‌وی تازه به مدت")
                .replace("scan window", "پنجرهٔ اسکن")
                .replace("accepted", "قبول‌شده"),
        )
        text.startsWith("Gateway pool ready") -> PowStepCopy(
            "مخزن کاندیداهای همین اسکن آماده شد",
            text.substringAfter(":").trim()
                .replace("candidates from this scan", "کاندیدا از همین اسکن"),
        )
        text.startsWith("Gateway from same scan pool") -> PowStepCopy(
            "گیت‌وی بعدی از همان مخزن اسکن؛ اسکن تازه‌ای نشد",
            text.removePrefix("Gateway from same scan pool ")
                .substringBefore(";").trim(),
        )
        text.startsWith("Cached gateway failed; scanning once") -> PowStepCopy(
            "گیت‌وی ذخیره‌شده رد شد؛ یک اسکن برای ساخت مخزن کاندیداها",
        )
        text.startsWith("Carrier TLS handshake not verified") ->
            PowStepCopy("هندشیک TLS حامل تأیید نشد؛ اتصال شروع نشد")
        text.startsWith("Checking gateway speed before connecting") ->
            PowStepCopy("سنجش سرعت گیت‌وی پیش از اتصال")
        text.startsWith("Gateway speed check failed; retrying") ->
            PowStepCopy("سنجش سرعت انجام نشد؛ تلاش دوباره روی همان گیت‌وی")
        text.startsWith("Gateway speed check failed; scanning") ->
            PowStepCopy("سنجش سرعت انجام نشد؛ اسکن سریع دوباره")
        text.startsWith("Gateway speed check failed; trying") ->
            PowStepCopy("سنجش سرعت انجام نشد؛ امتحان گیت‌وی بعدی از همان مخزن اسکن")
        text.startsWith("No gateway passed the speed check") ->
            PowStepCopy("هیچ گیت‌وی از تست سرعت رد نشد؛ اتصال شروع نشد")
        text.startsWith("No gateway passed verification") ->
            PowStepCopy("هیچ گیت‌وی تأیید نشد؛ اتصال شروع نشد")
        text.startsWith("Gateway slow") && "returning" in text ->
            PowStepCopy(
                "گیت‌وی کند است (" + text.substringAfter("(").substringBefore(")") +
                    ")؛ بازگشت به سریع‌ترین گیت‌وی پیدا‌شده",
            )
        text.startsWith("Gateway slow") ->
            PowStepCopy(
                "گیت‌وی کند است (" + text.substringAfter("(").substringBefore(")") +
                    if ("scanning again (turbo)" in text) {
                        ")؛ اسکن سریع دوباره"
                    } else {
                        ")؛ امتحان گیت‌وی بعدی از همان مخزن اسکن"
                    },
                text.substringAfter(") ").substringBefore(";").trim(),
            )
        text.startsWith("Gateway speed accepted") ->
            PowStepCopy(
                "سرعت گیت‌وی قبول شد (" + text.substringAfter("(").substringBefore(")") + ")",
                text.substringAfter(") ").trim(),
            )
        text.startsWith("Fast ranking: connected without a speed check") &&
            "background" in text ->
            PowStepCopy("حالت سریع: بدون سنجش سرعت وصل شد؛ جستجوی حامل سریع‌تر در پس‌زمینه")
        text.startsWith("Fast ranking: connected without a speed check") ->
            PowStepCopy("حالت سریع: بدون سنجش سرعت وصل شد")
        text.startsWith("Fast ranking: WARP entry connected without a speed check") ->
            PowStepCopy("حالت سریع: ورودی WARP بدون سنجش سرعت وصل شد")
        text.startsWith("Fast ranking: current gateway") ->
            PowStepCopy(
                "حالت سریع: سرعت گیت‌وی فعلی (" +
                    text.substringAfter("current gateway ").substringBefore(";") +
                    ")؛ جستجوی حامل سریع‌تر در پس‌زمینه",
            )
        text.startsWith("Fast ranking: searching for a faster carrier") ->
            PowStepCopy("حالت سریع: جستجوی حامل سریع‌تر در پس‌زمینه")
        text.startsWith("Fast ranking: switching to a faster carrier") ->
            PowStepCopy(
                "حالت سریع: سویچ به حامل سریع‌تر (" +
                    text.substringAfter("(").substringBefore(")") +
                    ")؛ اتصال کوتاه دوباره",
            )
        text.startsWith("Fast ranking: no faster carrier found") ->
            PowStepCopy("حالت سریع: حامل سریع‌تری پیدا نشد؛ روی همین اتصال می‌مانیم")
        text.startsWith("Fast ranking: background search stopped") ->
            PowStepCopy("حالت سریع: جستجوی پس‌زمینه متوقف شد تا اتصال زنده آسیب نبیند")
        text.startsWith("Gateway replaced") ->
            PowStepCopy("گیت‌وی جایگزین شد؛ در حال اتصال دوباره")
        text.startsWith("Gateway scan started") -> PowStepCopy(
            "اسکن گیت‌وی شروع شد",
            text.removePrefix("Gateway scan started").trim().trimStart('·').trim()
                .replace("thorough", "دقیق")
                .replace("balanced", "متعادل")
                .replace("turbo", "سریع")
                .replace("verified", "تأییدشده")
                .replace("ironclad", "بررسی واقعی")
                .replace("candidates", "کاندیدا"),
        )
        text.startsWith("Gateway scan progress") -> PowStepCopy(
            "در حال اسکن گیت‌وی‌ها",
            text.removePrefix("Gateway scan progress ").trim()
                .replace("accepted", "قبول‌شده"),
        )
        text.startsWith("MASQUE gateway selected") ->
            PowStepCopy("گیت‌وی انتخاب شد", lastWord(text))
        text.startsWith("WARP exit location") && "rejected" in text ->
            PowStepCopy("کشور خروجی WARP رد شد", text.removePrefix("WARP exit location ").substringBefore(" ").trim())
        text.startsWith("WARP exit location") ->
            PowStepCopy("کشور خروجی WARP", text.removePrefix("WARP exit location ").trim())
        text.startsWith("WARP identity refused") ->
            PowStepCopy("هویت WARP رد شد؛ درخواست هویت جدید")
        text.startsWith("Registering WARP identity") -> PowStepCopy("ثبت هویت WARP")
        text.startsWith("WARP identity ready") -> PowStepCopy("هویت WARP آماده شد")
        text.startsWith("Trying saved gateway") -> PowStepCopy("امتحان گیت‌وی ذخیره‌شده")
        text.startsWith("Saved gateways did not answer") -> PowStepCopy(
            "گیت‌وی‌های ذخیره‌شده جواب ندادند؛ اسکن تازه شروع شد",
        )
        text.startsWith("IPv6 unavailable") -> PowStepCopy(
            "IPv6 روی این شبکه نیست؛ اسکن با IPv4 انجام می‌شود",
        )
        text.startsWith("IPv6 scan found no gateway") -> PowStepCopy(
            "اسکن IPv6 گیت‌وی پیدا نکرد؛ اسکن با IPv4 انجام می‌شود",
        )
        text.startsWith("Reconnecting: scanning") -> PowStepCopy(
            "اتصال مجدد: در حال اسکن برای پیدا کردن گیت‌وی",
        )
        text.startsWith("Bigger-pool scan") -> PowStepCopy(
            "اسکن با مخزن بزرگ‌تر: اسکن سریع فقط گیت‌وی‌های ردشده را برگرداند",
        )
        text.startsWith("No usable gateway found") -> PowStepCopy("هیچ گیت‌وی سالمی پیدا نشد")
        text.startsWith("WARP tunnel established") -> PowStepCopy("تونل WARP برقرار شد")
        text.startsWith("WARP SOCKS listening") -> PowStepCopy("تونل WARP آماده شد")
        text.startsWith("MASQUE ready") -> PowStepCopy("MASQUE آماده شد")
        text.startsWith("Handshake helper off") -> PowStepCopy(
            "سایفون هندشیک",
            "خاموش، چون خروجی سایفون یا خروجی خارجی WARP انتخاب شده",
        )
        text.startsWith("Chain entry fallback result") ->
            PowStepCopy("ورودی زنجیره‌ای با حامل خودکار بالا آمد")
        text.startsWith("Chain entry fallback") ->
            PowStepCopy("ورودی زنجیره‌ای نشد؛ امتحان حامل خودکار")
        text.startsWith("Reconnect: clean restart") ->
            PowStepCopy("اتصال دوباره از اول بعد از تلاش ناموفق")
        text.startsWith("Psiphon exit country requested") -> PowStepCopy(
            "کشور خروجی سایفون",
            text.substringAfter("requested").trim().trimStart(':').trim()
                .replace("automatic country", "کشور خودکار"),
        )
        text.startsWith("Foreign WARP exit needs the handshake helper") ->
            PowStepCopy("خروجی خارجی WARP بدون سایفون هندشیک شروع نشد")
        text.startsWith("EoW core") ->
            PowStepCopy("هستهٔ EoW برای این دستگاه در برنامه نیست")
        text.startsWith("Yosra EoW connect failed") || text.startsWith("Yosra EoW reconnect failed") ->
            PowStepCopy("اتصال Yosra EoW برقرار نشد")
        text.startsWith("Psiphon method") -> PowStepCopy(
            "سایفون با روش " + text.removePrefix("Psiphon method ").substringBefore(" ") +
                " وصل شد" +
                if ("slower method" in text) " (روش کندتر؛ روش سریع وصل نشد)" else "",
        )
        text.startsWith("Official Aether core failed") ->
            PowStepCopy("هستهٔ رسمی Aether اجرا نشد")
        else -> PowStepCopy(PowStatusCopy.errorHint(true, text) ?: "مرحلهٔ اتصال")
    }
}

@Composable
internal fun FeatureCard(accent: Color, compact: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(if (compact) 15.dp else 17.dp)
    Row(
        modifier = modifier
            .height(if (compact) 86.dp else 94.dp)
            .shadow(
                elevation = 6.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.45f),
                spotColor = Color.Black.copy(alpha = 0.55f),
            )
            .background(YosraColors.Surface.copy(alpha = 0.77f), shape)
            .border(0.75.dp, YosraColors.CardBorder, shape)
            .padding(horizontal = 5.dp, vertical = if (compact) 8.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FeatureItem(
            Icons.Outlined.VerifiedUser,
            homeText("Secure", "امن"),
            homeText("Encrypted", "رمزگذاری‌شده"),
            accent,
            compact,
            Modifier.weight(1f),
        )
        FeatureDivider()
        FeatureItem(
            Icons.Rounded.Bolt,
            homeText("Fast", "سریع"),
            homeText("Optimized", "بهینه"),
            accent,
            compact,
            Modifier.weight(1f),
        )
        FeatureDivider()
        FeatureItem(
            Icons.Rounded.Wifi,
            homeText("Stable", "پایدار"),
            homeText("Reliable", "قابل‌اعتماد"),
            accent,
            compact,
            Modifier.weight(1f),
        )
    }
}

@Composable
private fun FeatureItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    compact: Boolean,
    modifier: Modifier,
) {
    val localizedFont = homeLocalizedFont()
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(if (compact) 21.dp else 23.dp),
        )
        Spacer(Modifier.height(if (compact) 3.dp else 4.dp))
        Text(
            text = title,
            color = YosraColors.TextPrimary,
            fontSize = if (compact) 11.5.sp else 12.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = localizedFont,
        )
        Spacer(Modifier.height(1.dp))
        Text(
            text = subtitle,
            color = YosraColors.TextSecondary,
            fontSize = if (compact) 9.5.sp else 10.sp,
            fontWeight = FontWeight.Normal,
            fontFamily = localizedFont,
        )
    }
}

private fun neonSweep(start: Color, end: Color, center: Offset): Brush =
    Brush.sweepGradient(
        colorStops = arrayOf(
            0.00f to end,
            0.22f to end,
            0.42f to start,
            0.78f to start,
            1.00f to end,
        ),
        center = center,
    )

@Composable
private fun GpuBlurredRing(
    modifier: Modifier,
    blurPx: Float,
    pulse: State<Float>?,
    resting: Float,
    colorAlpha: Float,
    glide: State<Float>? = null,
    glideBreath: State<Float>? = null,
    glideIdle: Float = resting,
    glideSettled: Float = resting,
    content: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit,
) {
    val effect = remember(blurPx) {
        if (blurPx < 1f) {
            null
        } else {
            val sigma = blurPx * 0.57735f + 0.5f
            BlurEffect(sigma, sigma, TileMode.Decal)
        }
    }
    Box(
        modifier.graphicsLayer {
            val gain = if (glide != null) {
                val exit = glide.value
                val breath = if (exit > 0.001f && glideBreath != null) glideBreath.value else 1f
                lerp(glideSettled, glideIdle * breath, exit)
            } else if (pulse != null) {
                pulse.value
            } else {
                resting
            }
            alpha = (colorAlpha * gain / 255f).coerceIn(0f, 1f)
            scaleX = 1f
            scaleY = 1f
            clip = false
            renderEffect = effect
        },
    ) {
        Canvas(Modifier.matchParentSize(), onDraw = content)
    }
}

@Composable
internal fun BoxScope.ConnectingComet(
    tokens: NeonTokens,
    diameter: Dp,
    orbit: State<Float>,
    sweep: State<Float>,
    fade: State<Float>,
) {
    val strokes = remember { CometStrokes() }
    val visible by remember(fade) { derivedStateOf { fade.value > 0.001f } }
    val revision = remember { mutableIntStateOf(0) }
    val handler = remember { Handler(Looper.getMainLooper()) }
    val worker = remember(visible) {
        if (visible) CometMaskWorker(onReady = { source ->
            handler.post { if (!source.isClosed) revision.intValue++ }
        }) else null
    }
    DisposableEffect(worker) { onDispose { worker?.close() } }
    Canvas(Modifier.matchParentSize().graphicsLayer { clip = false }) {
        revision.intValue // A completed mask also redraws fixed/paused animation samples.
        val presence = fade.value
        if (presence <= 0.001f) return@Canvas
        val diameterPx = diameter.toPx()
        // All passes of one frame use the same animation sample.
        val frameOrbit = orbit.value
        val frameSweep = sweep.value
        val gpu = strokes.drawGpuGlows(this, tokens, diameterPx, frameOrbit, frameSweep, presence)
        val displayedSweep = if (!gpu && worker != null) {
            strokes.drawSoftwareGlowsAsync(this, tokens, diameterPx, frameOrbit, frameSweep, presence, worker)
        } else frameSweep
        strokes.drawTrail(this, tokens, diameterPx, frameOrbit, displayedSweep, presence, alphaScale = presence)
        strokes.drawHead(this, tokens, diameterPx, frameOrbit, presence)
    }
}

private class CometStrokes {
    private val trailPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
        isDither = true
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)
    }
    private val maskPaint = android.graphics.Paint(trailPaint)
    private val addPaint = android.graphics.Paint().apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)
    }
    private val recordPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
        isDither = true
    }
    private val path = android.graphics.Path()
    private val oval = android.graphics.RectF()
    private val colors = IntArray(7)
    private val stops = FloatArray(7)
    private var sweepShader: android.graphics.SweepGradient? = null
    private var shaderCx = Float.NaN
    private var shaderCy = Float.NaN
    private var shaderSpan = Float.NaN
    private var shaderStart = 0
    private var shaderEnd = 0
    private var farMaskRadius = Float.NaN
    private var nearMaskRadius = Float.NaN
    private var farMask: android.graphics.BlurMaskFilter? = null
    private var nearMask: android.graphics.BlurMaskFilter? = null
    private var glowGradient: android.graphics.SweepGradient? = null
    private var glowSource: android.graphics.SweepGradient? = null
    private val glowMatrix = android.graphics.Matrix()
    private val glowBoundsRect = android.graphics.RectF()
    // Each layer owns a small ring of full-resolution alpha masks. A far pass
    // must never overwrite pixels referenced by the near pass (or vice versa).
    private val farFrames = Array(3) { MaskFrame() }
    private val nearFrames = Array(3) { MaskFrame() }
    private var softwareFrame = 0
    private var asyncWorker: CometMaskWorker? = null
    private var asyncRequest: CometMaskRequest? = null
    private var asyncSlot = 0
    private var farNode: Any? = null
    private var nearNode: Any? = null
    private var farSigma = Float.NaN
    private var nearSigma = Float.NaN
    private var gpuFailed = false
    private var placedTrail: PlacedTrail? = null
    private var placedTokens: NeonTokens? = null
    private var placedDiameter = Float.NaN
    private var placedWidth = Float.NaN
    private var placedHeight = Float.NaN
    private var placedDensity = Float.NaN
    private var placedSpan = Float.NaN
    private var placedOrbit = Float.NaN

    fun drawGpuGlows(
        scope: androidx.compose.ui.graphics.drawscope.DrawScope,
        tokens: NeonTokens,
        diameterPx: Float,
        orbit: Float,
        sweep: Float,
        fade: Float,
    ): Boolean {
        if (gpuFailed || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        if (fade <= 0.001f) return true
        return drawGpuGlows31(scope, tokens, diameterPx, orbit, sweep, fade)
    }

    private fun drawGpuGlows31(
        scope: androidx.compose.ui.graphics.drawscope.DrawScope,
        tokens: NeonTokens,
        diameterPx: Float,
        orbit: Float,
        sweep: Float,
        fade: Float,
    ): Boolean {
        return try {
            val placed = place(scope, tokens, diameterPx, orbit, sweep) ?: return true
            val presence = fade
            scope.drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                glowNode(
                    native = native,
                    placed = placed,
                    far = true,
                    blurPx = with(scope) { tokens.connectFarBlur.dp.toPx() },
                    layerAlpha = tokens.connectFarAlpha,
                    presence = presence,
                    width = scope.size.width.toInt().coerceAtLeast(1),
                    height = scope.size.height.toInt().coerceAtLeast(1),
                )
                glowNode(
                    native = native,
                    placed = placed,
                    far = false,
                    blurPx = with(scope) { tokens.connectNearBlur.dp.toPx() },
                    layerAlpha = tokens.connectNearAlpha,
                    presence = presence,
                    width = scope.size.width.toInt().coerceAtLeast(1),
                    height = scope.size.height.toInt().coerceAtLeast(1),
                )
            }
            true
        } catch (error: Throwable) {
            gpuFailed = true
            false
        }
    }

    private fun glowNode(
        native: android.graphics.Canvas,
        placed: PlacedTrail,
        far: Boolean,
        blurPx: Float,
        layerAlpha: Float,
        presence: Float,
        width: Int,
        height: Int,
    ) {
        if (blurPx < 1f || layerAlpha <= 0.001f || width < 2 || height < 2) return
        val sigma = blurPx * 0.57735f + 0.5f
        val node = renderNode(far)
        node.setPosition(0, 0, width, height)
        node.setClipToBounds(false)
        val cached = if (far) farSigma else nearSigma
        if (cached != sigma) {
            node.setRenderEffect(
                android.graphics.RenderEffect.createBlurEffect(
                    sigma,
                    sigma,
                    android.graphics.Shader.TileMode.DECAL,
                ),
            )
            if (far) farSigma = sigma else nearSigma = sigma
        }
        recordPaint.shader = placed.shader
        recordPaint.strokeWidth = placed.stroke
        recordPaint.alpha = (layerAlpha.coerceIn(0f, 1f) * presence * 255f).toInt().coerceIn(0, 255)
        val recording = node.beginRecording()
        recording.save()
        recording.rotate(placed.spin, placed.cx, placed.cy)
        recording.drawPath(path, recordPaint)
        recording.restore()
        node.endRecording()
        val checkpoint = native.saveLayer(blurredBounds(placed, blurPx, width, height), addPaint)
        native.drawRenderNode(node)
        native.restoreToCount(checkpoint)
    }

    private fun renderNode(far: Boolean): android.graphics.RenderNode {
        val current = (if (far) farNode else nearNode) as? android.graphics.RenderNode
        if (current != null) return current
        val created = android.graphics.RenderNode(if (far) "yosra-comet-far" else "yosra-comet-near")
        created.setClipToBounds(false)
        if (far) farNode = created else nearNode = created
        return created
    }

    fun drawTrail(
        scope: androidx.compose.ui.graphics.drawscope.DrawScope,
        tokens: NeonTokens,
        diameterPx: Float,
        orbit: Float,
        sweep: Float,
        fade: Float,
        alphaScale: Float,
    ) {
        if (fade <= 0.001f || alphaScale <= 0.001f) return
        val placed = place(scope, tokens, diameterPx, orbit, sweep) ?: return
        trailPaint.shader = placed.shader
        trailPaint.strokeWidth = placed.stroke
        trailPaint.alpha = (alphaScale.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
        scope.rotate(placed.spin, Offset(placed.cx, placed.cy)) {
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawPath(path, trailPaint)
            }
        }
    }

    fun drawSoftwareGlowsAsync(
        scope: androidx.compose.ui.graphics.drawscope.DrawScope,
        tokens: NeonTokens,
        diameterPx: Float,
        orbit: Float,
        sweep: Float,
        fade: Float,
        worker: CometMaskWorker,
    ): Float {
        if (asyncWorker !== worker) {
            asyncWorker = worker
            asyncRequest = null
        }
        if (worker.hasFailed) {
            drawSoftwareGlows(scope, tokens, diameterPx, orbit, sweep, fade)
            return sweep
        }
        val stroke = with(scope) { tokens.ringWidth.dp.toPx() }
        if (stroke < 0.5f || diameterPx < 1f) return sweep
        val farBlur = with(scope) { tokens.connectFarBlur.dp.toPx() }
        val nearBlur = with(scope) { tokens.connectNearBlur.dp.toPx() }
        val request = CometMaskRequest(
            scope.size.width.toInt().coerceAtLeast(1), scope.size.height.toInt().coerceAtLeast(1),
            diameterPx, stroke, sweep.coerceIn(8f, 350f), farBlur, nearBlur,
            tokens.connectFarAlpha > 0.001f && farBlur >= 1f,
            tokens.connectNearAlpha > 0.001f && nearBlur >= 1f,
        )
        if (!request.farVisible && !request.nearVisible) return sweep
        if (asyncRequest?.sameGeometry(request) == false) asyncRequest = null
        worker.request(request)
        worker.takeReady()?.let { pixels ->
            try {
                val ready = pixels.request
                if (ready.sameGeometry(request)) {
                    val slot = softwareFrame
                    softwareFrame = (softwareFrame + 1) % farFrames.size
                    if (ready.farVisible) farFrames[slot].upload(ready.width, ready.height, pixels.far!!)
                    if (ready.nearVisible) nearFrames[slot].upload(ready.width, ready.height, pixels.near!!)
                    asyncRequest = ready
                    asyncSlot = slot
                }
            } finally {
                worker.release(pixels)
            }
        }
        val prepared = asyncRequest ?: return sweep
        val placed = place(scope, tokens, diameterPx, orbit, prepared.span) ?: return sweep
        if (glowSource !== placed.shader) {
            glowSource = placed.shader
            glowGradient = android.graphics.SweepGradient(placed.cx, placed.cy, colors, stops)
        }
        glowMatrix.setRotate(placed.spin, placed.cx, placed.cy)
        glowGradient!!.setLocalMatrix(glowMatrix)
        val maxBlur = maxOf(farBlur, nearBlur)
        if (prepared.farVisible) drawPreparedMask(scope, placed, farFrames[asyncSlot],
            tokens.connectFarAlpha * fade, prepared, maxBlur)
        if (prepared.nearVisible) drawPreparedMask(scope, placed, nearFrames[asyncSlot],
            tokens.connectNearAlpha * fade, prepared, maxBlur)
        return prepared.span
    }

    private fun drawPreparedMask(
        scope: androidx.compose.ui.graphics.drawscope.DrawScope,
        placed: PlacedTrail,
        frame: MaskFrame,
        alpha: Float,
        request: CometMaskRequest,
        maxBlur: Float,
    ) {
        val mask = frame.uploadedShader!!
        mask.setLocalMatrix(glowMatrix)
        frame.paint.alpha = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        frame.paint.shader = android.graphics.ComposeShader(
            glowGradient!!, mask, android.graphics.PorterDuff.Mode.DST_IN,
        )
        scope.drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRect(blurredBounds(placed, maxBlur, request.width, request.height), frame.paint)
        }
    }

    fun drawSoftwareGlows(
        scope: androidx.compose.ui.graphics.drawscope.DrawScope,
        tokens: NeonTokens,
        diameterPx: Float,
        orbit: Float,
        sweep: Float,
        fade: Float,
    ) {
        if (fade <= 0.001f) return
        val placed = place(scope, tokens, diameterPx, orbit, sweep) ?: return
        val width = scope.size.width.toInt().coerceAtLeast(1)
        val height = scope.size.height.toInt().coerceAtLeast(1)
        val farBlur = with(scope) { tokens.connectFarBlur.dp.toPx() }
        val nearBlur = with(scope) { tokens.connectNearBlur.dp.toPx() }
        if (glowSource !== placed.shader) {
            glowSource = placed.shader
            glowGradient = android.graphics.SweepGradient(placed.cx, placed.cy, colors, stops)
        }
        glowMatrix.setRotate(placed.spin, placed.cx, placed.cy)
        glowGradient!!.setLocalMatrix(glowMatrix)
        val slot = softwareFrame
        softwareFrame = (softwareFrame + 1) % farFrames.size
        val maxBlur = maxOf(farBlur, nearBlur)
        if (tokens.connectFarAlpha > 0.001f && farBlur >= 1f) {
            if (farMaskRadius != farBlur) {
                farMask = android.graphics.BlurMaskFilter(farBlur, android.graphics.BlurMaskFilter.Blur.NORMAL)
                farMaskRadius = farBlur
            }
            drawMask(scope, placed, width, height, farFrames[slot], farMask!!,
                tokens.connectFarAlpha, fade, maxBlur)
        }
        if (tokens.connectNearAlpha > 0.001f && nearBlur >= 1f) {
            if (nearMaskRadius != nearBlur) {
                nearMask = android.graphics.BlurMaskFilter(nearBlur, android.graphics.BlurMaskFilter.Blur.NORMAL)
                nearMaskRadius = nearBlur
            }
            drawMask(scope, placed, width, height, nearFrames[slot], nearMask!!,
                tokens.connectNearAlpha, fade, maxBlur)
        }
    }

    private fun drawMask(
        scope: androidx.compose.ui.graphics.drawscope.DrawScope,
        placed: PlacedTrail,
        width: Int,
        height: Int,
        frame: MaskFrame,
        filter: android.graphics.BlurMaskFilter,
        layerAlpha: Float,
        fade: Float,
        maxBlur: Float,
    ) {
        val buffer = frame.prepare(width, height)
        maskPaint.shader = null
        maskPaint.color = android.graphics.Color.WHITE
        maskPaint.strokeWidth = placed.stroke
        maskPaint.maskFilter = filter
        maskPaint.xfermode = null
        maskPaint.alpha = (layerAlpha.coerceIn(0f, 1f) * fade * 255f).toInt().coerceIn(0, 255)
        frame.canvas!!.drawPath(path, maskPaint)
        // A fresh shader is created AFTER the pixels are complete. Reusing a
        // BitmapShader across generation changes can retain a stale native image.
        val mask = android.graphics.BitmapShader(
            buffer, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP,
        )
        mask.setLocalMatrix(glowMatrix)
        frame.paint.alpha = 255
        frame.paint.shader = android.graphics.ComposeShader(
            glowGradient!!, mask, android.graphics.PorterDuff.Mode.DST_IN,
        )
        scope.drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRect(blurredBounds(placed, maxBlur, width, height), frame.paint)
        }
    }

    private class MaskFrame {
        private var bitmap: android.graphics.Bitmap? = null
        var canvas: android.graphics.Canvas? = null
            private set
        var uploadedShader: android.graphics.BitmapShader? = null
            private set
        val paint = android.graphics.Paint().apply {
            isFilterBitmap = true
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)
        }

        fun upload(width: Int, height: Int, pixels: java.nio.ByteBuffer) {
            val buffer = prepare(width, height)
            pixels.rewind()
            buffer.copyPixelsFromBuffer(pixels)
            uploadedShader = android.graphics.BitmapShader(
                buffer, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP,
            )
        }

        fun prepare(width: Int, height: Int): android.graphics.Bitmap {
            var current = bitmap
            if (current == null || current.width != width || current.height != height) {
                current?.recycle()
                current = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ALPHA_8)
                bitmap = current
                canvas = android.graphics.Canvas(current)
            }
            current.eraseColor(android.graphics.Color.TRANSPARENT)
            return current
        }
    }

    private fun blurredBounds(placed: PlacedTrail, blurPx: Float, width: Int, height: Int): android.graphics.RectF {
        path.computeBounds(glowBoundsRect, true)
        glowMatrix.setRotate(placed.spin, placed.cx, placed.cy)
        glowMatrix.mapRect(glowBoundsRect)
        // Includes stroke caps and the complete Skia blur kernel, without shading
        // the transparent remainder of the component's rectangular layer.
        val padding = placed.stroke / 2f + blurPx * 2f + 4f
        glowBoundsRect.inset(-padding, -padding)
        glowBoundsRect.intersect(0f, 0f, width.toFloat(), height.toFloat())
        return glowBoundsRect
    }

    fun drawHead(
        scope: androidx.compose.ui.graphics.drawscope.DrawScope,
        tokens: NeonTokens,
        diameterPx: Float,
        orbit: Float,
        fade: Float,
    ) {
        val presence = fade
        if (presence <= 0.001f) return
        val orbitDeg = orbit
        val stroke = with(scope) { tokens.ringWidth.dp.toPx() }
        val radius = diameterPx / 2f + stroke / 2f
        val cx = scope.size.width / 2f
        val cy = scope.size.height / 2f
        val theta = Math.toRadians(orbitDeg.toDouble())
        val hx = cx + radius * cos(theta).toFloat()
        val hy = cy + radius * sin(theta).toFloat()
        val haloPx = with(scope) { 11.dp.toPx() }
        val headPx = with(scope) { tokens.connectHeadRadius.dp.toPx() }
        val head = Offset(hx, hy)
        scope.drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0f to tokens.gradientEnd.copy(alpha = 0.55f * presence),
                    1f to Color.Transparent,
                ),
                center = head,
                radius = haloPx,
            ),
            radius = haloPx,
            center = head,
            blendMode = BlendMode.Plus,
        )
        scope.drawCircle(
            color = Color(0xFFEBFFFF).copy(alpha = presence),
            radius = headPx,
            center = head,
        )
    }

    private fun place(
        scope: androidx.compose.ui.graphics.drawscope.DrawScope,
        tokens: NeonTokens,
        diameterPx: Float,
        orbit: Float,
        sweep: Float,
    ): PlacedTrail? {
        val stroke = with(scope) { tokens.ringWidth.dp.toPx() }
        if (stroke < 0.5f || diameterPx < 1f) return null
        val span = sweep.coerceIn(8f, 350f)
        val orbitDeg = orbit
        val cached = placedTrail
        if (cached != null && placedTokens === tokens && placedDiameter == diameterPx &&
            placedWidth == scope.size.width && placedHeight == scope.size.height &&
            placedDensity == scope.density && placedSpan == span && placedOrbit == orbitDeg
        ) return cached
        val cx = scope.size.width / 2f
        val cy = scope.size.height / 2f
        val radius = diameterPx / 2f + stroke / 2f
        oval.set(cx - radius, cy - radius, cx + radius, cy + radius)
        val head = 180f + span / 2f
        path.rewind()
        path.addArc(oval, head - span, span)
        val shader = sweepShader(cx, cy, span, tokens.gradientStart, tokens.gradientEnd)
        return PlacedTrail(shader, stroke, orbitDeg - head, cx, cy).also {
            placedTrail = it
            placedTokens = tokens
            placedDiameter = diameterPx
            placedWidth = scope.size.width
            placedHeight = scope.size.height
            placedDensity = scope.density
            placedSpan = span
            placedOrbit = orbitDeg
        }
    }

    private fun sweepShader(
        cx: Float,
        cy: Float,
        span: Float,
        gradientStart: Color,
        gradientEnd: Color,
    ): android.graphics.SweepGradient {
        val head = 180f + span / 2f
        val tail = 180f - span / 2f
        val at60 = head - span * 0.60f
        val at15 = head - span * 0.15f
        val after = (head + 1.15f).coerceAtMost(359.3f)
        stops[0] = 0f
        stops[1] = tail / 360f
        stops[2] = at60 / 360f
        stops[3] = at15 / 360f
        stops[4] = head / 360f
        stops[5] = after / 360f
        stops[6] = 1f
        for (index in 1 until stops.lastIndex) {
            if (stops[index] <= stops[index - 1]) {
                stops[index] = (stops[index - 1] + 0.0008f).coerceAtMost(0.998f)
            }
        }
        val startColor = colorWithAlpha(gradientStart, 0.5f)
        val endColor = colorWithAlpha(gradientEnd, 1f)
        colors[0] = 0
        colors[1] = 0
        colors[2] = startColor
        colors[3] = endColor
        colors[4] = 0xFFEBFFFF.toInt()
        colors[5] = 0
        colors[6] = 0
        val moved = sweepShader == null ||
            shaderCx != cx ||
            shaderCy != cy ||
            shaderStart != startColor ||
            shaderEnd != endColor ||
            kotlin.math.abs(shaderSpan - span) > 0.2f
        if (moved) {
            sweepShader = android.graphics.SweepGradient(cx, cy, colors, stops)
            shaderCx = cx
            shaderCy = cy
            shaderStart = startColor
            shaderEnd = endColor
            shaderSpan = span
        }
        return sweepShader!!
    }

    private class PlacedTrail(
        val shader: android.graphics.SweepGradient,
        val stroke: Float,
        val spin: Float,
        val cx: Float,
        val cy: Float,
    )
}

private fun colorWithAlpha(color: Color, alpha: Float): Int {
    val rgb = color.toArgb() and 0x00FFFFFF
    val channel = (alpha.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
    return (channel shl 24) or rgb
}

private class NeonGlowBuffer {
    var bitmap: android.graphics.Bitmap? = null
    val compositePaint = android.graphics.Paint()
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeCap = android.graphics.Paint.Cap.ROUND
    }
    private var maskBlur = Float.NaN
    private var mask: android.graphics.BlurMaskFilter? = null
    private var shaderCx = Float.NaN
    private var shaderCy = Float.NaN
    private var shaderStart = 0
    private var shaderEnd = 0
    private var keyWidth = -1
    private var keyHeight = -1
    private var keyRadius = Float.NaN
    private var keyStroke = Float.NaN
    private var keyBlur = Float.NaN
    private var keyAlpha = -1

    fun matches(
        width: Int,
        height: Int,
        center: Offset,
        radius: Float,
        stroke: Float,
        blur: Float,
        alpha: Int,
        start: Int,
        end: Int,
    ): Boolean = bitmap != null &&
        keyWidth == width &&
        keyHeight == height &&
        shaderCx == center.x &&
        shaderCy == center.y &&
        keyRadius == radius &&
        keyStroke == stroke &&
        keyBlur == blur &&
        keyAlpha == alpha &&
        shaderStart == start &&
        shaderEnd == end

    fun prepare(
        width: Int,
        height: Int,
        center: Offset,
        radius: Float,
        stroke: Float,
        blur: Float,
        alpha: Int,
        start: Int,
        end: Int,
    ): android.graphics.Bitmap {
        var current = this.bitmap
        if (current == null || current.width != width || current.height != height) {
            current?.recycle()
            current = android.graphics.Bitmap.createBitmap(
                width,
                height,
                android.graphics.Bitmap.Config.ARGB_8888,
            )
            this.bitmap = current
        }
        if (shaderCx != center.x || shaderCy != center.y || shaderStart != start || shaderEnd != end) {
            paint.shader = android.graphics.SweepGradient(
                center.x,
                center.y,
                intArrayOf(end, end, start, start, end),
                floatArrayOf(0f, 0.22f, 0.42f, 0.78f, 1f),
            )
            shaderCx = center.x
            shaderCy = center.y
            shaderStart = start
            shaderEnd = end
        }
        if (blur >= 1f) {
            if (maskBlur != blur) {
                mask = android.graphics.BlurMaskFilter(blur, android.graphics.BlurMaskFilter.Blur.NORMAL)
                maskBlur = blur
            }
            paint.maskFilter = mask
        } else {
            paint.maskFilter = null
            mask = null
            maskBlur = Float.NaN
        }
        paint.strokeWidth = stroke
        paint.alpha = alpha
        current.eraseColor(android.graphics.Color.TRANSPARENT)
        android.graphics.Canvas(current).drawCircle(center.x, center.y, radius, paint)
        keyWidth = width
        keyHeight = height
        keyRadius = radius
        keyStroke = stroke
        keyBlur = blur
        keyAlpha = alpha
        return current
    }
}

private class SweepRingBrushes {
    private var cx = Float.NaN
    private var cy = Float.NaN
    private var start = 0
    private var end = 0
    private val brushes = HashMap<Float, Brush>(8)

    fun sweep(alpha: Float, center: Offset, gradientStart: Color, gradientEnd: Color): Brush {
        val startArgb = gradientStart.toArgb()
        val endArgb = gradientEnd.toArgb()
        if (cx != center.x || cy != center.y || start != startArgb || end != endArgb) {
            brushes.clear()
            cx = center.x
            cy = center.y
            start = startArgb
            end = endArgb
        }
        if (brushes.size > 24) brushes.clear()
        return brushes.getOrPut(alpha) {
            val startColor = gradientStart.copy(alpha = gradientStart.alpha * alpha)
            val endColor = gradientEnd.copy(alpha = gradientEnd.alpha * alpha)
            Brush.sweepGradient(
                colorStops = arrayOf(
                    0.00f to endColor,
                    0.22f to endColor,
                    0.42f to startColor,
                    0.78f to startColor,
                    1.00f to endColor,
                ),
                center = center,
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBlurredNeonRing(
    center: Offset,
    radius: Float,
    stroke: Float,
    blur: Float,
    alpha: Int,
    buffer: NeonGlowBuffer,
    gradientStart: Color,
    gradientEnd: Color,
) {
    val width = size.width.toInt().coerceAtLeast(1)
    val height = size.height.toInt().coerceAtLeast(1)
    val start = gradientStart.toArgb()
    val end = gradientEnd.toArgb()
    val bitmap = if (
        buffer.matches(width, height, center, radius, stroke, blur, 255, start, end)
    ) {
        buffer.bitmap!!
    } else {
        buffer.prepare(width, height, center, radius, stroke, blur, 255, start, end)
    }
    // Gaussian blur is linear in alpha: reuse the full-opacity pixels and
    // apply the changing opacity at composition, instead of blurring each frame.
    buffer.compositePaint.alpha = alpha.coerceIn(0, 255)
    drawIntoCanvas { canvas ->
        canvas.nativeCanvas.drawBitmap(bitmap, 0f, 0f, buffer.compositePaint)
    }
}

@Composable
private fun FeatureDivider() {
    Box(
        modifier = Modifier
            .fillMaxHeight(0.68f)
            .width(1.dp)
            .background(YosraColors.Divider),
    )
}
