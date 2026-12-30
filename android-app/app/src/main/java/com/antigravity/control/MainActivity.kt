package com.antigravity.control

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.antigravity.control.system.NotificationHelper
import com.antigravity.control.ui.ActiveRoute
import com.antigravity.control.ui.AntigravityControlRoot
import com.antigravity.control.ui.AppViewModel

class MainActivity : FragmentActivity() {

    private val viewModel: AppViewModel by viewModels()
    private val pendingRouteOverride = mutableStateOf<ActiveRoute?>(null)

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* handled gracefully */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(intent)

        setContent {
            AntigravityControlRoot(
                viewModel = viewModel,
                initialRouteOverride = pendingRouteOverride.value,
                onConsumedRouteOverride = { pendingRouteOverride.value = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppForegrounded()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return

        // 1. Notification tap -> jump straight to thread
        val notifThreadId = intent.getStringExtra(NotificationHelper.EXTRA_THREAD_ID)
        if (!notifThreadId.isNullOrBlank()) {
            viewModel.setActiveThread(notifThreadId)
            pendingRouteOverride.value = ActiveRoute.Thread(notifThreadId)
            return
        }

        // 2. Android Share Sheet or "Ask Antigravity" text highlight
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!shared.isNullOrBlank()) {
                    viewModel.setPrefilledPrompt(shared)
                    pendingRouteOverride.value = ActiveRoute.Home
                }
                return
            }
            Intent.ACTION_PROCESS_TEXT -> {
                val selected = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                if (!selected.isNullOrBlank()) {
                    viewModel.setPrefilledPrompt("Giải thích và hỗ trợ đoạn này:\n\n$selected")
                    pendingRouteOverride.value = ActiveRoute.Home
                }
                return
            }
        }

        // 3. OAuth redirect, Pairing deep link, Quick Settings Tile, Launcher shortcuts
        val data = intent.data ?: return
        when {
            data.scheme?.startsWith("com.googleusercontent.apps.") == true ||
                (data.scheme == "com.antigravity.control" && data.path == "/oauth2redirect") -> {
                viewModel.handleOAuthRedirect(data)
                pendingRouteOverride.value = ActiveRoute.Home
            }
            data.scheme == "com.antigravity.control" && data.host == "auth-complete" -> {
                if (data.getQueryParameter("status") == "ok") {
                    pendingRouteOverride.value = ActiveRoute.Home
                }
            }
            data.scheme == "antigravity-control" && data.host == "pair" -> {
                viewModel.handleQrOrDeepLink(data.toString(), this)
                pendingRouteOverride.value = ActiveRoute.Home
            }
            data.scheme == "antigravity" && data.host == "open" -> {
                val action = data.getQueryParameter("action")
                val prompt = data.getQueryParameter("prompt")
                if (!prompt.isNullOrBlank()) viewModel.setPrefilledPrompt(prompt)
                pendingRouteOverride.value = when (action) {
                    "scan_qr" -> ActiveRoute.QrScanner
                    "quota" -> ActiveRoute.Quota
                    else -> ActiveRoute.Home
                }
            }
        }
    }
}
