package com.dostup.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dostup.app.BuildConfig
import com.dostup.app.R
import com.dostup.app.awg.Obfuscation
import com.dostup.app.awg.QuicMask
import com.dostup.app.data.DnsOption
import com.dostup.app.data.Store
import com.dostup.app.system.BackgroundWork
import com.dostup.app.tile.ToggleTileService
import com.dostup.app.update.UpdateChecker
import com.dostup.app.vpn.VpnController
import com.dostup.app.warp.WarpApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.amnezia.awg.config.Config
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.BufferedReader
import java.io.File
import java.io.StringReader

private val ENDPOINT_PATTERN = Regex("""^(\[[0-9a-fA-F:]+]|[\w.\-]+):\d{1,5}$""")

private enum class TvSettingsCategory(@param:DrawableRes val icon: Int, @param:StringRes val titleRes: Int) {
    CONNECTION(R.drawable.ic_lan, R.string.section_connection),
    ADVANCED(R.drawable.ic_advanced, R.string.section_advanced),
    CONFIG(R.drawable.ic_copy_config, R.string.section_config),
    ABOUT(R.drawable.ic_update_info, R.string.section_about),
}

@Composable
fun SettingsScreen(
    vpn: VpnController,
    store: Store,
    updates: UpdateChecker,
    requestConnect: () -> Unit,
    openUpdate: () -> Unit,
    openApps: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val tv = remember(context) { isTelevision(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    val newVersion by updates.newVersion.collectAsStateWithLifecycle()
    var customConfig by remember { mutableStateOf(store.customConfig) }
    var endpointText by rememberSaveable { mutableStateOf(settings.manualEndpoint ?: "162.159.192.1:2408") }
    var manualEndpoint by remember { mutableStateOf(settings.manualEndpoint != null) }
    var tileAdded by remember { mutableStateOf(store.tileAdded) }
    var confirmReset by remember { mutableStateOf(false) }
    var editSni by remember { mutableStateOf(false) }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    var editWarpPlus by remember { mutableStateOf(false) }
    var proxyEnabled by remember { mutableStateOf(store.telegramProxyEnabled) }
    var warpPlusKey by remember { mutableStateOf(store.warpPlusKey) }
    var batteryOk by remember { mutableStateOf(BackgroundWork.batteryUnrestricted(context)) }
    // The answer comes from a system screen: read it again whenever the user is back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { batteryOk = BackgroundWork.batteryUnrestricted(context) }
    val autostart = remember { BackgroundWork.autostartIntent(context) }
    val makerBattery = remember { BackgroundWork.makerBatteryIntent(context) }

    fun withConfig(action: (String) -> Unit) {
        scope.launch {
            val text = runCatching { withContext(Dispatchers.IO) { vpn.exportConfig() } }
            text.onSuccess(action).onFailure {
                val message = if (it is WarpApiException) resources.getString(R.string.err_register)
                    else resources.getString(R.string.toast_config_failed, it.message.orEmpty())
                toast(context, message)
            }
        }
    }

    val customBanner: @Composable () -> Unit = {
        SectionCard {
            SettingRow(
                title = stringResource(R.string.custom_in_use),
                summary = stringResource(R.string.custom_in_use_summary),
                leading = { IconBadge(R.drawable.ic_disguise) },
            )
            RowDivider()
            SettingArrow(
                title = stringResource(R.string.back_to_warp),
                titleColor = Palette.brand,
                icon = R.drawable.ic_autostart,
                onClick = {
                    store.customConfig = null
                    customConfig = null
                },
            )
        }
    }

    val connectionCard: @Composable () -> Unit = {
        SectionCard {
            SettingSwitch(
                title = stringResource(R.string.allow_lan),
                summary = stringResource(R.string.allow_lan_summary),
                checked = settings.allowLan,
                icon = R.drawable.ic_lan,
                onCheckedChange = vpn::setAllowLan,
            )
            if (tv && customConfig == null) {
                RowDivider()
                SettingSwitch(
                    title = stringResource(R.string.quick_connect),
                    summary = stringResource(R.string.quick_connect_summary),
                    checked = settings.quickConnect,
                    icon = R.drawable.ic_server,
                    onCheckedChange = { enabled ->
                        store.updateSettings { it.copy(quickConnect = enabled) }
                        val current = vpn.status.value
                        if (current is com.dostup.app.vpn.VpnStatus.Connected || current is com.dostup.app.vpn.VpnStatus.Working) {
                            toast(context, resources.getString(R.string.quick_connect_next))
                        }
                    },
                )
            }
            if (openApps != null) {
                RowDivider()
                SettingArrow(
                    title = stringResource(R.string.split_tunnel),
                    icon = R.drawable.ic_split_tunnel,
                    onClick = openApps,
                )
            }
            if (!tv) {
                RowDivider()
                SettingArrow(
                    title = stringResource(R.string.tile_title),
                    summary = if (tileAdded) stringResource(R.string.tile_added) else stringResource(R.string.tile_add),
                    icon = R.drawable.ic_tile,
                    onClick = {
                        if (tileAdded) return@SettingArrow
                        val asked = ToggleTileService.requestAdd(context) { added ->
                            tileAdded = added
                            if (added) toast(context, resources.getString(R.string.toast_tile_added))
                        }
                        if (!asked) toast(context, resources.getString(R.string.toast_tile_manual))
                    },
                )
            }
            if (customConfig == null && vpn.telegramProxyAvailable) {
                RowDivider()
                SettingSwitch(
                    title = stringResource(R.string.telegram_proxy),
                    summary = stringResource(R.string.telegram_proxy_hint),
                    checked = proxyEnabled,
                    icon = R.drawable.ic_telegram,
                    onCheckedChange = { on ->
                        proxyEnabled = on
                        vpn.setTelegramProxyEnabled(on)
                    },
                )
            }
        }
    }

    val backgroundCard: @Composable () -> Unit = {
        SectionCard {
            SettingArrow(
                title = stringResource(R.string.battery_unrestricted),
                summary = stringResource(if (batteryOk) R.string.battery_unrestricted_on else R.string.battery_unrestricted_off),
                icon = R.drawable.ic_battery_ok,
                iconTint = if (batteryOk) Palette.brand else Palette.warning,
                iconBackground = if (batteryOk) Palette.brandTint else Palette.bgSurface,
                onClick = {
                    if (batteryOk) BackgroundWork.openBatterySettings(context) else BackgroundWork.requestBatteryUnrestricted(context)
                },
            )
            autostart?.let { intent ->
                RowDivider()
                SettingArrow(
                    title = stringResource(R.string.autostart),
                    summary = stringResource(R.string.autostart_summary),
                    icon = R.drawable.ic_autostart,
                    onClick = { BackgroundWork.start(context, intent) },
                )
            }
            makerBattery?.let { intent ->
                RowDivider()
                SettingArrow(
                    title = stringResource(R.string.maker_battery),
                    summary = stringResource(R.string.maker_battery_summary),
                    icon = R.drawable.ic_advanced,
                    onClick = { BackgroundWork.start(context, intent) },
                )
            }
        }
    }

    val configCard: @Composable () -> Unit = {
        SectionCard {
            if (!tv) {
                SettingArrow(
                    title = stringResource(R.string.share_config),
                    summary = stringResource(R.string.share_config_summary),
                    icon = R.drawable.ic_share_vpn,
                    onClick = { withConfig { shareConfig(context, it) } },
                )
                RowDivider()
            }
            SettingArrow(
                title = stringResource(R.string.copy_config),
                icon = R.drawable.ic_copy_config,
                onClick = {
                    withConfig {
                        copyToClipboard(context, it)
                        toast(context, resources.getString(R.string.toast_config_copied))
                    }
                },
            )
            RowDivider()
            SettingArrow(
                title = stringResource(R.string.import_config),
                summary = stringResource(R.string.import_config_summary),
                icon = R.drawable.ic_import_config,
                onClick = {
                    val text = readClipboard(context)
                    val error = validateConfig(context, text)
                    if (error != null) {
                        toast(context, error)
                    } else {
                        store.customConfig = text
                        customConfig = text
                        toast(context, resources.getString(R.string.toast_config_imported))
                    }
                },
            )
            if (tv) {
                RowDivider()
                SettingArrow(
                    title = stringResource(R.string.share_config),
                    summary = stringResource(R.string.share_config_summary),
                    icon = R.drawable.ic_share_vpn,
                    onClick = { withConfig { shareConfig(context, it) } },
                )
            }
        }
    }

    val advancedMainCard: @Composable () -> Unit = {
        SectionCard {
            val obfuscations = listOf<Obfuscation?>(null) + Obfuscation.entries
            SettingOption(
                title = stringResource(R.string.disguise),
                summary = settings.obfuscation?.let { stringResource(it.summaryRes) } ?: stringResource(R.string.disguise_auto_summary),
                items = obfuscations.map { it?.let { o -> stringResource(o.titleRes) } ?: stringResource(R.string.auto) },
                selectedIndex = obfuscations.indexOf(settings.obfuscation),
                icon = R.drawable.ic_disguise,
                onSelectedIndexChange = { index -> store.updateSettings { it.copy(obfuscation = obfuscations[index]) } },
            )
            RowDivider()
            SettingOption(
                title = stringResource(R.string.server),
                summary = if (manualEndpoint) stringResource(R.string.server_manual_summary) else stringResource(R.string.server_auto_summary),
                items = listOf(stringResource(R.string.auto), stringResource(R.string.manual)),
                selectedIndex = if (manualEndpoint) 1 else 0,
                icon = R.drawable.ic_server,
                onSelectedIndexChange = { index ->
                    manualEndpoint = index == 1
                    store.updateSettings {
                        it.copy(manualEndpoint = if (manualEndpoint && ENDPOINT_PATTERN.matches(endpointText)) endpointText else null)
                    }
                },
            )
            if (manualEndpoint) {
                TextField(
                    value = endpointText,
                    onValueChange = { value ->
                        endpointText = value.trim()
                        if (ENDPOINT_PATTERN.matches(endpointText)) {
                            store.updateSettings { it.copy(manualEndpoint = endpointText) }
                        }
                    },
                    label = stringResource(R.string.address_port),
                    singleLine = true,
                    backgroundColor = Color(0xFF15151A),
                    cornerRadius = 14.dp,
                    borderColor = if (ENDPOINT_PATTERN.matches(endpointText)) Palette.brand else Palette.danger,
                    textStyle = MiuixTheme.textStyles.main.copy(textDirection = TextDirection.Ltr),
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                )
            }
            RowDivider()
            SettingOption(
                title = stringResource(R.string.dns),
                summary = "\u2066${settings.dns.servers.take(2).joinToString()}\u2069",
                items = DnsOption.entries.map { stringResource(it.titleRes) },
                selectedIndex = settings.dns.ordinal,
                icon = R.drawable.ic_dns,
                onSelectedIndexChange = { index -> store.updateSettings { it.copy(dns = DnsOption.entries[index]) } },
            )
            RowDivider()
            SettingArrow(
                title = stringResource(R.string.quic_site),
                summary = settings.quicSni.ifBlank { stringResource(R.string.quic_site_random) },
                icon = R.drawable.ic_sni,
                onClick = { editSni = true },
            )
            RowDivider()
            SettingArrow(
                title = stringResource(R.string.repick_server),
                summary = stringResource(R.string.repick_server_summary),
                icon = R.drawable.ic_autostart,
                onClick = {
                    vpn.forgetServer()
                    toast(context, resources.getString(R.string.toast_repick_server))
                },
            )
        }
    }

    val accountCard: @Composable () -> Unit = {
        SectionCard {
            SettingArrow(
                title = stringResource(R.string.warp_plus_key),
                summary = warpPlusKey?.let(::maskKey) ?: stringResource(R.string.warp_plus_none),
                icon = R.drawable.ic_license_key,
                onClick = { editWarpPlus = true },
            )
            RowDivider()
            SettingArrow(
                title = stringResource(R.string.reregister),
                summary = if (store.account != null) stringResource(R.string.reregister_summary) else stringResource(R.string.reregister_summary_none),
                icon = R.drawable.ic_autostart,
                onClick = { confirmReset = true },
            )
        }
    }

    val aboutCard: @Composable () -> Unit = {
        SectionCard {
            SettingRow(
                title = "\u2066ByeByeRKN ${BuildConfig.VERSION_NAME}\u2069",
                summary = "\u2066AmneziaWG ${vpn.awgVersion}\u2069",
                leading = { IconBadge(R.drawable.ic_update_info) },
            )
            if (updates.enabled) {
                RowDivider()
                SettingArrow(
                    title = stringResource(R.string.update_check),
                    summary = newVersion?.let { stringResource(R.string.update_available, it) },
                    icon = R.drawable.ic_update,
                    badge = newVersion,
                    onClick = openUpdate,
                )
            }
            RowDivider()
            val activeLanguage = AppLanguage.active(LocalConfiguration.current.locales[0])
            SettingOption(
                title = stringResource(R.string.language),
                icon = R.drawable.ic_sni,
                items = AppLanguage.entries.map { it.nativeName },
                selectedIndex = activeLanguage.ordinal,
                onSelectedIndexChange = { index ->
                    val chosen = AppLanguage.entries[index]
                    if (chosen != activeLanguage) AppLocale.apply(context, chosen)
                },
            )
            RowDivider()
            SettingRow(
                title = stringResource(R.string.licenses),
                summary = stringResource(R.string.licenses_summary),
                leading = { IconBadge(R.drawable.ic_update_info, tint = Palette.textTertiary, background = Palette.bgSurface) },
            )
            RowDivider()
            SettingArrow(
                title = stringResource(R.string.telegram_channel),
                summary = "\u2066@ByeByeRKN_android\u2069",
                icon = R.drawable.ic_telegram,
                onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/ByeByeRKN_android"))
                    runCatching { context.startActivity(intent) }
                        .onFailure { toast(context, resources.getString(R.string.err_open_link)) }
                },
            )
        }
    }

    if (tv) {
        // Android TV: two-pane Settings (sculpted category sidebar + focused detail pane) so users never
        // have to scroll through 18 rows with a remote.
        var category by rememberSaveable { mutableStateOf(TvSettingsCategory.CONNECTION) }
        val backFocus = remember { FocusRequester() }
        val categoryFocus = remember { List(TvSettingsCategory.entries.size) { FocusRequester() } }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { categoryFocus[category.ordinal].requestFocus() }
        }

        Column(Modifier.fillMaxSize().background(Palette.bgBase)) {
            PageHeader(
                title = stringResource(R.string.nav_settings),
                onBack = onBack,
                backModifier = Modifier
                    .focusRequester(backFocus)
                    .focusProperties { down = categoryFocus[category.ordinal] },
                fullWidth = true,
            )
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 40.dp, end = 40.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                Column(
                    modifier = Modifier
                        .width(268.dp)
                        .tvSculptedSurface(22.dp)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TvSettingsCategory.entries.forEachIndexed { index, item ->
                        TvCategoryButton(
                            icon = item.icon,
                            label = stringResource(item.titleRes),
                            selected = category == item,
                            hasBadge = item == TvSettingsCategory.ABOUT && newVersion != null,
                            modifier = Modifier
                                .focusRequester(categoryFocus[index])
                                .focusProperties {
                                    if (index == 0) up = backFocus
                                }
                                .onFocusChanged { if (it.isFocused) category = item },
                            onClick = { category = item },
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .focusProperties { start = categoryFocus[category.ordinal] },
                ) {
                    Crossfade(targetState = category, animationSpec = tween(150), label = "tvSettingsPane") { current ->
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 28.dp),
                        ) {
                            when (current) {
                                TvSettingsCategory.CONNECTION -> {
                                    if (customConfig != null) {
                                        item {
                                            customBanner()
                                            Spacer(Modifier.height(14.dp))
                                        }
                                    }
                                    item {
                                        SectionTitle(stringResource(R.string.section_connection), Modifier.padding(top = 0.dp))
                                        connectionCard()
                                    }
                                    item {
                                        SectionTitle(stringResource(R.string.section_background))
                                        backgroundCard()
                                    }
                                }
                                TvSettingsCategory.ADVANCED -> {
                                    item {
                                        SectionTitle(stringResource(R.string.section_advanced), Modifier.padding(top = 0.dp))
                                        advancedMainCard()
                                    }
                                    item {
                                        SectionTitle(stringResource(R.string.section_account))
                                        accountCard()
                                    }
                                }
                                TvSettingsCategory.CONFIG -> {
                                    if (customConfig != null) {
                                        item {
                                            customBanner()
                                            Spacer(Modifier.height(14.dp))
                                        }
                                    }
                                    item {
                                        SectionTitle(stringResource(R.string.section_config), Modifier.padding(top = 0.dp))
                                        configCard()
                                    }
                                }
                                TvSettingsCategory.ABOUT -> {
                                    item {
                                        SectionTitle(stringResource(R.string.section_about), Modifier.padding(top = 0.dp))
                                        aboutCard()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
        val listState = rememberLazyListState()
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val itemFadeIn = remember { tween<Float>(200, easing = FastOutSlowInEasing) }
        val itemFadeOut = remember { tween<Float>(140, easing = FastOutSlowInEasing) }
        val itemPlace = remember { tween<androidx.compose.ui.unit.IntOffset>(240, easing = FastOutSlowInEasing) }
        val advancedIndex = if (customConfig != null) 5 else 4
        LaunchedEffect(showAdvanced) {
            if (showAdvanced) {
                listState.animateScrollToItem(advancedIndex)
            }
        }
        Column(Modifier.fillMaxSize().background(Palette.bgBase)) {
            PageHeader(stringResource(R.string.nav_settings), onBack = onBack)
            LazyColumn(
                Modifier.align(Alignment.CenterHorizontally).widthIn(max = MaxContentWidth).fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp + navBottom),
            ) {
                if (customConfig != null) {
                    item(key = "custom") {
                        Spacer(Modifier.height(6.dp))
                        customBanner()
                    }
                }

                item(key = "connection") {
                    SectionTitle(stringResource(R.string.section_connection))
                    connectionCard()
                }

                item(key = "background") {
                    SectionTitle(stringResource(R.string.section_background))
                    backgroundCard()
                }

                item(key = "share") {
                    SectionTitle(stringResource(R.string.section_share))
                    ShareCard(settings.shareVpn, requestConnect)
                }

                item(key = "config") {
                    SectionTitle(stringResource(R.string.section_config))
                    configCard()
                }

                item(key = "advanced-toggle") {
                    SectionTitle(stringResource(R.string.section_advanced))
                    SectionCard {
                        SettingArrow(
                            title = if (showAdvanced) stringResource(R.string.advanced_hide) else stringResource(R.string.advanced_show),
                            summary = stringResource(R.string.advanced_summary),
                            icon = R.drawable.ic_advanced,
                            onClick = { showAdvanced = !showAdvanced },
                        )
                    }
                }

                if (showAdvanced) {
                    item(key = "advanced-main") {
                        Box(Modifier.animateItem(itemFadeIn, itemPlace, itemFadeOut).padding(top = 12.dp)) {
                            advancedMainCard()
                        }
                    }
                    item(key = "advanced-account") {
                        Column(Modifier.animateItem(itemFadeIn, itemPlace, itemFadeOut)) {
                            SectionTitle(stringResource(R.string.section_account))
                            accountCard()
                        }
                    }
                }

                item(key = "about") {
                    Column(Modifier.animateItem(itemFadeIn, itemPlace, itemFadeOut)) {
                        SectionTitle(stringResource(R.string.section_about))
                        aboutCard()
                    }
                }
            }
        }
    }

    WarpPlusDialog(
        show = editWarpPlus,
        current = warpPlusKey.orEmpty(),
        onDismiss = { editWarpPlus = false },
        onSave = { value ->
            editWarpPlus = false
            scope.launch {
                val message = if (value.isBlank()) {
                    vpn.forgetWarpPlusKey()
                    resources.getString(R.string.warp_plus_forgotten)
                } else {
                    toast(context, resources.getString(R.string.warp_plus_checking))
                    vpn.setWarpPlusKey(value)
                }
                warpPlusKey = store.warpPlusKey
                toast(context, message)
            }
        },
    )

    SniDialog(
        show = editSni,
        current = settings.quicSni,
        onDismiss = { editSni = false },
        onSave = { value ->
            editSni = false
            store.updateSettings { it.copy(quicSni = value.trim()) }
        },
    )

    AppDialog(
        show = confirmReset,
        title = stringResource(R.string.reregister_dialog_title),
        summary = stringResource(R.string.reregister_dialog_text),
        onDismissRequest = { confirmReset = false },
    ) {
        DialogButtons(
            confirm = stringResource(R.string.reregister_confirm),
            onDismiss = { confirmReset = false },
            onConfirm = {
                confirmReset = false
                vpn.resetAccount()
                toast(context, resources.getString(R.string.toast_reregister))
            },
        )
    }
}

@Composable
internal fun TvCategoryButton(
    @DrawableRes icon: Int,
    label: String,
    selected: Boolean,
    hasBadge: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val highlighted = focused || hovered
    val scale by animateFloatAsState(
        when {
            pressed -> 0.97f
            highlighted -> 1.02f
            else -> 1f
        },
        tween(if (pressed) 90 else 180),
        label = "catScale",
    )
    val lit = animateFloatAsState(if (highlighted) 1f else 0f, tween(180), label = "catLit")
    val contentColor by animateColorAsState(
        when {
            highlighted -> Palette.onFocus
            selected -> Palette.brand
            else -> Palette.textSecondary
        },
        tween(180),
        label = "catColor",
    )
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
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
                    if (selected && lit.value < 1f) {
                        drawRoundRect(Palette.brandTint, Offset.Zero, size, radius)
                    }
                    if (lit.value > 0f) {
                        drawRoundRect(focusedFill, Offset.Zero, size, radius, alpha = lit.value)
                    }
                }
            }
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(20.dp)
                .clip(CircleShape)
                .background(if (selected && !highlighted) Palette.brand else Color.Transparent),
        )
        Spacer(Modifier.width(10.dp))
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(21.dp),
            tint = contentColor,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            color = contentColor,
            fontSize = 15.sp,
            fontWeight = if (selected || highlighted) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (hasBadge) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (highlighted) Palette.onFocus else Palette.brand),
            )
        }
    }
}

