package com.dostup.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.lang.ref.SoftReference
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dostup.app.R
import com.dostup.app.data.RouteCheck
import com.dostup.app.data.SplitMode
import com.dostup.app.data.Store
import com.dostup.app.split.AppCatalog
import com.dostup.app.system.BackgroundWork
import com.dostup.app.update.UpdateChecker
import com.dostup.app.vpn.ExitInfo
import com.dostup.app.vpn.VpnController
import com.dostup.app.vpn.VpnStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun HomeScreen(
    vpn: VpnController,
    store: Store,
    updates: UpdateChecker,
    requestConnect: () -> Unit,
    openApps: () -> Unit,
    openSettings: () -> Unit,
    openUpdate: () -> Unit,
) {
    val status by vpn.status.collectAsStateWithLifecycle()
    val exit by vpn.exit.collectAsStateWithLifecycle()
    val newVersion by updates.newVersion.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Only on phones whose makers stop background apps on their own; the fix is in Settings.
    var backgroundAtRisk by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        backgroundAtRisk = BackgroundWork.aggressiveMaker && !BackgroundWork.batteryUnrestricted(context)
    }

    val tv = remember(context) { isTelevision(context) }
    val buttonFocus = remember { FocusRequester() }
    val menuFocus = remember { FocusRequester() }
    val repickFocus = remember { FocusRequester() }
    val customConfig = store.customConfig != null
    var repickHighlighted by remember { mutableStateOf(false) }
    var menuHighlighted by remember { mutableStateOf(false) }
    // Held in raw FloatState / FloatArray (no `by` read in composition) so animating ServerCard never recomposes HomeScreen.
    val rootTopY = remember { floatArrayOf(0f) }
    val buttonCenterY = remember { mutableFloatStateOf(-1f) }
    // A TV remote has nothing to start from: always lock initial focus onto Connect (never the menu icon).
    LaunchedEffect(tv) {
        if (tv) {
            withFrameNanos { }
            runCatching { buttonFocus.requestFocus() }
            delay(80)
            runCatching { buttonFocus.requestFocus() }
        }
    }
    val hasAlertChips = newVersion != null || backgroundAtRisk
    val alertChips: @Composable ColumnScope.() -> Unit = {
        newVersion?.let { version ->
            HomeChip(R.drawable.ic_update, stringResource(R.string.update_available, version), openUpdate)
        }
        if (backgroundAtRisk) {
            if (newVersion != null) Spacer(Modifier.height(8.dp))
            HomeChip(R.drawable.ic_warning, stringResource(R.string.background_chip), openSettings)
        }
    }
    val button: @Composable (Dp) -> Unit = { size ->
        val mod = Modifier
            .onGloballyPositioned { coords ->
                buttonCenterY.floatValue = (coords.positionInRoot().y - rootTopY[0]) + coords.size.height / 2f
            }
            .focusRequester(buttonFocus)
            .then(if (tv) Modifier.focusProperties { up = if (!customConfig) repickFocus else menuFocus } else Modifier)
        ConnectButton(
            status = status,
            modifier = mod,
            diameter = size,
            glow = 0f,
            spinArc = false,
            alwaysLit = !tv,
        ) {
            when (status) {
                VpnStatus.Disconnected, is VpnStatus.Failed -> requestConnect()
                else -> vpn.disconnect()
            }
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Palette.bgBase)
            .onGloballyPositioned { rootTopY[0] = it.positionInRoot().y },
    ) {
        var noticeText by remember { mutableStateOf<String?>(null) }
        var noticeSeq by remember { mutableIntStateOf(0) }
        var lastNotice by remember { mutableStateOf("") }
        if (noticeText != null) lastNotice = noticeText!!
        LaunchedEffect(noticeSeq) {
            if (noticeSeq > 0) {
                delay(2800)
                noticeText = null
            }
        }
        val noticeAlpha by animateFloatAsState(
            targetValue = if (noticeText != null) 1f else 0f,
            animationSpec = tween(200),
            label = "homeNoticeAlpha",
        )
        val repickNoticeText = stringResource(R.string.toast_repick_server)
        val quickConnectNoticeText = stringResource(R.string.quick_connect_next)
        fun showNotice(message: String) {
            noticeText = message
            noticeSeq++
        }
        val floatingNotice: @Composable () -> Unit = {
            if (lastNotice.isNotEmpty() && noticeAlpha > 0.01f) {
                Row(
                    modifier = Modifier
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                            layout(0, 0) {
                                placeable.placeRelative(
                                    x = -placeable.width / 2,
                                    y = -placeable.height - 14.dp.roundToPx(),
                                )
                            }
                        }
                        .graphicsLayer {
                            alpha = noticeAlpha
                            translationY = (1f - noticeAlpha) * 8.dp.toPx()
                        }
                        .tvSculptedSurface(14.dp)
                        .padding(horizontal = 18.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_autostart),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = Palette.brand,
                    )
                    Text(
                        text = lastNotice,
                        color = Palette.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // Embossed concentric relief background centered on the Connect button across both phone and TV.
        ReliefBackground(status, centerY = buttonCenterY, tv = tv, modifier = Modifier.fillMaxSize())

        if (tv) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(horizontal = 48.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (hasAlertChips) {
                    alertChips()
                    Spacer(Modifier.height(10.dp))
                }
                Spacer(Modifier.weight(1f))
                button(196.dp)
                Spacer(Modifier.weight(1f))
                Box(Modifier.widthIn(max = 680.dp).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    ServerCard(status, vpn, store, exit, sheet = false, showQuickConnect = false, showStatus = true, glass = true)
                    floatingNotice()
                }
            }
            val topHint = when {
                repickHighlighted && !customConfig -> stringResource(R.string.repick_server)
                menuHighlighted -> stringResource(R.string.nav_settings)
                else -> null
            }
            // Keep the last text while fading out so the tooltip smoothly dissolves without collapsing into an empty pill.
            var lastTopHint by remember { mutableStateOf("") }
            if (topHint != null) lastTopHint = topHint
            val hintAlpha by animateFloatAsState(
                targetValue = if (topHint != null) 1f else 0f,
                animationSpec = tween(160),
                label = "topHintAlpha",
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 24.dp, end = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (lastTopHint.isNotEmpty() && hintAlpha > 0.01f) {
                    Text(
                        text = lastTopHint,
                        color = Palette.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .graphicsLayer { alpha = hintAlpha }
                            .tvSculptedSurface(12.dp)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
                if (!customConfig) {
                    TvIconButton(
                        icon = R.drawable.ic_autostart,
                        contentDescription = stringResource(R.string.repick_server),
                        onHighlightChange = { repickHighlighted = it },
                        onClick = {
                            vpn.forgetServer()
                            if (status is VpnStatus.Connected || status is VpnStatus.Working) {
                                vpn.reconnect()
                            } else {
                                showNotice(repickNoticeText)
                            }
                        },
                        modifier = Modifier
                            .focusRequester(repickFocus)
                            .focusProperties {
                                down = buttonFocus
                                start = buttonFocus
                                end = menuFocus
                            },
                    )
                }
                TvIconButton(
                    icon = R.drawable.ic_menu,
                    contentDescription = stringResource(R.string.nav_settings),
                    onHighlightChange = { menuHighlighted = it },
                    onClick = openSettings,
                    modifier = Modifier
                        .focusRequester(menuFocus)
                        .focusProperties {
                            down = buttonFocus
                            start = if (!customConfig) repickFocus else buttonFocus
                        },
                )
            }
        } else if (maxWidth > maxHeight && maxWidth >= WIDE_LAYOUT_MIN_WIDTH) {
            // Phones turned sideways: fixed non-scrolling side-by-side sculpted layout.
            Row(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconButton(
                            icon = R.drawable.ic_menu,
                            contentDescription = stringResource(R.string.nav_settings),
                            onClick = openSettings,
                        )
                        if (!customConfig) {
                            TvIconButton(
                                icon = R.drawable.ic_autostart,
                                contentDescription = stringResource(R.string.repick_server),
                                onClick = {
                                    vpn.forgetServer()
                                    if (status is VpnStatus.Connected || status is VpnStatus.Working) {
                                        vpn.reconnect()
                                    } else {
                                        showNotice(repickNoticeText)
                                    }
                                },
                            )
                        }
                    }
                    if (hasAlertChips) {
                        Spacer(Modifier.height(10.dp))
                        alertChips()
                    }
                    Spacer(Modifier.weight(1f))
                    button(156.dp)
                    Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.width(24.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        SplitChip(store, onClick = openApps)
                        Spacer(Modifier.height(12.dp))
                        ServerCard(
                            status, vpn, store, exit,
                            sheet = false,
                            showQuickConnect = true,
                            showStatus = true,
                            glass = true,
                            onNotice = ::showNotice,
                            quickConnectNotice = quickConnectNoticeText,
                        )
                    }
                    floatingNotice()
                }
            }
        } else {
            // Phone portrait: fixed non-scrolling full-bleed layout (ReliefBackground extends behind status & nav bars).
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TvIconButton(
                        icon = R.drawable.ic_menu,
                        contentDescription = stringResource(R.string.nav_settings),
                        onClick = openSettings,
                    )
                    if (!customConfig) {
                        TvIconButton(
                            icon = R.drawable.ic_autostart,
                            contentDescription = stringResource(R.string.repick_server),
                            onClick = {
                                vpn.forgetServer()
                                if (status is VpnStatus.Connected || status is VpnStatus.Working) {
                                    vpn.reconnect()
                                } else {
                                    showNotice(repickNoticeText)
                                }
                            },
                        )
                    }
                }
                if (hasAlertChips) {
                    Spacer(Modifier.height(10.dp))
                    alertChips()
                }
                Spacer(Modifier.weight(1f))
                button(192.dp)
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.height(12.dp))
                Box(Modifier.widthIn(max = 520.dp).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        SplitChip(store, onClick = openApps)
                        Spacer(Modifier.height(12.dp))
                        ServerCard(
                            status, vpn, store, exit,
                            sheet = false,
                            showQuickConnect = true,
                            showStatus = true,
                            glass = true,
                            onNotice = ::showNotice,
                            quickConnectNotice = quickConnectNoticeText,
                        )
                    }
                    floatingNotice()
                }
            }
        }
    }
}

