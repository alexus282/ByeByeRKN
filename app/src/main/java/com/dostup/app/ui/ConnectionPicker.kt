package com.dostup.app.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.dostup.app.R
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.extra.SuperBottomSheet
import java.text.Collator
import java.util.Locale

internal enum class Provider(val title: String, @param:StringRes val hint: Int) {
    WARP("Cloudflare WARP", R.string.provider_warp_hint),
    PSIPHON("Psiphon", R.string.provider_psiphon_hint),
}

internal enum class ExitLocation {
    AUTO, AT, CA, CH, DE, FI, FR, GB, JP, NL, SE, SG, US;

    fun label(locale: Locale, automatic: String): String =
        if (this == AUTO) automatic else Locale.Builder().setRegion(name).build().getDisplayCountry(locale)
}

private val hairline = Color.White.copy(alpha = 0.095f)

/** Expand in place so the current provider is shown only once, above the connect ring. */
private class ProviderAnchor(private val inset: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val x = anchorBounds.center.x - popupContentSize.width / 2
        val y = anchorBounds.top + inset
        return IntOffset(
            x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
    }
}

/** A D-pad opens on the selected row and returns to the trigger after OK or Back.
 * A touch interaction should neither show a focus ring nor move the scroll position. */
private class PickerFocus {
    val trigger = FocusRequester()
    var pending by mutableStateOf(false)
    var restore = false
}

@Composable
private fun rememberPickerFocus(open: Boolean): PickerFocus {
    val focus = remember { PickerFocus() }
    val input = LocalInputModeManager.current
    LaunchedEffect(open) {
        if (open) {
            focus.restore = input.inputMode == InputMode.Keyboard
            focus.pending = focus.restore
        } else if (focus.restore) {
            focus.restore = false
            focus.pending = false
            withFrameNanos { }
            focus.trigger.requestFocus()
        }
    }
    return focus
}