@Composable
private fun WarpPlusDialog(show: Boolean, current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var draft by remember(show) { mutableStateOf(current) }
    AppDialog(
        show = show,
        title = stringResource(R.string.warp_plus_key),
        summary = stringResource(R.string.warp_plus_dialog_text),
        onDismissRequest = onDismiss,
    ) {
        TextField(
            value = draft,
            onValueChange = { draft = it.trim() },
            label = "xxxxxxxx-xxxxxxxx-xxxxxxxx",
            useLabelAsPlaceholder = true,
            singleLine = true,
            backgroundColor = Color(0xFF15151A),
            cornerRadius = 14.dp,
            textStyle = MiuixTheme.textStyles.main.copy(textDirection = TextDirection.Ltr),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        DialogButtons(confirm = stringResource(R.string.save), onDismiss = onDismiss, onConfirm = { onSave(draft) })
    }
}

/** Enough of the key to recognise it, not to copy it from a screenshot. */
private fun maskKey(key: String) = "\u2066${key.take(4)}…${key.takeLast(4)}\u2069"

@Composable
private fun SniDialog(show: Boolean, current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var draft by remember(show) { mutableStateOf(current) }
    AppDialog(
        show = show,
        title = stringResource(R.string.quic_site),
        summary = stringResource(R.string.quic_site_hint, QuicMask.defaultSni.take(3).joinToString()),
        onDismissRequest = onDismiss,
    ) {
        TextField(
            value = draft,
            onValueChange = { draft = it },
            label = "ya.ru",
            useLabelAsPlaceholder = true,
            singleLine = true,
            backgroundColor = Color(0xFF15151A),
            cornerRadius = 14.dp,
            textStyle = MiuixTheme.textStyles.main.copy(textDirection = TextDirection.Ltr),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        DialogButtons(confirm = stringResource(R.string.save), onDismiss = onDismiss, onConfirm = { onSave(draft) })
    }
}

@Composable
internal fun DialogButtons(confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val context = LocalContext.current
    val tv = remember(context) { isTelevision(context) }
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(tv) {
        if (tv) {
            withFrameNanos { }
            runCatching { primaryFocus.requestFocus() }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ActionButton(text = stringResource(R.string.cancel), onClick = onDismiss, modifier = Modifier.weight(1f))
        ActionButton(
            text = confirm,
            onClick = onConfirm,
            primary = true,
            modifier = Modifier.weight(1f).focusRequester(primaryFocus),
        )
    }
}

private fun validateConfig(context: Context, text: String?): String? {
    if (text.isNullOrBlank()) return context.getString(R.string.err_clipboard_empty)
    return try {
        Config.parse(BufferedReader(StringReader(text)))
        null
    } catch (e: Exception) {
        context.getString(R.string.err_not_a_config, e.message.orEmpty())
    }
}

private fun shareConfig(context: Context, text: String) {
    val dir = File(context.cacheDir, "export").apply { mkdirs() }
    val file = File(dir, "byebyerkn.conf").apply { writeText(text) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val intent = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_config)))
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("byebyerkn.conf", text))
}

private fun readClipboard(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
}

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
