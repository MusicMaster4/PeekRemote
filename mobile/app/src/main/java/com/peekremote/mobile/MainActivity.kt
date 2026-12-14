package com.peekremote.mobile

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.peekremote.mobile.data.HostStore
import com.peekremote.mobile.net.MonitorInfo
import com.peekremote.mobile.ui.live.LiveScreen
import com.peekremote.mobile.ui.onboarding.OnboardingScreen
import com.peekremote.mobile.ui.theme.PeekRemoteTheme
import com.peekremote.mobile.updater.AppUpdater
import com.peekremote.mobile.updater.UpdateInfo
import com.peekremote.mobile.updater.UpdateState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        val deepLinkUrl = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString
        val store = HostStore(applicationContext)

        setContent {
            PeekRemoteTheme {
                val scope = rememberCoroutineScope()
                var hosts by remember { mutableStateOf(store.listHosts()) }
                var activeHost by remember { mutableStateOf(store.activeHost()) }
                var prefs by remember { mutableStateOf(store.loadPrefs()) }
                var initialMonitors by remember { mutableStateOf<List<MonitorInfo>>(emptyList()) }
                var pendingLink by remember { mutableStateOf(deepLinkUrl) }
                var addingHost by remember { mutableStateOf(deepLinkUrl != null) }
                var updateState by remember { mutableStateOf<UpdateState>(UpdateState.Idle) }

                fun checkUpdates(silent: Boolean) {
                    if (updateState is UpdateState.Checking || updateState is UpdateState.Downloading) return
                    if (!silent) updateState = UpdateState.Checking
                    scope.launch {
                        try {
                            val found = AppUpdater.checkForUpdate()
                            updateState = when {
                                found != null -> UpdateState.Available(found)
                                silent -> UpdateState.Idle
                                else -> UpdateState.UpToDate
                            }
                        } catch (e: Exception) {
                            updateState = if (silent) UpdateState.Idle else UpdateState.Error(e.message ?: "Network error")
                        }
                    }
                }

                fun installUpdate(apk: File) {
                    try {
                        check(apk.isFile) { "Update file missing. Download it again." }
                        AppUpdater.installApk(this@MainActivity, apk)
                    } catch (e: RuntimeException) {
                        updateState = UpdateState.Error(e.message ?: "Could not open the Android installer.")
                    }
                }

                fun downloadUpdate(info: UpdateInfo) {
                    if (updateState is UpdateState.Downloading) return
                    updateState = UpdateState.Downloading(info, 0)
                    scope.launch {
                        try {
                            val apk = AppUpdater.downloadUpdate(applicationContext, info) { pct ->
                                updateState = UpdateState.Downloading(info, pct)
                            }
                            updateState = UpdateState.Ready(info, apk)
                            installUpdate(apk)
                        } catch (e: Exception) {
                            updateState = UpdateState.Error(e.message ?: "Download failed")
                        }
                    }
                }

                // Automatic channel-aware update check shortly after startup
                LaunchedEffect(Unit) {
                    if (prefs.autoCheckUpdates) {
                        delay(2500)
                        checkUpdates(silent = true)
                    }
                }

                val currentHost = activeHost
                if (currentHost == null || addingHost) {
                    OnboardingScreen(
                        canCancel = currentHost != null,
                        initialQrUrl = pendingLink,
                        onCancel = {
                            pendingLink = null
                            addingHost = false
                        },
                        onPaired = { saved, pairRes ->
                            pendingLink = null
                            store.saveHost(saved, makeActive = true)
                            hosts = store.listHosts()
                            activeHost = store.activeHost()
                            initialMonitors = pairRes.monitors
                            addingHost = false
                        },
                    )
                } else key(currentHost.id) {
                    LiveScreen(
                        host = currentHost,
                        allHosts = hosts,
                        initialMonitors = initialMonitors,
                        prefs = prefs,
                        updateState = updateState,
                        onPrefsChange = { next ->
                            prefs = next
                            store.savePrefs(next)
                        },
                        onSelectHost = { chosen ->
                            store.setActiveHost(chosen.id)
                            activeHost = chosen
                            initialMonitors = emptyList()
                        },
                        onRemoveHost = { target ->
                            if (target.id == currentHost.id) initialMonitors = emptyList()
                            store.removeHost(target.id)
                            hosts = store.listHosts()
                            activeHost = store.activeHost()
                        },
                        onAddComputer = { addingHost = true },
                        onAuthExpired = {
                            initialMonitors = emptyList()
                            store.removeHost(currentHost.id)
                            hosts = store.listHosts()
                            activeHost = store.activeHost()
                        },
                        onCheckUpdates = { checkUpdates(silent = false) },
                        onDownloadUpdate = {
                            val st = updateState
                            if (st is UpdateState.Available) downloadUpdate(st.info)
                        },
                        onInstallUpdate = {
                            val st = updateState
                            if (st is UpdateState.Ready) {
                                installUpdate(st.apkFile)
                            }
                        },
                    )
                }
            }
        }
    }
}
