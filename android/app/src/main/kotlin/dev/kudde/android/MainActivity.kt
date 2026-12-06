package dev.kudde.android

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.kudde.android.ui.agents.AgentsHome
import dev.kudde.android.ui.agents.AgentsRoute
import dev.kudde.android.ui.flows.MachineFlows
import dev.kudde.android.ui.flows.Screen
import dev.kudde.android.ui.flows.rememberMachineFlows
import dev.kudde.android.ui.hostkey.HostKeyChangedActions
import dev.kudde.android.ui.hostkey.HostKeyChangedScreen
import dev.kudde.android.ui.hostkey.TrustDialog
import dev.kudde.android.ui.hostkey.hostKeyChange
import dev.kudde.android.ui.machines.MachinesRoute
import dev.kudde.android.ui.pairing.AndroidCameraAccess
import dev.kudde.android.ui.pairing.UniffiPairingSearch
import dev.kudde.android.ui.phonekey.PhoneKeyRoute
import dev.kudde.android.ui.setup.LockNoticeRoute
import dev.kudde.android.ui.setup.PrefsSetupProgress
import dev.kudde.android.ui.setup.SetupRoute
import dev.kudde.android.ui.setup.TextFieldStateSecret
import dev.kudde.android.ui.setup.UniffiPasswordPorts
import dev.kudde.android.ui.setup.WelcomeRoute
import dev.kudde.android.ui.theme.KuddeTheme
import dev.kudde.android.ui.theme.followAppMode
import dev.kudde.android.ui.themepicker.ThemeRoute
import dev.kudde.android.ui.keys.KeysRoute
import org.unifiedpush.android.connector.UnifiedPush

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as KuddeApp
        followAppMode(app.theme)
        // Recents keeps no picture of a terminal, chat or diff: it would show
        // what was on screen after the 30-minute key window has closed (issue #22).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        // The UnifiedPush way to keep a registration current: ask again on each start; a
        // changed endpoint arrives in KuddePushService.
        if (app.pushStore.registration != null) UnifiedPush.register(this, KuddeApp.PUSH_INSTANCE)
        // Exported as the launcher, so it takes nothing from its intent: a tapped
        // alert's agent comes through AlertTapActivity and app.alertTap.
        setContent { KuddeTheme(app.contrast, app.theme) { Root(app) } }
    }
}

/**
 * Switches screens by [MachineFlows] state, starting on the Agents home; system
 * back closes a sheet or dialog first, then returns to Machines, then home.
 */
@Composable
private fun Root(app: KuddeApp) {
    val context = LocalContext.current
    val progress = remember { PrefsSetupProgress(context.getSharedPreferences(PrefsSetupProgress.FILE, Context.MODE_PRIVATE)) }
    val ports = remember { UniffiPasswordPorts(app.keyManager, ContextCompat.getMainExecutor(context)) }
    val field = remember { TextFieldStateSecret() }
    val secure = { context.getSystemService(KeyguardManager::class.java).isDeviceSecure }
    // Scanning the machine's code: the camera permission is asked only from step 1's button.
    val camera = remember(context) {
        AndroidCameraAccess(context as ComponentActivity, context.getSharedPreferences(AndroidCameraAccess.FILE, Context.MODE_PRIVATE))
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { camera.answered(it) }
    SideEffect { camera.launch = { askCamera.launch(it) } }
    val search = remember { UniffiPairingSearch(ContextCompat.getMainExecutor(context)) }
    // A recreated activity (a rotation) gets restored flows; the discarded ones stop their search.
    val flows = rememberMachineFlows(MachineFlows.saver(app.hubHost, progress, ports, field, camera, search, isDeviceSecure = secure)) {
        MachineFlows(app.hubHost, progress, ports, field, secure, camera, search)
    }
    val isForeground = { app.foreground.isForeground }
    val home = rememberSaveable(saver = AgentsHome.saver(app.hubHost, isForeground = isForeground)) { AgentsHome(app.hubHost, isForeground = isForeground) }
    // Back in the foreground with an agent's sheet open: a finish it shows is now seen.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { home.onForeground() }
    val snapshot by app.hubHost.snapshot.collectAsState()
    LaunchedEffect(snapshot) {
        flows.onSnapshot(snapshot)
        home.onSnapshot(snapshot)
    }
    // A tapped alert: its terminal, once the hub lists the agent.
    val alert by app.alertTap.collectAsState()
    LaunchedEffect(alert) {
        val key = alert ?: return@LaunchedEffect
        app.alertTap.value = null
        flows.openAgents()
        home.openWhenListed(key)
    }
    // A terminal the "New" sheet started: opened once the hub lists it.
    val started by app.newTerminal.opened.collectAsState()
    LaunchedEffect(started) {
        val key = started ?: return@LaunchedEffect
        app.newTerminal.openedTaken()
        flows.openAgents()
        home.openWhenStarted(key)
    }
    // The export/import notice answers the picker just closed; it does not follow the person to other screens.
    LaunchedEffect(flows.screen) { if (flows.screen != Screen.Machines) app.transfer.dismiss() }
    BackHandler(enabled = flows.screen != Screen.Welcome && (flows.screen != Screen.Agents || flows.trusting != null || flows.confirmingForget || flows.removing != null)) {
        flows.back()
    }
    Box {
        when (flows.screen) {
            // AgentsRoute's own BackHandler closes its sheet before this one leaves the app.
            Screen.Agents -> AgentsRoute(app, flows, home)
            Screen.Machines -> MachinesRoute(app, flows, onBack = { flows.back() })
            Screen.Theme -> ThemeRoute(app.theme, onBack = { flows.back() })
            Screen.Keys -> KeysRoute(app.keyBar, app.chatKeys, onBack = { flows.back() })
            Screen.Welcome -> WelcomeRoute(flows)
            Screen.LockNotice -> LockNoticeRoute(flows)
            Screen.Setup -> SetupRoute(app, flows)
            // onSnapshot returns to Machines once the machine no longer shows a changed key.
            Screen.HostKeyChanged -> hostKeyChange(snapshot, flows.machine)?.let { change ->
                HostKeyChangedScreen(
                    change,
                    flows.confirmingForget,
                    flows.error,
                    HostKeyChangedActions(
                        onBack = { flows.back() },
                        onForget = flows::askForget,
                        onConfirmForget = flows::forget,
                        onCancelForget = flows::cancelForget,
                    ),
                )
            }
            Screen.KeyCommand -> PhoneKeyRoute(app.keyManager, flows.machine, onBack = { flows.back() })
        }
        flows.trustPrompt(snapshot)?.let { prompt ->
            val compare = if (flows.keyDetail == dev.kudde.android.ui.setup.KeyChoice.PASSWORD) uniffi.kudde_mobile.hostKeyFingerprintCommand(prompt.algorithm) else null
            TrustDialog(prompt, flows.error, onTrust = flows::trust, onCancel = flows::cancelTrust, compareCommand = compare)
        }
    }
}
