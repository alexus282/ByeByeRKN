package com.dostup.app.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dostup.app.R
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.RadioButton
import top.yukonga.miuix.kmp.basic.RadioButtonDefaults
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.SwitchDefaults
import top.yukonga.miuix.kmp.basic.Text

/** Lists stop growing here, so a TV or tablet doesn't stretch rows across the whole screen. */
val MaxContentWidth = 720.dp

/** Roomier than Miuix's default 16dp so dense settings stay readable on a dark background. */
val RowMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp)

/** True when the enclosing SettingRow is focused or hovered, so child badges/controls adapt contrast. */
internal val LocalRowHighlighted = compositionLocalOf { false }

/** True on Android TV / Google TV boxes (covers both Leanback and TV UI mode). */
fun isTelevision(context: Context): Boolean {
    if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) return true
    val uiMode = context.getSystemService(UiModeManager::class.java)?.currentModeType
    return uiMode == Configuration.UI_MODE_TYPE_TELEVISION
}

/** Sculpted raised icon button for Android TV headers and corners with clear filled focus state. */
@Composable
fun TvIconButton(
    @DrawableRes icon: Int,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onHighlightChange: ((Boolean) -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val highlighted = focused || hovered
    LaunchedEffect(highlighted) { onHighlightChange?.invoke(highlighted) }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        when {
            pressed -> 0.96f
            highlighted -> 1.1f
            else -> 1f
        },
        tween(if (pressed) 90 else 200),
        label = "tvBtnScale",
    )
    val focus = animateFloatAsState(if (highlighted) 1f else 0f, tween(200), label = "tvBtnFocus")
    val tint by animateColorAsState(
        if (highlighted) Palette.onFocus else Palette.textPrimary,
        tween(200),
        label = "tvBtnTint",
    )
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .size(48.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            // A raised key, lit from the top left like the TV relief background.
            .drawWithCache {
                val hair = 1.dp.toPx()
                val keyCorner = CornerRadius(14.dp.toPx())
                val keyBottom = Offset(0f, size.height)
                val keyEnd = Offset(size.width, size.height)

                val key = Brush.linearGradient(
                    listOf(Color(0xFF28282E), Color(0xFF16161B)), Offset.Zero, keyBottom,
                )
                val keyFocused = Brush.linearGradient(
                    listOf(lerp(Palette.brand, Color.White, 0.22f), lerp(Palette.brand, Palette.onFocus, 0.14f)),
                    Offset.Zero,
                    keyEnd,
                )
                val keyRim = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.24f),
                        Color.White.copy(alpha = 0.11f),
                        Color.White.copy(alpha = 0.06f),
                    ),
                    Offset.Zero,
                    keyBottom,
                )

                onDrawBehind {
                    val f = focus.value.coerceIn(0f, 1f)
                    drawRoundRect(key, Offset.Zero, size, keyCorner)
                    if (f > 0f) drawRoundRect(keyFocused, Offset.Zero, size, keyCorner, alpha = f)
                    drawRoundRect(
                        brush = keyRim,
                        topLeft = Offset(hair / 2f, hair / 2f),
                        size = Size(size.width - hair, size.height - hair),
                        cornerRadius = CornerRadius(14.dp.toPx() - hair / 2f),
                        style = Stroke(hair),
                    )
                }
            }
            .clip(shape)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            modifier = Modifier.size(24.dp),
            tint = tint,
        )
    }
}

/**
 * Opaque sculpted dark surface with symmetrical top-down lighting and balanced bevel rim (no blur).
 * Matches TvIconButton's dark-slate material without lopsided horizontal darkening on wide cards.
 */
