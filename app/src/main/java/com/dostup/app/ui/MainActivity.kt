package com.dostup.app.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.LayoutDirection
import com.dostup.app.DostupApp
import com.dostup.app.R
import java.util.UUID
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private var connectRequested by mutableStateOf(false)
    private var userLeft = false
    private var awaitingExternalResult = false
    private var onHomeScreen = true

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Leaves the splash theme before anything is drawn.
        setTheme(R.style.Theme_Dostup)
        super.onCreate(savedInstanceState)
        // The app is dark-only, so the system bars always get light icons and no system scrim.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        // Not on a rotation: the request was already handled, and the user may have disconnected since.
        connectRequested = savedInstanceState == null && isConnectRequest(intent)
        val app = DostupApp.instance
        setContent {
            DostupTheme {
                DostupRoot(
                    app = app,
                    connectRequested = connectRequested,
                    onConnectHandled = { connectRequested = false },
                    onHomeVisibleChanged = { onHomeScreen = it },
                    onLaunchExternal = { awaitingExternalResult = true },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        userLeft = false
        awaitingExternalResult = false
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        userLeft = true
    }

    override fun onStop() {
        super.onStop()
        // On Android TV, close the UI Activity once the user leaves Home (e.g. pressing Home or
        // switching to a streaming app) to release the Compose tree & framebuffer while VPN runs.
        if (isTelevision(this) && userLeft && onHomeScreen && !awaitingExternalResult &&
            !isChangingConfigurations && !isFinishing
        ) {
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (isConnectRequest(intent)) connectRequested = true
    }

    companion object {
        private const val EXTRA_CONNECT = "connect"

        /**
         * Known only inside this process. The launcher activity has to be exported, so without
         * the token any app on the phone could start the VPN by passing the extra.
         */
        private val connectToken = UUID.randomUUID().toString()

        /** What the quick settings tile opens when VPN permission still has to be granted. */
        fun connectIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java).putExtra(EXTRA_CONNECT, connectToken)

        private fun isConnectRequest(intent: Intent) = intent.getStringExtra(EXTRA_CONNECT) == connectToken
    }
}

@Composable
private fun DostupRoot(
    app: DostupApp,
    connectRequested: Boolean,
    onConnectHandled: () -> Unit,
    onHomeVisibleChanged: (Boolean) -> Unit,
    onLaunchExternal: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var appsFromSettings by rememberSaveable { mutableStateOf(false) }
    var showUpdate by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(tab, showUpdate) {
        onHomeVisibleChanged(tab == 0 && !showUpdate)
    }

    fun navigateBack() {
        tab = if (tab == 1 && appsFromSettings) 2 else 0
    }

    // No bottom navigation bar on either phone or TV: Back returns cleanly to Settings or Home.
    BackHandler(enabled = tab != 0) { navigateBack() }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            app.vpn.connect()
        } else {
            app.hotspot.stop()
            Toast.makeText(context, resources.getString(R.string.toast_vpn_permission_needed), Toast.LENGTH_LONG).show()
        }
    }
    val proceedToConnect = {
        val intent = VpnService.prepare(context)
        if (intent == null) {
            app.vpn.connect()
        } else {
            onLaunchExternal()
            permission.launch(intent)
        }
    }
    // Asked once, before the first connection; the VPN works either way, only the status icon differs.
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { proceedToConnect() }
    val requestConnect = {
        val mustAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !app.store.askedNotifications &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (mustAsk) {
            app.store.askedNotifications = true
            onLaunchExternal()
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            proceedToConnect()
        }
    }

    val orientation by app.debugOrientation.collectAsState()
    LaunchedEffect(orientation) { orientation?.let { (context as? Activity)?.requestedOrientation = it } }
    LaunchedEffect(Unit) {
        app.updates.checkIfDue()
        app.catalog.refreshIfDue()
    }
    LaunchedEffect(connectRequested) {
        if (connectRequested) {
            onConnectHandled()
            requestConnect()
        }
    }

    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(Modifier.fillMaxSize().background(Palette.bgBase)) {
        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                // Depth order: Home (0) < Settings (2) < Split tunnelling (1 when opened from Settings, else > Home).
                fun depth(screen: Int) = when (screen) {
                    0 -> 0
                    2 -> 1
                    else -> if (appsFromSettings) 2 else 1
                }
                val forward = depth(targetState) >= depth(initialState)
                val dir = (if (forward) 1 else -1) * (if (rtl) -1 else 1)
                val enter = fadeIn(tween(210, delayMillis = 50, easing = FastOutSlowInEasing)) +
                    slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { (it * 0.06f * dir).roundToInt() }
                val exit = fadeOut(tween(110, easing = FastOutSlowInEasing)) +
                    slideOutHorizontally(tween(160, easing = FastOutSlowInEasing)) { (-it * 0.04f * dir).roundToInt() }
                enter togetherWith exit
            },
            label = "screenTransition",
        ) { currentTab ->
            when (currentTab) {
                0 -> HomeScreen(
                    app.vpn, app.store, app.updates, requestConnect,
                    openApps = { appsFromSettings = false; tab = 1 },
                    openSettings = { tab = 2 },
                    openUpdate = { showUpdate = true },
                )
                1 -> AppsScreen(app.vpn, app.store, onBack = ::navigateBack)
                else -> SettingsScreen(
                    app.vpn, app.store, app.updates, requestConnect,
                    openUpdate = { showUpdate = true },
                    openApps = { appsFromSettings = true; tab = 1 },
                    onBack = { tab = 0 },
                )
            }
        }
    }
    if (showUpdate) UpdateDialog(app.updates, fromSettings = tab == 2) { showUpdate = false }
}
