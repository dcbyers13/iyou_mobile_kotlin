package me.iyou.mobile

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import me.iyou.mobile.ui.screens.MainAppScreen
import me.iyou.mobile.ui.theme.CanvasDark
import me.iyou.mobile.ui.theme.IyouTheme

/**
 * MainActivity enforcing:
 * 1. WindowManager.LayoutParams.FLAG_SECURE to prevent task switcher / screen recording leakage.
 * 2. Deep-link intent interception (iyouauth://, iyouhome://, iyoupair://, https://iyou.me/airlock/).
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
            IyouTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = CanvasDark
                ) {
                    val state by appEnv.state.collectAsState()
                    MainAppScreen(
                        state = state,
                        onIntent = { intent -> appEnv.dispatch(intent) },
                        onScanScanned = { uri -> appEnv.handleIncomingUri(uri) }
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