fun Modifier.tvSculptedSurface(cornerRadius: Dp = 20.dp): Modifier =
    this
        .clip(RoundedCornerShape(cornerRadius))
        .drawWithCache {
            val radiusPx = cornerRadius.toPx()
            val radius = CornerRadius(radiusPx)
            val hair = 1.dp.toPx()
            val bottom = Offset(0f, size.height)
            val fill = Brush.linearGradient(
                listOf(Color(0xFF25252B), Color(0xFF17171C)),
                Offset.Zero,
                bottom,
            )
            val rim = Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = 0.22f),
                    Color.White.copy(alpha = 0.11f),
                    Color.White.copy(alpha = 0.06f),
                ),
                Offset.Zero,
                bottom,
            )
            onDrawBehind {
                drawRoundRect(fill, Offset.Zero, size, radius)
                drawRoundRect(
                    brush = rim,
                    topLeft = Offset(hair / 2f, hair / 2f),
                    size = Size(size.width - hair, size.height - hair),
                    cornerRadius = CornerRadius(radiusPx - hair / 2f),
                    style = Stroke(hair),
                )
            }
        }

/** Fixed non-stretching page header (replaces Miuix's rubber-band TopAppBar). */
@Composable
fun PageHeader(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    backModifier: Modifier = Modifier,
    fullWidth: Boolean = false,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(Palette.bgBase)
            .statusBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .then(if (fullWidth) Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 18.dp)
                else Modifier.widthIn(max = MaxContentWidth).fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                TvIconButton(
                    icon = R.drawable.ic_back,
                    contentDescription = null,
                    onClick = onBack,
                    modifier = backModifier,
                )
                Spacer(Modifier.width(16.dp))
            }
            Text(
                text = title,
                color = Palette.textPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Section header in the brand color, with clean spacing above it. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Palette.brand,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Start,
        modifier = modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 20.dp, bottom = 8.dp),
    )
}

/** Sculpted top-lit rimmed card shared across both phone and Android TV. */
@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = modifier.fillMaxWidth().tvSculptedSurface(20.dp), content = content)
}

@Composable
fun RowDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Palette.bgSheet.copy(alpha = 0.7f))
}

/** Subtle rounded icon badge for Settings rows (adapts to dark ink on lit cyan focus rows). */
@Composable
fun IconBadge(
    @DrawableRes icon: Int,
    tint: Color = Palette.brand,
    background: Color = Palette.brandTint,
    size: Dp = 36.dp,
) {
    val rowLit = LocalRowHighlighted.current
    val resolvedTint by animateColorAsState(if (rowLit) Palette.onFocus else tint, tween(180), label = "badgeTint")
    val resolvedBg by animateColorAsState(
        if (rowLit) Palette.onFocus.copy(alpha = 0.14f) else background,
        tween(180),
        label = "badgeBg",
    )
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(11.dp))
            .background(resolvedBg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(19.dp), tint = resolvedTint)
    }
}

/**
 * Settings / list row with unified sculpted cyan focus/hover fill (matching the TV sidebar & buttons)
 * while staying clean and ripple-responsive on touch screens.
 */
@Composable
fun SettingRow(
    title: String,
    summary: String? = null,
    titleColor: Color = Palette.textPrimary,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    cornerRadius: Dp = 16.dp,
    padding: PaddingValues = RowMargin,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val highlighted = onClick != null && (focused || hovered)
    val lit = animateFloatAsState(if (highlighted) 1f else 0f, tween(180), label = "rowLit")
    val resolvedTitle by animateColorAsState(if (highlighted) Palette.onFocus else titleColor, tween(180), label = "rowTitle")
    val resolvedSummary by animateColorAsState(
        if (highlighted) Palette.onFocus.copy(alpha = 0.72f) else Palette.textTertiary,
        tween(180),
        label = "rowSummary",
    )
    val shape = RoundedCornerShape(cornerRadius)
    // 4dp outer inset + 16dp corner radius stays concentric with SectionCard's 20dp outer corners.
    val focusMod = if (onClick != null) {
        Modifier
            .padding(4.dp)
            .clip(shape)
            .drawWithCache {
                val radius = CornerRadius(cornerRadius.toPx())
                val end = Offset(size.width, size.height)
                val focusedFill = Brush.linearGradient(
                    listOf(lerp(Palette.brand, Color.White, 0.22f), lerp(Palette.brand, Palette.onFocus, 0.14f)),
                    Offset.Zero,
                    end,
                )
                onDrawBehind {
                    if (lit.value > 0f) {
                        drawRoundRect(focusedFill, Offset.Zero, size, radius, alpha = lit.value)
                    }
                }
            }
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
    } else {
        Modifier.padding(4.dp)
    }
    CompositionLocalProvider(LocalRowHighlighted provides highlighted) {
        Row(
            modifier = modifier.then(focusMod).fillMaxWidth().padding(padding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = resolvedTitle,
                    fontSize = 15.sp,
                    fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!summary.isNullOrBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = summary,
                        color = resolvedSummary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(12.dp))
                trailing()
            }
        }
    }
}