@Composable
internal fun ProviderPicker(current: Provider, enabled: Boolean, onSelect: (Provider) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val focus = rememberPickerFocus(expanded && enabled)
    LaunchedEffect(enabled) { if (!enabled) expanded = false }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val action = stringResource(R.string.choose_provider)
    val state = stringResource(if (expanded) R.string.menu_expanded else R.string.menu_collapsed)
    val inset = 4.dp
    Box {
        Row(
            Modifier.graphicsLayer { alpha = if (expanded) 0f else 1f }
                .semantics { stateDescription = state }
                .focusRequester(focus.trigger)
                .clickable(interaction, null, enabled = enabled, role = Role.Button, onClickLabel = action) { expanded = true }
                .padding(vertical = inset).heightIn(min = 40.dp)
                .background(if (pressed) Palette.bgSheet else Palette.bgSurface, CircleShape)
                .border(1.dp, if (focused) Palette.brand else hairline, CircleShape)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            ProviderMark(current, 22.dp)
            Text(current.title, modifier = Modifier.weight(1f, fill = false),
                color = Palette.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Chevron(Modifier.size(16.dp), Palette.textTertiary)
        }
        if (expanded && enabled) {
            val top = with(LocalDensity.current) { inset.roundToPx() }
            val shape = RoundedCornerShape(20.dp)
            val width = LocalWindowInfo.current.containerSize.width
            val menuWidth = with(LocalDensity.current) { (width.toDp() - 32.dp).coerceIn(0.dp, 288.dp) }
            Popup(
                popupPositionProvider = remember(top) { ProviderAnchor(top) },
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                val appear = remember { Animatable(0f) }
                LaunchedEffect(Unit) { appear.animateTo(1f, tween(150)) }
                Column(
                    Modifier.width(menuWidth).graphicsLayer {
                        transformOrigin = TransformOrigin(0.5f, 0f)
                        alpha = appear.value
                        scaleX = 0.94f + 0.06f * appear.value
                        scaleY = 0.90f + 0.10f * appear.value
                    }.shadow(12.dp, shape).background(Palette.bgSurfaceAlt)
                        .border(1.dp, hairline, shape).verticalScroll(rememberScrollState()).padding(6.dp)
                        .selectableGroup(),
                ) {
                    Provider.entries.forEach { option ->
                        ChoiceRow(
                            title = option.title, selected = option == current,
                            icon = { ProviderMark(option, 25.dp) },
                            subtitle = stringResource(option.hint), focus = focus,
                        ) {
                            expanded = false
                            if (option != current) onSelect(option)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LocationPicker(current: ExitLocation, onSelect: (ExitLocation) -> Unit, enabled: Boolean, subtitle: String?) {
    var show by remember { mutableStateOf(false) }
    val focus = rememberPickerFocus(show && enabled)
    LaunchedEffect(enabled) { if (!enabled) show = false }
    val locale = LocalConfiguration.current.locales[0]
    val height = LocalWindowInfo.current.containerSize.height
    val listHeight = with(LocalDensity.current) { height.toDp() * 0.6f }
    // The sheet is drawn above the scaffold. Keep the viewport, including the
    // scrolling rows, clear of the system buttons on edge-to-edge phones.
    val navigation = WindowInsets.navigationBars.asPaddingValues()
    val automatic = stringResource(R.string.location_auto)
    val title = stringResource(R.string.choose_location)
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(shape)
            .border(1.dp, if (focused) Palette.brand else Color.Transparent, shape)
            .focusRequester(focus.trigger)
            .clickable(interaction, LocalIndication.current, enabled = enabled, role = Role.Button, onClickLabel = title) { show = true }
            .padding(vertical = 6.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(15.dp))
                .background(if (current == ExitLocation.AUTO) Palette.brandTint else Palette.bgSurfaceAlt),
            contentAlignment = Alignment.Center,
        ) { Flag(current) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(subtitle ?: stringResource(R.string.location_label), color = Palette.textTertiary, fontSize = 13.sp)
            Text(current.label(locale, automatic), color = Palette.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        if (enabled) Chevron(Modifier.rotate(180f), Palette.textTertiary)
    }
    SuperBottomSheet(
        show = show && enabled, onDismissRequest = { show = false }, title = title,
        backgroundColor = Palette.bgSurface, dragHandleColor = Palette.bgPanel,
        insideMargin = DpSize(14.dp, 8.dp), enableNestedScroll = true,
        endAction = {
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { show = false },
                contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Close, stringResource(R.string.cancel), Modifier.size(20.dp), tint = Palette.textSecondary)
            }
        },
    ) {
        val locations = remember(locale, automatic) {
            val collator = Collator.getInstance(locale)
            val labels = ExitLocation.entries.associateWith { it.label(locale, automatic) }
            listOf(ExitLocation.AUTO) + ExitLocation.entries.filterNot { it == ExitLocation.AUTO }
                .sortedWith(compareBy(collator) { labels.getValue(it) })
        }
        val offset = if (LocalInputModeManager.current.inputMode == InputMode.Keyboard) 0 else 2
        val list = rememberLazyListState(initialFirstVisibleItemIndex = (locations.indexOf(current) - offset).coerceAtLeast(0))
        LazyColumn(
            Modifier.fillMaxWidth().padding(navigation)
                .heightIn(max = listHeight).selectableGroup(),
            state = list, contentPadding = PaddingValues(bottom = 10.dp),
        ) {
            items(locations, key = { it.name }) { location ->
                ChoiceRow(location.label(locale, automatic), location == current, icon = { Flag(location) }, focus = focus) {
                    if (enabled && location != current) onSelect(location)
                    show = false
                }
                if (location == ExitLocation.AUTO) {
                    Spacer(Modifier.height(6.dp))
                    RowDivider()
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun ChoiceRow(
    title: String, selected: Boolean, icon: @Composable () -> Unit,
    focus: PickerFocus, subtitle: String? = null, onClick: () -> Unit,
) {
    val row = remember { FocusRequester() }
    if (selected && focus.pending) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            row.requestFocus()
            focus.pending = false
        }
    }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val detailed = subtitle != null
    val shape = RoundedCornerShape(if (detailed) 14.dp else 16.dp)
    val selection = if (detailed) Palette.brand.copy(alpha = .085f) else Palette.brandTint
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (detailed) 60.dp else 54.dp).clip(shape)
            .background(if (selected) selection else Color.Transparent)
            .border(2.dp, if (focused) Palette.brand else Color.Transparent, shape)
            .focusRequester(row)
            .selectable(selected, interaction, LocalIndication.current,
                role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = if (detailed) 12.dp else 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(30.dp), contentAlignment = Alignment.Center) { icon() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = if (detailed) 15.sp else 16.sp,
                fontWeight = if (selected || detailed) FontWeight.SemiBold else FontWeight.Medium,
                color = Palette.textPrimary)
            if (subtitle != null) Text(subtitle, fontSize = 13.sp, color = Palette.textTertiary)
        }
        if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(if (detailed) 18.dp else 21.dp), tint = Palette.brand)
        else if (detailed) Spacer(Modifier.size(18.dp))
    }
}
