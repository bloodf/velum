package dev.velum.app

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import dev.velum.app.di.AppContainer
import dev.velum.app.platform.ChatGptOAuthLauncher
import dev.velum.app.platform.IncomingShare
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val handoffStarted = AtomicBoolean(false)
    private val composeReady = AtomicBoolean(false)
    private val fatalUi = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        val app = application as VelumApplication
        // Keep splash until Compose actually hosts App / fatal — not merely until
        // the process-scoped container flag flips (that can dismiss splash onto an
        // empty Box if the handoff post has not replaced setContent yet) (#106).
        splash.setKeepOnScreenCondition { !composeReady.get() && !fatalUi.get() }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // A recreation (rotation, process restore) replays the original intent; only a fresh launch is a new share (#329).
        IncomingShare.offerOnCreate(this, intent, savedInstanceState)
        // Compose hierarchy immediately for AndroidComposeTestRule (#106).
        // When the process-scoped container is already ready (later instrumented
        // cells), seed App on the first frame — do not wait on a Main coroutine
        // that Compose idle polling can starve under R8 minifiedTest.
        val seeded =
            if (app.isContainerReady()) {
                runCatching { VelumApplication.container }.getOrNull()
            } else {
                null
            }
        if (seeded != null) {
            showApp(seeded)
        } else {
            setContent {
                Box(Modifier.fillMaxSize())
            }
            startContainerHandoff(app)
        }
    }

    private fun showApp(container: AppContainer) {
        composeReady.set(true)
        setContent { App(container) }
        Log.i(TAG, "Compose App set")
    }

    private fun showFatal(t: Throwable, text: String) {
        fatalUi.set(true)
        Log.e(TAG, "Fatal AppContainer init", t)
        setContent {
            Text(
                text = text,
                fontSize = 16.sp,
                modifier = Modifier.padding(48.dp),
            )
        }
    }

    /**
     * Await the process-scoped container off the main looper, then replace
     * setContent on Main. lifecycleScope + Dispatchers.Main can sit unresumed
     * under Compose UI Test idle polling on R8 minifiedTest; a Handler post +
     * full setContent replace avoids leaving an empty Box for waitForShell (#106).
     *
     * [CancellationException]: if the activity is already destroyed, ignore (do
     * not show fatal). If still alive, startup itself was cancelled — show fatal
     * so splash always ends (28fcef0 / #106). Never leave both ready and fatal
     * false while the activity is on screen.
     */
    private fun startContainerHandoff(app: VelumApplication) {
        if (!handoffStarted.compareAndSet(false, true)) return
        HANDOFF_EXECUTOR.execute {
            val result =
                try {
                    Result.success(runBlocking { app.awaitContainer() })
                } catch (ce: CancellationException) {
                    Log.w(TAG, "Container handoff cancelled", ce)
                    val fatalText = fatalStartText()
                    mainHandler.post {
                        when (dispositionForHandoffCancellation(isDestroyed)) {
                            HandoffCancelDisposition.Ignore -> Unit
                            HandoffCancelDisposition.ShowFatal -> showFatal(ce, fatalText)
                        }
                    }
                    return@execute
                } catch (t: Throwable) {
                    val err = app.containerInitError()
                    if (app.isContainerReady() && err == null) {
                        runCatching { VelumApplication.container }
                            .fold(
                                onSuccess = { Result.success(it) },
                                onFailure = { Result.failure(err ?: t) },
                            )
                    } else {
                        Result.failure(err ?: t)
                    }
                }
            val fatalText = if (result.isFailure) fatalStartText() else ""
            mainHandler.post {
                if (isDestroyed) return@post
                result.fold(
                    onSuccess = { showApp(it) },
                    onFailure = { showFatal(it, fatalText) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ChatGptOAuthLauncher.onAppResumed()
    }

    override fun onPause() {
        ChatGptOAuthLauncher.onAppPaused()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ChatGptOAuthLauncher.onAppResumed()
        IncomingShare.offerFromIntent(this, intent)
    }

    companion object {
        private const val TAG = "VelumMain"
        private val HANDOFF_EXECUTOR = Executors.newSingleThreadExecutor { r ->
            Thread(r, "velum-container-handoff").apply { isDaemon = true }
        }
    }
}
