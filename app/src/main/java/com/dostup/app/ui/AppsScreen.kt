package com.dostup.app.ui

import android.content.Context
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dostup.app.R
import com.dostup.app.data.SplitMode
import com.dostup.app.data.Store
import com.dostup.app.split.AppCatalog
import com.dostup.app.split.AppEntry
import com.dostup.app.vpn.VpnController
import com.dostup.app.vpn.VpnStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CheckboxDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField

private val modes = listOf(SplitMode.ALL, SplitMode.EXCLUDE, SplitMode.INCLUDE)

@Composable
fun AppsScreen(vpn: VpnController, store: Store, onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val tv = remember(context) { isTelevision(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    val status by vpn.status.collectAsStateWithLifecycle()
    val apps by produceState<List<AppEntry>?>(null) {
        value = withContext(Dispatchers.IO) { AppCatalog.launchable(context) }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var changed by remember { mutableStateOf(false) }

    val mode = settings.splitMode
    val listState = rememberLazyListState()
    val dragging by listState.interactionSource.collectIsDraggedAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    var searchFocused by remember { mutableStateOf(false) }
    val editing = !tv && searchFocused && WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val showApply = changed && status is VpnStatus.Connected
    fun dismissSearch() {
        if (searchFocused) {
            keyboard?.hide()
            focus.clearFocus()
        }
    }
    LaunchedEffect(dragging) {
        if (dragging) dismissSearch()
    }
    LaunchedEffect(editing) {
        if (editing) listState.scrollToItem(0)
    }
    val selected = if (mode == SplitMode.INCLUDE) settings.includedApps else settings.excludedApps
    // Selected apps first, frozen per mode so rows don't jump while ticking boxes.
    val orderedApps = remember(apps, mode) { apps?.sortedByDescending { it.packageName in selected } }
    fun setSelected(next: Set<String>) {
        dismissSearch()
        changed = true
        store.updateSettings { if (mode == SplitMode.INCLUDE) it.copy(includedApps = next) else it.copy(excludedApps = next) }
    }

    val modeTabs = listOf(
        stringResource(R.string.tab_all),
        stringResource(R.string.tab_except),
        stringResource(R.string.tab_only),
    )
    val modeHint = when (mode) {
        SplitMode.ALL -> stringResource(R.string.split_all_hint)
        SplitMode.EXCLUDE -> stringResource(R.string.split_exclude_hint)
        SplitMode.INCLUDE -> stringResource(R.string.split_include_hint)
    }
    val preferIranian = LocalConfiguration.current.locales[0]?.language == "fa"
    val quickPickCard: @Composable () -> Unit = {
        SectionCard {
            if (mode == SplitMode.EXCLUDE) {
                val addIranian: @Composable () -> Unit = {
                    SettingArrow(
                        title = stringResource(R.string.add_iranian_services),
                        summary = stringResource(R.string.add_iranian_services_summary),
                        onClick = { setSelected(selected + AppCatalog.iranianServices) },
                    )
                }
                val addRussian: @Composable () -> Unit = {
                    SettingArrow(
                        title = stringResource(R.string.add_russian_services),
                        summary = stringResource(R.string.add_russian_services_summary),
                        onClick = { setSelected(selected + AppCatalog.russianServices) },
                    )
                }
                if (preferIranian) {
                    addIranian()
                    RowDivider()
                    addRussian()
                } else {
                    addRussian()
                    RowDivider()
                    addIranian()
                }
            } else {
                SettingArrow(
                    title = stringResource(R.string.add_blocked),
                    summary = stringResource(R.string.add_blocked_summary),
                    onClick = { setSelected(selected + AppCatalog.blockedServices) },
                )
            }
            RowDivider()
            SettingArrow(
                title = stringResource(R.string.clear_all),
                onClick = { setSelected(emptySet()) },
            )
        }
    }

    if (tv) {
        // Android TV: matching Settings' two-pane sidebar — focusing a mode immediately switches it,
        // and Search stays a sculpted button until explicitly clicked so the keyboard never pops up on focus.
        val backFocus = remember { FocusRequester() }
        val modeFocus = remember { List(modes.size) { FocusRequester() } }
        val searchButtonFocus = remember { FocusRequester() }
        val searchFieldFocus = remember { FocusRequester() }
        val activeModeIndex = modes.indexOf(mode).coerceAtLeast(0)
        var searchEditing by remember { mutableStateOf(false) }
        var wasSearchEditing by remember { mutableStateOf(false) }
        val modeIcons = remember { listOf(R.drawable.ic_nav_apps, R.drawable.ic_split_tunnel, R.drawable.ic_nav_apps_filled) }

        fun selectMode(next: SplitMode) {
            if (next == mode) return
            searchEditing = false
            changed = true
            store.updateSettings { it.copy(splitMode = next) }
        }

        BackHandler(enabled = searchEditing) {
            searchEditing = false
        }

        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { modeFocus[activeModeIndex].requestFocus() }
        }

        LaunchedEffect(searchEditing) {
            if (searchEditing) {
                wasSearchEditing = true
                withFrameNanos { }
                runCatching { searchFieldFocus.requestFocus() }
                keyboard?.show()
            } else if (wasSearchEditing) {
                wasSearchEditing = false
                keyboard?.hide()
                withFrameNanos { }
                runCatching { searchButtonFocus.requestFocus() }
            }
        }

        Column(Modifier.fillMaxSize().background(Palette.bgBase)) {
            PageHeader(
                title = stringResource(R.string.split_tunnel),
                onBack = onBack,
                backModifier = Modifier
                    .focusRequester(backFocus)
                    .focusProperties { down = modeFocus[activeModeIndex] },
                fullWidth = true,
            )
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 40.dp, end = 40.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                Column(modifier = Modifier.width(268.dp).fillMaxHeight()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvSculptedSurface(22.dp)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        modes.forEachIndexed { index, item ->
                            TvCategoryButton(
                                icon = modeIcons[index],
                                label = modeTabs[index],
                                selected = mode == item,
                                modifier = Modifier
                                    .focusRequester(modeFocus[index])
                                    .focusProperties {
                                        if (index == 0) up = backFocus
                                    }
                                    .onFocusChanged { if (it.isFocused) selectMode(item) },
                                onClick = { selectMode(item) },
                            )
                        }
                    }
                    Text(
                        modeHint,
                        color = Palette.textTertiary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
                    )
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    if (showApply) {
                        ActionButton(
                            text = stringResource(R.string.apply_now),
                            primary = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 14.dp)
                                .focusProperties { start = modeFocus[activeModeIndex] },
                            onClick = {
                                changed = false
                                vpn.reconnect()
                            },
                        )
                    }

                    if (mode == SplitMode.ALL) {
                        Box(
                            modifier = Modifier.fillMaxWidth().tvSculptedSurface(20.dp).padding(28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = modeHint,
                                color = Palette.textSecondary,
                                fontSize = 15.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        val list = orderedApps
                        if (list == null) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                InfiniteProgressIndicator()
                            }
                        } else {
                            val visible = list.filter {
                                query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)
                            }
                            // Quick pick bar right inside the mode's pane so Left/Right stays cleanly separated.
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                val quickActions = if (mode == SplitMode.EXCLUDE) {
                                    val iranian = stringResource(R.string.add_iranian_services) to { setSelected(selected + AppCatalog.iranianServices) }
                                    val russian = stringResource(R.string.add_russian_services) to { setSelected(selected + AppCatalog.russianServices) }
                                    val clear = stringResource(R.string.clear_all) to { setSelected(emptySet()) }
                                    if (preferIranian) listOf(iranian, russian, clear) else listOf(russian, iranian, clear)
                                } else {
                                    listOf(
                                        stringResource(R.string.add_blocked) to { setSelected(selected + AppCatalog.blockedServices) },
                                        stringResource(R.string.clear_all) to { setSelected(emptySet()) },
                                    )
                                }
                                quickActions.forEachIndexed { idx, (label, action) ->
                                    TvCompactChipButton(
                                        label = label,
                                        modifier = Modifier
                                            .then(if (idx == 0) Modifier.focusProperties { start = modeFocus[activeModeIndex] } else Modifier),
                                        onClick = action,
                                    )
                                }
                            }

                            // Apps count + click-to-edit Search bar.
                            if (searchEditing) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    TextField(
                                        value = query,
                                        onValueChange = { query = it },
                                        label = stringResource(R.string.search_apps),
                                        useLabelAsPlaceholder = true,
                                        singleLine = true,
                                        backgroundColor = Palette.bgSurface,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(
                                            onSearch = { searchEditing = false },
                                            onDone = { searchEditing = false },
                                        ),
                                        leadingIcon = {
                                            Icon(
                                                painterResource(R.drawable.ic_search), null,
                                                Modifier.padding(start = 16.dp, end = 6.dp).size(20.dp),
                                                tint = Palette.brand,
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .focusRequester(searchFieldFocus)
                                            .onPreviewKeyEvent { ev ->
                                                if (ev.type == KeyEventType.KeyDown && (ev.key == Key.Enter || ev.key == Key.NumPadEnter || ev.key == Key.DirectionDown)) {
                                                    searchEditing = false
                                                    ev.key != Key.DirectionDown
                                                } else false
                                            },
                                    )
                                    TvIconButton(
                                        icon = R.drawable.ic_close,
                                        contentDescription = stringResource(R.string.clear_search),
                                        onClick = {
                                            if (query.isNotEmpty()) query = "" else searchEditing = false
                                        },
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.apps_count, list.count { it.packageName in selected }, list.size),
                                        color = Palette.brand,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f).padding(start = 6.dp),
                                    )
                                    TvSearchButton(
                                        query = query,
                                        modifier = Modifier
                                            .focusRequester(searchButtonFocus)
                                            .focusProperties { start = modeFocus[activeModeIndex] },
                                        onClick = { searchEditing = true },
                                    )
                                    if (query.isNotEmpty()) {
                                        TvIconButton(
                                            icon = R.drawable.ic_close,
                                            contentDescription = stringResource(R.string.clear_search),
                                            onClick = { query = "" },
                                        )
                                    }
                                }
                            }

                            if (visible.isEmpty()) {
                                Text(
                                    stringResource(R.string.no_apps_found),
                                    color = Palette.textTertiary,
                                    modifier = Modifier.padding(12.dp),
                                    fontSize = 15.sp,
                                )
                            } else {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .tvSculptedSurface(20.dp)
                                        .focusProperties { start = modeFocus[activeModeIndex] },
                                    state = listState,
                                ) {
                                    itemsIndexed(visible, key = { _, app -> app.packageName }) { index, app ->
                                        val checked = app.packageName in selected
                                        val toggle = { setSelected(if (checked) selected - app.packageName else selected + app.packageName) }
                                        AppRow(app, checked, first = index == 0, last = index == visible.lastIndex, flat = true, onToggle = toggle)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize().background(Palette.bgBase).imePadding()) {
        Column(Modifier.fillMaxSize()) {
            if (editing) Spacer(Modifier.statusBarsPadding())
            else PageHeader(stringResource(R.string.split_tunnel), onBack = onBack)
            LazyColumn(
                Modifier.align(Alignment.CenterHorizontally).widthIn(max = MaxContentWidth).fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp + navBottom),
            ) {
                if (!editing) item {
                    ModeSelector(
                        tabs = modeTabs,
                        selectedIndex = modes.indexOf(mode),
                        onSelect = { index ->
                            dismissSearch()
                            changed = true
                            store.updateSettings { it.copy(splitMode = modes[index]) }
                        },
                    )
                    Text(
                        modeHint,
                        color = Palette.textTertiary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 16.dp),
                    )
                }

                if (showApply && !editing) {
                    item {
                        SectionCard(Modifier.padding(top = 16.dp)) {
                            SettingArrow(
                                title = stringResource(R.string.apply_now),
                                titleColor = Palette.brand,
                                summary = stringResource(R.string.apply_now_summary),
                                onClick = {
                                    changed = false
                                    vpn.reconnect()
                                },
                            )
                        }
                    }
                }

                if (mode == SplitMode.ALL) return@LazyColumn

                if (!editing) item {
                    SectionTitle(stringResource(R.string.quick_pick))
                    quickPickCard()
                }

                val list = orderedApps
                if (list == null) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            InfiniteProgressIndicator()
                        }
                    }
                    return@LazyColumn
                }

                val visible = list
                    .filter { query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true) }
                item(key = "app-search") {
                    if (!editing) SectionTitle(stringResource(R.string.apps_count, list.count { it.packageName in selected }, list.size))
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        label = stringResource(R.string.search_apps),
                        useLabelAsPlaceholder = true,
                        singleLine = true,
                        backgroundColor = Color.Transparent,
                        cornerRadius = 16.dp,
                        leadingIcon = {
                            Icon(
                                painterResource(R.drawable.ic_search), null,
                                Modifier.padding(start = 16.dp, end = 6.dp).size(20.dp),
                                tint = Palette.brand.copy(alpha = 0.85f),
                            )
                        },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                Icon(
                                    painterResource(R.drawable.ic_close), stringResource(R.string.clear_search),
                                    Modifier.size(48.dp).clickable { query = "" }.padding(14.dp),
                                    tint = Palette.textSecondary,
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvSculptedSurface(16.dp)
                            .onFocusChanged { searchFocused = it.hasFocus },
                    )
                    Spacer(Modifier.height(12.dp))
                }
                if (visible.isEmpty()) item {
                    Text(
                        stringResource(R.string.no_apps_found),
                        color = Palette.textTertiary,
                        modifier = Modifier.padding(12.dp),
                        fontSize = 15.sp,
                    )
                }
                itemsIndexed(visible, key = { _, app -> app.packageName }) { index, app ->
                    val checked = app.packageName in selected
                    val toggle = { setSelected(if (checked) selected - app.packageName else selected + app.packageName) }
                    AppRow(app, checked, first = index == 0, last = index == visible.lastIndex, onToggle = toggle)
                }
            }
        }
    }
}