private val WIDE_LAYOUT_MIN_WIDTH = 600.dp

/** Reacts at once, then settles softly. */
private val QuickStartEasing = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f)

/** How long the button takes to turn green when connected. Larger = softer. */
private const val ConnectedColorMillis = 450

/** Time of one round of the three dots. Larger = calmer. */
private const val DotsPeriodMillis = 1300

/**
 * Soft, dark, raised rings around the center of the screen.
 * They flow outward while connecting, back toward the button while disconnecting,
 * and smoothly ease into a gentle ambient drift at rest (paced to 30 fps at rest on Android TV
 * to halve idle GPU load while keeping sub-pixel smooth motion).
 */
@Composable
private fun ReliefBackground(
    status: VpnStatus,
    centerY: FloatState,
    tv: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) { animationsDisabled(context) }
    var uiStarted by remember { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { uiStarted = true }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { uiStarted = false }
    val spec = remember(reducedMotion) {
        ReliefSpec(ReliefWidth, ReliefHeight, if (reducedMotion) 1 else ReliefFrameCount)
    }
    val cachedFrames = remember(spec, uiStarted) { if (uiStarted) peekReliefFrames(spec) else null }
    val frames by produceState(initialValue = cachedFrames, spec, uiStarted) {
        if (!uiStarted) {
            value = null
            return@produceState
        }
        if (value == null) {
            value = withContext(Dispatchers.Default) { reliefFramesFor(spec) }
        }
    }
    val appear = animateFloatAsState(if (frames != null) 1f else 0f, tween(400), label = "relief")
    val targetSpeed = when {
        reducedMotion || !uiStarted -> 0f
        status is VpnStatus.Working -> ReliefFastSpeed
        status == VpnStatus.Disconnecting -> -ReliefFastSpeed
        else -> ReliefSlowSpeed
    }
    val speed = animateFloatAsState(
        targetSpeed,
        tween(700, easing = FastOutSlowInEasing),
        label = "reliefSpeed",
    )
    val tint = animateColorAsState(
        when (status) {
            is VpnStatus.Connected -> reliefTint(if (status.offline) Palette.warning else Palette.success)
            is VpnStatus.Working -> reliefTint(Palette.brand)
            is VpnStatus.Failed -> reliefTint(Palette.danger)
            else -> reliefTint(null)
        },
        tween(700, easing = FastOutSlowInEasing),
        label = "reliefTint",
    )
    val position = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(tv, reducedMotion, uiStarted) {
        if (reducedMotion || !uiStarted) return@LaunchedEffect
        var lastUpdate = withFrameNanos { it }
        while (isActive) {
            withFrameNanos { now ->
                val currentSpeed = speed.value
                // During gentle idle drift on TV (~8 px/sec), pacing to every 2nd 60Hz vsync (30 fps)
                // keeps motion sub-pixel smooth (~0.28 px/step) while halving GPU fill-rate.
                val idleOnTv = tv && abs(currentSpeed) <= ReliefSlowSpeed + 0.005f
                if (!idleOnTv || now - lastUpdate >= ReliefTvIdleFrameNanos) {
                    val seconds = ((now - lastUpdate) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    lastUpdate = now
                    position.floatValue = (position.floatValue + currentSpeed * seconds).mod(1f)
                }
            }
        }
    }

    val tintCache = remember { TintFilterCache() }
    Canvas(modifier) {
        val pictures = frames ?: return@Canvas
        if (pictures.isEmpty()) return@Canvas
        val exact = position.floatValue * pictures.size
        val baseIndex = exact.toInt()
        val index = baseIndex % pictures.size
        val blend = exact - baseIndex
        val filter = tintCache.forColor(tint.value)
        val frameWidth = pictures[0].width
        val frameHeight = pictures[0].height
        val scale = maxOf(size.width / frameWidth, size.height * 1.15f / frameHeight)
        val dstWidth = (frameWidth * scale).roundToInt()
        val dstHeight = (frameHeight * scale).roundToInt()
        val cy = centerY.floatValue.takeIf { it >= 0f } ?: (size.height / 2f)
        val target = IntSize(dstWidth, dstHeight)
        // Clip strictly to the visible screen and always cross-fade adjacent frames so motion stays
        // butter-smooth at full refresh rate (no stepping during connect, disconnect, or deceleration).
        clipRect {
            translate(left = (size.width - dstWidth) / 2f, top = cy - dstHeight / 2f) {
                drawImage(
                    image = pictures[index],
                    dstSize = target,
                    alpha = appear.value,
                    colorFilter = filter,
                    filterQuality = FilterQuality.Low,
                )
                if (pictures.size > 1 && blend > 0.005f) {
                    drawImage(
                        image = pictures[(index + 1) % pictures.size],
                        dstSize = target,
                        alpha = appear.value * blend,
                        colorFilter = filter,
                        filterQuality = FilterQuality.Low,
                    )
                }
            }
        }
    }
}

private class TintFilterCache {
    private var color: Color = Color.Unspecified
    private var filter: ColorFilter? = null

    fun forColor(next: Color): ColorFilter {
        val cached = filter
        if (cached != null && color == next) return cached
        return ColorFilter.tint(next, BlendMode.Modulate).also {
            color = next
            filter = it
        }
    }
}

private fun animationsDisabled(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)

private fun reliefTint(color: Color?): Color {
    fun channel(value: Float) = (1f - ReliefColorAmount + ReliefColorAmount * 1.8f * value) / ReliefHeadroom
    return if (color == null) {
        Color(1f / ReliefHeadroom, 1f / ReliefHeadroom, 1f / ReliefHeadroom)
    } else {
        Color(channel(color.red), channel(color.green), channel(color.blue))
    }
}

private const val ReliefWidth = 240
private const val ReliefHeight = 222
private const val ReliefFrameCount = 36
private const val ReliefHeadroom = 4f
private const val ReliefColorAmount = 0.75f
private const val ReliefFastSpeed = 0.77f
private const val ReliefSlowSpeed = 0.07f
private const val ReliefTvIdleFrameNanos = 30_000_000L
private const val ReliefRingSpacing = 60f
private const val ReliefStrength = 1f
private const val ReliefBrightness = 8f

private data class ReliefSpec(val width: Int, val height: Int, val count: Int)

private val reliefCacheLock = Any()
private var cachedReliefSpec: ReliefSpec? = null
private var cachedReliefFrames: SoftReference<List<ImageBitmap>>? = null

internal fun clearReliefFramesCache() {
    synchronized(reliefCacheLock) {
        cachedReliefSpec = null
        cachedReliefFrames = null
    }
}

private fun peekReliefFrames(spec: ReliefSpec): List<ImageBitmap>? = synchronized(reliefCacheLock) {
    if (cachedReliefSpec == spec) cachedReliefFrames?.get() else null
}

private fun reliefFramesFor(spec: ReliefSpec): List<ImageBitmap> {
    peekReliefFrames(spec)?.let { return it }
    val built = buildReliefFrames(count = spec.count, width = spec.width, height = spec.height)
    synchronized(reliefCacheLock) {
        if (cachedReliefSpec == spec) {
            cachedReliefFrames?.get()?.let { return it }
        }
        cachedReliefSpec = spec
        cachedReliefFrames = SoftReference(built)
    }
    return built
}

private fun buildReliefFrames(count: Int = ReliefFrameCount, width: Int = ReliefWidth, height: Int = ReliefHeight): List<ImageBitmap> {
    val fullTurn = 2f * PI.toFloat()
    val angle = FloatArray(width * height)
    val amount = FloatArray(width * height)
    val grain = FloatArray(width * height)
    val noise = Random(7)
    val unit = 960f / width
    var i = 0
    for (row in 0 until height) {
        val y = (row + 0.5f - height / 2f) * unit
        for (column in 0 until width) {
            val x = (column + 0.5f - width / 2f) * unit
            val r = sqrt(x * x + y * y).coerceAtLeast(1f)
            val t = ((r - 58f) / 70f).coerceIn(0f, 1f)
            val start = t * t * (3f - 2f * t)
            val facing = (-x - y) / r * 0.7071f
            angle[i] = (r - 97f) / ReliefRingSpacing * fullTurn
            amount[i] = facing * start * (1f - 0.3f * (r / 560f).coerceAtMost(1f)) * ReliefStrength
            grain[i] = noise.nextFloat() - 0.5f
            i++
        }
    }
    val pixels = IntArray(width * height)
    return List(count) { step ->
        val shift = step * fullTurn / count
        for (p in pixels.indices) {
            val shade = sin(angle[p] - shift) * amount[p]
            val level = ReliefBrightness + (if (shade > 0f) 12f else 8f) * shade + grain[p]
            val gray = (level * ReliefHeadroom).roundToInt().coerceIn(0, 255)
            val blue = ((level + 1f) * ReliefHeadroom).roundToInt().coerceIn(0, 255)
            pixels[p] = (0xFF shl 24) or (gray shl 16) or (gray shl 8) or blue
        }
        Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

/** Connect button: crisp status ring with a lit 3D dome fill on phone & focused TV, and animated dots while busy. */
@Composable
private fun ConnectButton(
    status: VpnStatus,
    modifier: Modifier = Modifier,
    diameter: Dp = 190.dp,
    glow: Float = 0.85f,
    spinArc: Boolean = true,
    alwaysLit: Boolean = false,
    onClick: () -> Unit,
) {
    val connected = status is VpnStatus.Connected
    val offline = (status as? VpnStatus.Connected)?.offline == true
    val working = status is VpnStatus.Working
    val disconnecting = status is VpnStatus.Disconnecting
    val failed = status is VpnStatus.Failed
    val engaged = connected || working
    val busy = working || disconnecting

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val highlighted = focused || hovered

    val focus = animateFloatAsState(if (highlighted || alwaysLit) 1f else 0f, tween(220), label = "focus")
    val active = animateFloatAsState(if (engaged) 1f else 0f, tween(260), label = "halo")
    val sweep by animateFloatAsState(if (spinArc && working) 160f else 360f, tween(260), label = "sweep")
    val targetColor = when {
        offline -> Palette.warning
        failed -> Palette.danger
        connected -> Palette.success
        disconnecting -> Palette.textSecondary
        else -> Palette.brand
    }
    val colorSpec = tween<Color>(if (connected) ConnectedColorMillis else 250, easing = QuickStartEasing)
    val accent = animateColorAsState(targetColor, colorSpec, label = "accent")
    val restColor = animateColorAsState(
        if (failed) Palette.danger else Palette.textSecondary.copy(alpha = 0.72f),
        tween(280),
        label = "rest",
    )
    val scale = animateFloatAsState(
        when {
            pressed -> 0.94f
            highlighted -> 1.06f
            else -> 1f
        },
        if (pressed) tween(90) else spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow),
        label = "press",
    )

    val rotation = remember { Animatable(0f) }
    LaunchedEffect(spinArc && working) {
        while (spinArc && working && isActive) {
            rotation.animateTo(rotation.value + 360f, tween(1000, easing = LinearEasing))
        }
    }

    val shake = remember { Animatable(1f) }
    LaunchedEffect(failed) {
        shake.snapTo(1f)
        if (failed) {
            shake.snapTo(0f)
            shake.animateTo(1f, tween(480, easing = LinearEasing))
        }
    }

    Box(
        modifier
            .size(diameter)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
                val s = shake.value
                translationX = sin(s * 2f * PI.toFloat() * 3f) * 7.dp.toPx() * (1f - s)
            }
            .drawWithCache {
                val thin = 2.2.dp.toPx()
                val thick = 3.dp.toPx()
                val radius = (size.minDimension - thin) / 2f
                val fillRadius = radius - 9.dp.toPx()
                val glowWidth = 30.dp.toPx()
                val outer = radius + glowWidth
                val middle = Offset(size.width / 2f, size.height / 2f)

                // Static top-left highlight + bottom-right shadow overlay: identical to lerping color with
                // White/Black, without rebuilding a RadialGradient shader on every frame of color transitions.
                val domeShade = Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.32f),
                    0.25f to Color.White.copy(alpha = 0.18f),
                    0.50f to Color.White.copy(alpha = 0.04f),
                    0.58f to Color.Transparent,
                    0.66f to Color.Black.copy(alpha = 0.04f),
                    0.83f to Color.Black.copy(alpha = 0.15f),
                    1f to Color.Black.copy(alpha = 0.32f),
                    center = Offset(middle.x - fillRadius * 0.38f, middle.y - fillRadius * 0.48f),
                    radius = fillRadius * 1.62f,
                )

                fun halo(c: Color) = Brush.radialGradient(
                    0f to c.copy(alpha = 0f),
                    (radius - glowWidth) / outer to c.copy(alpha = 0f),
                    radius / outer to c.copy(alpha = 0.24f),
                    1f to c.copy(alpha = 0f),
                    center = middle,
                    radius = outer,
                )

                // Only read animated colors inside drawWithCache when glow halos are actually used (phone).
                val dim = if (glow > 0f) halo(restColor.value) else null
                val bright = if (glow > 0f) halo(accent.value) else null

                onDrawBehind {
                    val color = accent.value
                    val rest = restColor.value
                    val f = focus.value.coerceIn(0f, 1f)
                    val on = active.value.coerceIn(0f, 1f)

                    if (glow > 0f && dim != null && bright != null) {
                        if (on < 1f) drawCircle(dim, outer, middle, alpha = glow * (if (failed) 0.55f else 0.30f) * (1f - on))
                        if (on > 0f) drawCircle(bright, outer, middle, alpha = glow * on)
                        if (f > 0f) drawCircle(bright, outer, middle, alpha = glow * f)
                    }

                    val ringColor = lerp(rest, color, maxOf(f, on))
                    val ringStroke = Stroke(thin + (thick - thin) * f, cap = StrokeCap.Round)
                    if (spinArc && working) {
                        rotate(rotation.value) {
                            drawArc(
                                color = ringColor,
                                startAngle = 100f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = Offset(middle.x - radius, middle.y - radius),
                                size = Size(radius * 2, radius * 2),
                                style = ringStroke,
                            )
                        }
                    } else {
                        drawCircle(color = ringColor, radius = radius, center = middle, style = ringStroke)
                    }

                    if (f > 0f) {
                        val r = fillRadius * (0.94f + 0.06f * f)
                        drawCircle(color = color, radius = r, center = middle, alpha = f)
                        drawCircle(brush = domeShade, radius = r, center = middle, alpha = f)
                    }
                }
            }
            // Clipped after drawing so the glow can spill outside the circle.
            .clip(RoundedCornerShape(50))
            .hoverable(interaction)
            // Stays enabled while disconnecting: a disabled button would lose D-pad focus on TV.
            .clickable(interaction, indication = null, onClick = { if (!disconnecting) onClick() }),
        contentAlignment = Alignment.Center,
    ) {
        val label = when (status) {
            is VpnStatus.Connected -> stringResource(R.string.action_disconnect)
            is VpnStatus.Working -> stringResource(R.string.status_connecting).trimEnd('…', '.')
            VpnStatus.Disconnecting -> stringResource(R.string.status_disconnecting).trimEnd('…', '.')
            else -> stringResource(R.string.action_connect)
        }
        val restLabelColor by animateColorAsState(
            when {
                offline -> Palette.warning
                connected -> Palette.success
                working -> Palette.brand
                else -> Palette.textPrimary
            },
            colorSpec,
            label = "labelColor",
        )
        val labelColor = lerp(restLabelColor, Palette.onFocus, focus.value.coerceIn(0f, 1f))
        val fontSize = (20f * diameter.value / 190f).sp
        AnimatedContent(
            targetState = label to busy,
            transitionSpec = {
                (fadeIn(tween(200, delayMillis = 60)) togetherWith fadeOut(tween(120)))
                    .using(SizeTransform(clip = false))
            },
            contentAlignment = Alignment.Center,
            label = "label",
        ) { (text, showDots) ->
            Row {
                Text(
                    text = text,
                    color = labelColor,
                    fontSize = fontSize,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                if (showDots) AnimatedDots(labelColor, fontSize)
            }
        }
    }
}

