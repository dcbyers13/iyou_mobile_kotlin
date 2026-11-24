package me.iyou.mobile

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.iyou.mobile.core.domain.models.EnclaveThemeMode
import me.iyou.mobile.core.domain.models.PeerContact
import me.iyou.mobile.ui.screens.MainAppScreen
import me.iyou.mobile.ui.theme.IyouTheme
import me.iyou.mobile.ui.theme.LocalEnclaveColors

/**
 * MainActivity enforcing:
 * 1. WindowManager.LayoutParams.FLAG_SECURE to prevent task switcher / screen recording leakage.
 * 2. Deep-link intent interception (iyouauth://, iyouhome://, iyoupair://, iyoucontact://, iyoucard://, https://iyou.me/airlock/, https://chat.iyou.me/).
 * 3. Lifecycle zeroization on background transition (ON_STOP).
 */
class MainActivity : FragmentActivity() {

    private lateinit var appEnv: AppEnvironment

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Enforce Sovereign Privacy Invariant: prevent screen recording / recents previews
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        appEnv = AppEnvironment(application)
        appEnv.setActivity(this)
        appEnv.bootstrap()

        intent?.dataString?.let { uriStr ->
            appEnv.handleIncomingUri(uriStr)
        }

        setContent {
            val state by appEnv.state.collectAsState()
            val view = LocalView.current
            if (!view.isInEditMode) {
                SideEffect {
                    val insetsController = WindowCompat.getInsetsController(window, view)
                    val isLight = (state.themeMode == EnclaveThemeMode.AUDITOR_DAYLIGHT)
                    insetsController.isAppearanceLightStatusBars = isLight
                    insetsController.isAppearanceLightNavigationBars = isLight
                }
            }

            LaunchedEffect(state.accentColor, state.syncAppIconToTheme) {
                LauncherIconManager.updateLauncherIcon(
                    context = this@MainActivity,
                    accentColor = state.accentColor,
                    syncEnabled = state.syncAppIconToTheme
                )
            }

            IyouTheme(
                themeMode = state.themeMode,
                accentColor = state.accentColor
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = LocalEnclaveColors.current.canvas
                ) {
                    var contacts by remember { mutableStateOf<List<PeerContact>>(emptyList()) }
                    val scope = rememberCoroutineScope()

                    LaunchedEffect(state.status, state.statusMessage) {
                        contacts = appEnv.getContacts()
                    }

                    MainAppScreen(
                        state = state,
                        contacts = contacts,
                        onIntent = { intent -> appEnv.dispatch(intent) },
                        onScanScanned = { uri -> appEnv.handleIncomingUri(uri) },
                        onRevokeContact = { peerId ->
                            scope.launch {
                                appEnv.revokeContact(peerId)
                                contacts = appEnv.getContacts()
                            }
                        },
                        onSignCard = { trustTier, indices, recipient ->
                            runBlocking {
                                try {
                                    appEnv.signDisclosureCard(trustTier, indices, recipient)
                                } catch (_: Exception) {
                                    null
                                }
                            }
                        },
                        onExportBackup = { passphrase ->
                            runBlocking {
                                appEnv.exportVaultBackup(passphrase)
                            }
                        },
                        onImportBackup = { payload, passphrase ->
                            appEnv.importVaultBackup(payload, passphrase)
                        },
                        socialRecovery = appEnv.socialRecoveryActions
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let { uriStr ->
            appEnv.handleIncomingUri(uriStr)
        }
    }

    override fun onResume() {
        super.onResume()
        appEnv.setActivity(this)
    }

    override fun onPause() {
        super.onPause()
        appEnv.setActivity(null)
    }

    override fun onStop() {
        super.onStop()
        // Sovereign Security Invariant: Zeroize volatile root seed buffers on background
        appEnv.onStop()
    }
}