/** Sculpted 3-tab selector for phone Split tunnelling with lit cyan active pill matching TV. */
@Composable
private fun ModeSelector(
    tabs: List<String>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .tvSculptedSurface(18.dp)
            .padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        tabs.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            val hovered by interaction.collectIsHoveredAsState()
            val highlighted = selected || focused || hovered
            val lit = animateFloatAsState(if (highlighted) 1f else 0f, tween(180), label = "tabLit")
            val textColor by animateColorAsState(
                if (highlighted) Palette.onFocus else Palette.textSecondary,
                tween(180),
                label = "tabColor",
            )
            val shape = RoundedCornerShape(13.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .drawWithCache {
                        val radius = CornerRadius(13.dp.toPx())
                        val end = Offset(size.width, size.height)
                        val activeFill = Brush.linearGradient(
                            listOf(lerp(Palette.brand, Color.White, 0.22f), lerp(Palette.brand, Palette.onFocus, 0.14f)),
                            Offset.Zero,
                            end,
                        )
                        onDrawBehind {
                            if (lit.value > 0f) {
                                drawRoundRect(activeFill, Offset.Zero, size, radius, alpha = lit.value)
                            }
                        }
                    }
                    .hoverable(interaction)
                    .clickable(interaction, LocalIndication.current) { onSelect(index) }
                    .padding(vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = textColor,
                    fontSize = 14.sp,
                    fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** One row of a visually continuous sculpted card built from separate lazy items. */
@Composable
private fun AppRow(
    app: AppEntry,
    checked: Boolean,
    first: Boolean,
    last: Boolean,
    flat: Boolean = false,
    onToggle: () -> Unit,
) {
    val top = if (first) 20.dp else 0.dp
    val bottom = if (last) 20.dp else 0.dp
    val containerMod = if (flat) Modifier else Modifier
        .clip(RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom))
        .drawWithCache {
            val hair = 1.dp.toPx()
            val half = hair / 2f
            val r = 20.dp.toPx()
            val bg = Color(0xFF1F1F25)
            val sideColor = Color.White.copy(alpha = 0.11f)
            val topColor = Color.White.copy(alpha = 0.20f)
            val bottomColor = Color.White.copy(alpha = 0.07f)
            onDrawBehind {
                drawRect(bg)
                val topInset = if (first) r else 0f
                val bottomInset = if (last) r else 0f
                // Left and right continuous edges.
                drawLine(sideColor, Offset(half, topInset), Offset(half, size.height - bottomInset), hair)
                drawLine(sideColor, Offset(size.width - half, topInset), Offset(size.width - half, size.height - bottomInset), hair)
                if (first) {
                    drawLine(topColor, Offset(r, half), Offset(size.width - r, half), hair)
                    drawArc(
                        color = topColor, startAngle = 180f, sweepAngle = 90f, useCenter = false,
                        topLeft = Offset(half, half),
                        size = androidx.compose.ui.geometry.Size(r * 2 - hair, r * 2 - hair),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(hair),
                    )
                    drawArc(
                        color = topColor, startAngle = 270f, sweepAngle = 90f, useCenter = false,
                        topLeft = Offset(size.width - r * 2 + half, half),
                        size = androidx.compose.ui.geometry.Size(r * 2 - hair, r * 2 - hair),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(hair),
                    )
                }
                if (last) {
                    drawLine(bottomColor, Offset(r, size.height - half), Offset(size.width - r, size.height - half), hair)
                    drawArc(
                        color = bottomColor, startAngle = 90f, sweepAngle = 90f, useCenter = false,
                        topLeft = Offset(half, size.height - r * 2 + half),
                        size = androidx.compose.ui.geometry.Size(r * 2 - hair, r * 2 - hair),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(hair),
                    )
                    drawArc(
                        color = bottomColor, startAngle = 0f, sweepAngle = 90f, useCenter = false,
                        topLeft = Offset(size.width - r * 2 + half, size.height - r * 2 + half),
                        size = androidx.compose.ui.geometry.Size(r * 2 - hair, r * 2 - hair),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(hair),
                    )
                }
            }
        }
    Column(containerMod) {
        SettingRow(
            title = app.label,
            summary = "\u2066${app.packageName}\u2069",
            leading = { AppIcon(app.packageName) },
            trailing = {
                val rowLit = LocalRowHighlighted.current
                val colors = if (rowLit) {
                    CheckboxDefaults.checkboxColors(
                        checkedForegroundColor = Palette.brand,
                        checkedBackgroundColor = Palette.onFocus,
                        uncheckedForegroundColor = Palette.onFocus.copy(alpha = 0.45f),
                        uncheckedBackgroundColor = Palette.onFocus.copy(alpha = 0.22f),
                    )
                } else {
                    CheckboxDefaults.checkboxColors()
                }
                Checkbox(state = ToggleableState(checked), onClick = null, colors = colors)
            },
            cornerRadius = 16.dp,
            padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            onClick = onToggle,
        )
        if (!last) RowDivider()
    }
}

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val icon by produceState(IconCache.peek(packageName), packageName) {
        if (value == null) value = withContext(Dispatchers.IO) { IconCache.load(context, packageName) }
    }
    val bitmap = icon
    val modifier = Modifier.size(38.dp)
    if (bitmap != null) Image(bitmap, null, modifier) else Spacer(modifier)
}

/** Sculpted TV Search button — never opens the soft keyboard on focus; opens the TextField only on click. */
@Composable
private fun TvSearchButton(query: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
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
        tween(if (pressed) 90 else 180),
        label = "searchBtnScale",
    )
    val lit = animateFloatAsState(if (highlighted) 1f else 0f, tween(180), label = "searchBtnLit")
    val contentColor by animateColorAsState(
        when {
            highlighted -> Palette.onFocus
            query.isNotEmpty() -> Palette.textPrimary
            else -> Palette.textSecondary
        },
        tween(180),
        label = "searchBtnColor",
    )
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .tvSculptedSurface(14.dp)
            .clip(shape)
            .drawWithCache {
                val radius = CornerRadius(14.dp.toPx())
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
            .clickable(interaction, LocalIndication.current, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_search),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = if (highlighted) Palette.onFocus else Palette.brand,
        )
        Text(
            text = query.ifBlank { stringResource(R.string.search_apps) },
            color = contentColor,
            fontSize = 14.sp,
            fontWeight = if (highlighted || query.isNotEmpty()) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Compact sculpted TV action chip for Quick Pick actions in Split tunnelling. */
@Composable
private fun TvCompactChipButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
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
        tween(if (pressed) 90 else 180),
        label = "chipScale",
    )
    val lit = animateFloatAsState(if (highlighted) 1f else 0f, tween(180), label = "chipLit")
    val contentColor by animateColorAsState(
        if (highlighted) Palette.onFocus else Palette.textPrimary,
        tween(180),
        label = "chipColor",
    )
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .tvSculptedSurface(14.dp)
            .clip(shape)
            .drawWithCache {
                val radius = CornerRadius(14.dp.toPx())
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
            .clickable(interaction, LocalIndication.current, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun clearAppIconCache() {
    IconCache.clear()
}

private object IconCache {
    private val cache = LruCache<String, ImageBitmap>(120)

    fun peek(packageName: String): ImageBitmap? = cache.get(packageName)

    fun clear() {
        cache.evictAll()
    }

    fun load(context: Context, packageName: String): ImageBitmap? = runCatching {
        context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap()
    }.getOrNull()?.also { cache.put(packageName, it) }
}