/** Three dots that light up and hop one after another. Their width never changes, so the label stays still. */
@Composable
private fun AnimatedDots(color: Color, fontSize: androidx.compose.ui.unit.TextUnit) {
    val transition = rememberInfiniteTransition(label = "dots")
    val phase = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(DotsPeriodMillis, easing = LinearEasing)),
        label = "dotsPhase",
    )
    repeat(3) { index ->
        Text(
            text = ".",
            color = color,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clearAndSetSemantics { }
                .graphicsLayer {
                    val t = (phase.value - index * 0.16f + 1f) % 1f
                    val lift = if (t < 0.5f) sin(t * 2f * PI.toFloat()) else 0f
                    alpha = 0.35f + 0.65f * lift
                    translationY = -4.dp.toPx() * lift
                },
        )
    }
}

@Composable
private fun StatusLine(status: VpnStatus) {
    val now by produceState(System.currentTimeMillis(), status) {
        while (status is VpnStatus.Connected) {
            value = System.currentTimeMillis()
            delay(1000)
        }
    }
    val retryAt = (status as? VpnStatus.Failed)?.retryAt
    val initialRetry = retryAt?.let { ((it - System.currentTimeMillis() + 999L) / 1000L).coerceAtLeast(1L) }
    val retryRemaining by produceState(initialRetry, status) {
        if (retryAt == null) {
            value = null
            return@produceState
        }
        while (true) {
            val left = ((retryAt - System.currentTimeMillis() + 999L) / 1000L).coerceAtLeast(1L)
            value = left
            if (System.currentTimeMillis() >= retryAt) break
            delay(250)
        }
    }
    val (text, color) = when (status) {
        VpnStatus.Disconnected -> stringResource(R.string.status_idle_hint) to Palette.textTertiary
        VpnStatus.Disconnecting -> "" to Palette.textTertiary
        is VpnStatus.Working -> status.stage to Palette.brand
        is VpnStatus.Failed -> {
            val seconds = retryRemaining
            val formatted = if (seconds != null) {
                val wait = if (seconds < 60) stringResource(R.string.duration_seconds, seconds)
                else "\u2066${formatDuration(seconds)}\u2069"
                stringResource(R.string.err_retry_in, status.message, wait)
            } else {
                status.message
            }
            formatted to Palette.danger
        }
        is VpnStatus.Connected -> {
            val duration = formatDuration((now - status.since) / 1000)
            val line = stringResource(when {
                status.reserve && !status.verified -> R.string.status_internet_only
                status.verified -> R.string.status_connected
                else -> R.string.status_connected_unverified
            }, duration)
            val warning = when {
                status.offline -> R.string.status_no_internet
                status.check == RouteCheck.RUSSIAN_EXIT -> R.string.status_degraded
                status.check == RouteCheck.TELEGRAM_UNREACHABLE -> R.string.status_telegram_unreachable
                status.check == RouteCheck.UNKNOWN_REGION -> R.string.status_region_unknown
                status.check == RouteCheck.NETWORK_PENDING -> R.string.status_network_pending
                else -> null
            }
            val accent = if (status.offline) Palette.warning else Palette.success
            (if (warning != null) line + "\n" + stringResource(warning) else line) to accent
        }
    }
    if (text.isEmpty()) return
    Text(
        text,
        color = color,
        fontSize = 14.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SplitChip(store: Store, onClick: (() -> Unit)?) {
    val context = LocalContext.current
    val settings by store.settings.collectAsStateWithLifecycle()
    val label by produceState(stringResource(R.string.split_tunnel), settings.splitMode, settings.excludedApps, settings.includedApps) {
        value = withContext(Dispatchers.IO) {
            val res = context.resources
            when (settings.splitMode) {
                SplitMode.ALL -> res.getString(R.string.split_chip_off)
                SplitMode.EXCLUDE -> AppCatalog.installedOnly(context, settings.excludedApps).size
                    .let { res.getQuantityString(R.plurals.split_chip_direct, it, it) }
                SplitMode.INCLUDE -> AppCatalog.installedOnly(context, settings.includedApps).size
                    .let { res.getQuantityString(R.plurals.split_chip_only, it, it) }
            }
        }
    }
    HomeChip(R.drawable.ic_split_tunnel, label, onClick)
}

@Composable
private fun HomeChip(@DrawableRes icon: Int, label: String, onClick: (() -> Unit)?) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val highlighted = focused || hovered
    val shape = RoundedCornerShape(12.dp)
    val clickMod = if (onClick != null) {
        Modifier
            .border(if (highlighted) 2.dp else 0.dp, if (highlighted) Palette.brand else Color.Transparent, shape)
            .hoverable(interaction)
            .clickable(interaction, LocalIndication.current, onClick = onClick)
    } else {
        Modifier
    }
    Row(
        Modifier
            .tvSculptedSurface(14.dp)
            .then(clickMod)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = if (highlighted) Palette.brand else Palette.brand.copy(alpha = 0.85f))
        Spacer(Modifier.width(8.dp))
        Text(label, color = Palette.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        if (onClick != null) {
            Spacer(Modifier.width(6.dp))
            Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(15.dp), tint = Palette.textQuaternary)
        }
    }
}