@Composable
fun SettingArrow(
    title: String,
    summary: String? = null,
    titleColor: Color = Palette.textPrimary,
    @DrawableRes icon: Int? = null,
    iconTint: Color = Palette.brand,
    iconBackground: Color = Palette.brandTint,
    badge: String? = null,
    onClick: () -> Unit,
) {
    SettingRow(
        title = title,
        summary = summary,
        titleColor = titleColor,
        leading = icon?.let { { IconBadge(it, tint = iconTint, background = iconBackground) } },
        trailing = {
            val rowLit = LocalRowHighlighted.current
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!badge.isNullOrBlank()) {
                    Text(
                        text = badge,
                        color = if (rowLit) Palette.onFocus else Palette.brand,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (rowLit) Palette.onFocus.copy(alpha = 0.16f) else Palette.brandTint)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = if (rowLit) Palette.onFocus else Palette.textQuaternary,
                )
            }
        },
        onClick = onClick,
    )
}

/**
 * Switch row where the entire row handles click & D-pad focus once (so TV remote navigation never
 * double-focuses the row and the switch separately).
 */
@Composable
fun SettingSwitch(
    title: String,
    summary: String? = null,
    checked: Boolean,
    @DrawableRes icon: Int? = null,
    iconTint: Color = Palette.brand,
    iconBackground: Color = Palette.brandTint,
    padding: PaddingValues = RowMargin,
    modifier: Modifier = Modifier,
    onCheckedChange: (Boolean) -> Unit,
) {
    SettingRow(
        title = title,
        summary = summary,
        leading = icon?.let { { IconBadge(it, tint = iconTint, background = iconBackground) } },
        trailing = {
            val rowLit = LocalRowHighlighted.current
            val switchColors = if (rowLit) {
                SwitchDefaults.switchColors(
                    checkedThumbColor = Palette.brand,
                    checkedTrackColor = Palette.onFocus,
                    uncheckedThumbColor = Color.White,
                    uncheckedTrackColor = Palette.onFocus.copy(alpha = 0.28f),
                )
            } else {
                SwitchDefaults.switchColors()
            }
            Switch(checked = checked, onCheckedChange = null, colors = switchColors)
        },
        padding = padding,
        modifier = modifier,
        onClick = { onCheckedChange(!checked) },
    )
}

/** Sculpted action button shared across phone and Android TV dialogs and forms. */
@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val highlighted = focused || hovered
    val scale by animateFloatAsState(
        when {
            pressed -> 0.96f
            highlighted -> 1.03f
            else -> 1f
        },
        tween(if (pressed) 90 else 160),
        label = "actionScale",
    )
    val lit = animateFloatAsState(if (highlighted) 1f else 0f, tween(160), label = "actionLit")
    val labelColor by animateColorAsState(
        when {
            highlighted -> Palette.onFocus
            primary -> Palette.brand
            else -> Palette.textPrimary
        },
        tween(160),
        label = "actionColor",
    )
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .height(48.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .drawWithCache {
                val radius = CornerRadius(14.dp.toPx())
                val hair = 1.dp.toPx()
                val bottom = Offset(0f, size.height)
                val end = Offset(size.width, size.height)
                val baseFill = if (primary) {
                    Brush.linearGradient(listOf(Palette.brandTint, Color(0xFF071E24)), Offset.Zero, bottom)
                } else {
                    Brush.linearGradient(listOf(Color(0xFF28282E), Color(0xFF17171C)), Offset.Zero, bottom)
                }
                val baseRim = if (primary) {
                    Brush.linearGradient(listOf(Palette.brand.copy(alpha = 0.45f), Palette.brand.copy(alpha = 0.18f)), Offset.Zero, bottom)
                } else {
                    Brush.linearGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.08f)), Offset.Zero, bottom)
                }
                val focusedFill = Brush.linearGradient(
                    listOf(lerp(Palette.brand, Color.White, 0.22f), lerp(Palette.brand, Palette.onFocus, 0.14f)),
                    Offset.Zero,
                    end,
                )
                onDrawBehind {
                    val f = lit.value.coerceIn(0f, 1f)
                    if (f < 1f) {
                        drawRoundRect(baseFill, Offset.Zero, size, radius)
                        drawRoundRect(
                            brush = baseRim,
                            topLeft = Offset(hair / 2f, hair / 2f),
                            size = Size(size.width - hair, size.height - hair),
                            cornerRadius = CornerRadius(14.dp.toPx() - hair / 2f),
                            style = Stroke(hair),
                        )
                    }
                    if (f > 0f) {
                        drawRoundRect(focusedFill, Offset.Zero, size, radius, alpha = f)
                    }
                }
            }
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = labelColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
    }
}