/** Bottom summary card of the active server and metrics. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerCard(
    status: VpnStatus,
    vpn: VpnController,
    store: Store,
    exit: ExitInfo?,
    sheet: Boolean = true,
    showQuickConnect: Boolean = true,
    showStatus: Boolean = false,
    glass: Boolean = false,
    onNotice: ((String) -> Unit)? = null,
    quickConnectNotice: String = "",
) {
    val connected = status as? VpnStatus.Connected
    val custom = store.customConfig != null
    val shape = if (sheet) RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp) else RoundedCornerShape(24.dp)
    val surfaceMod = if (glass) Modifier.tvSculptedSurface(24.dp) else Modifier.clip(shape).background(Palette.bgSurface)
    Column(
        Modifier
            .fillMaxWidth()
            .then(surfaceMod)
            .animateContentSize(tween(230))
            .padding(start = 20.dp, end = 20.dp, top = if (sheet) 10.dp else 20.dp, bottom = 18.dp),
    ) {
        // The handle belongs to a sheet at the bottom of the screen, not to a card beside the button.
        if (sheet) {
            Box(
                Modifier.align(Alignment.CenterHorizontally).size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp)).background(Palette.bgPanel),
            )
            Spacer(Modifier.height(14.dp))
        }
        Text(
            if (custom) stringResource(R.string.server_custom) else "Cloudflare WARP",
            color = Palette.textPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        if (showStatus) {
            Spacer(Modifier.height(6.dp))
            StatusLine(status)
        }
        // Where traffic really leaves says more to a person than a server address.
        val language = LocalConfiguration.current.locales[0].language
        val place = connected?.let { exit?.city(language) ?: it.endpoint } ?: stringResource(R.string.server_auto)
        val protocol = if (connected?.masque != null) "MASQUE" else "AmneziaWG"
        val variant = connected?.masque?.title ?: connected?.obfuscation?.let { stringResource(it.titleRes) }
        if (connected != null) {
            Spacer(Modifier.height(10.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RoutePill(place, accent = true)
                RoutePill(protocol)
                variant?.let { RoutePill(it) }
            }
        } else if (!showStatus) {
            Spacer(Modifier.height(8.dp))
            Text(
                place,
                color = Palette.textTertiary,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (connected != null) {
            Spacer(Modifier.height(14.dp))
            ConnectionStats(vpn, connected)
        }
        if (!custom && showQuickConnect) {
            val settings by store.settings.collectAsStateWithLifecycle()
            val context = LocalContext.current
            Spacer(Modifier.height(14.dp))
            RowDivider()
            Spacer(Modifier.height(4.dp))
            SettingSwitch(
                title = stringResource(R.string.quick_connect),
                summary = stringResource(R.string.quick_connect_summary),
                checked = settings.quickConnect,
                padding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                onCheckedChange = { enabled ->
                    store.updateSettings { it.copy(quickConnect = enabled) }
                    if (status is VpnStatus.Connected || status is VpnStatus.Working) {
                        if (onNotice != null && quickConnectNotice.isNotEmpty()) onNotice(quickConnectNotice)
                        else Toast.makeText(context, R.string.quick_connect_next, Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }
    }
}

@Composable
private fun RoutePill(text: String, accent: Boolean = false) {
    val shape = RoundedCornerShape(10.dp)
    Text(
        text = "\u2066$text\u2069",
        color = if (accent) Palette.brand else Palette.textSecondary,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
        style = MiuixTheme.textStyles.main.copy(baselineShift = BaselineShift.None),
        modifier = Modifier
            .clip(shape)
            .background(if (accent) Palette.brandTint else Color(0xFF15151A))
            .border(
                1.dp,
                if (accent) Palette.brand.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.13f),
                shape,
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

private fun formatDuration(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}