/** Centered sculpted dialog shared across phone and Android TV. */
@Composable
fun AppDialog(
    show: Boolean,
    title: String,
    summary: String? = null,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!show) return
    val context = LocalContext.current
    val tv = remember(context) { isTelevision(context) }
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (tv) 32.dp else 24.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = if (tv) 420.dp else 0.dp, max = if (tv) 560.dp else 440.dp)
                    .fillMaxWidth()
                    .tvSculptedSurface(24.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
            ) {
                Text(
                    text = title,
                    color = Palette.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!summary.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = summary,
                        color = Palette.textSecondary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(18.dp))
                content()
            }
        }
    }
}

/** Option picker row with a value pill and sculpted radio list dialog. */
@Composable
fun SettingOption(
    title: String,
    summary: String? = null,
    items: List<String>,
    selectedIndex: Int,
    @DrawableRes icon: Int? = null,
    onSelectedIndexChange: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val tv = remember(context) { isTelevision(context) }
    SettingArrow(
        title = title,
        summary = summary,
        icon = icon,
        badge = items.getOrNull(selectedIndex),
        onClick = { open = true },
    )
    AppDialog(
        show = open,
        title = title,
        onDismissRequest = { open = false },
    ) {
        val focusRequesters = remember(items.size) { List(items.size) { FocusRequester() } }
        LaunchedEffect(open) {
            if (open && tv && focusRequesters.isNotEmpty()) {
                withFrameNanos { }
                val idx = selectedIndex.coerceIn(0, focusRequesters.lastIndex)
                runCatching { focusRequesters[idx].requestFocus() }
            }
        }
        val listShape = RoundedCornerShape(18.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(listShape)
                .background(Color(0xFF141419))
                .border(1.dp, Color.White.copy(alpha = 0.11f), listShape),
        ) {
            items.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                val rowBg = if (selected) Palette.brandTint.copy(alpha = 0.55f) else Color.Transparent
                SettingRow(
                    title = label,
                    titleColor = if (selected) Palette.brand else Palette.textPrimary,
                    trailing = {
                        val rowLit = LocalRowHighlighted.current
                        RadioButton(
                            selected = selected,
                            onClick = null,
                            colors = if (rowLit) RadioButtonDefaults.radioButtonColors(selectedColor = Palette.onFocus)
                            else RadioButtonDefaults.radioButtonColors(),
                        )
                    },
                    cornerRadius = 14.dp,
                    padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .focusRequester(focusRequesters[index])
                        .background(rowBg),
                    onClick = {
                        onSelectedIndexChange(index)
                        open = false
                    },
                )
                if (index < items.lastIndex) RowDivider()
            }
        }
        Spacer(Modifier.height(16.dp))
        ActionButton(
            text = stringResource(R.string.cancel),
            modifier = Modifier.fillMaxWidth(),
            onClick = { open = false },
        )
    }
}


