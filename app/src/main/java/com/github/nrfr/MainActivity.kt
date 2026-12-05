package com.github.nrfr

import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.github.nrfr.manager.ActiveBackend
import com.github.nrfr.manager.PrivilegeBackend
import com.github.nrfr.manager.ShizukuState
import com.github.nrfr.ui.screens.AboutScreen
import com.github.nrfr.ui.screens.MainScreen
import com.github.nrfr.ui.screens.ShizukuNotReadyScreen
import com.github.nrfr.ui.theme.NrfrTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private var activeBackend by mutableStateOf(ActiveBackend.NONE)
    private var shizukuState by mutableStateOf(ShizukuState.NOT_INSTALLED)
    private var hasSuBinary by mutableStateOf(false)
    private var isProbingRoot by mutableStateOf(false)
    private var showAbout by mutableStateOf(false)

    private val requestPermissionResultListener =
        Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            if (granted) {
                PrivilegeBackend.setPreferRoot(this, false)
            } else {
                Toast.makeText(this, R.string.shizuku_permission_toast, Toast.LENGTH_LONG).show()
            }
            refreshBackendStatus(autoRequestPermission = false)
        }
    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshBackendStatus(autoRequestPermission = false)
    }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        refreshBackendStatus(autoRequestPermission = false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        HiddenApiBypass.addHiddenApiExemptions("L")
        HiddenApiBypass.addHiddenApiExemptions("I")

        hasSuBinary = PrivilegeBackend.hasSuBinary()
        refreshBackendStatus(autoRequestPermission = true)

        Shizuku.addRequestPermissionResultListener(requestPermissionResultListener)
        Shizuku.addBinderReceivedListener(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)

        setContent {
            NrfrTheme {
                BackHandler(enabled = showAbout) {
                    showAbout = false
                }
                when {
                    showAbout -> AboutScreen(onBack = { showAbout = false })
                    activeBackend != ActiveBackend.NONE -> MainScreen(
                        activeBackend = activeBackend,
                        canSwitchBackend = (activeBackend == ActiveBackend.SHIZUKU && hasSuBinary) ||
                            (activeBackend == ActiveBackend.ROOT && shizukuState == ShizukuState.READY),
                        onSwitchBackend = { toggleBackend() },
                        onShowAbout = { showAbout = true }
                    )
                    else -> ShizukuNotReadyScreen(
                        shizukuState = shizukuState,
                        hasSuBinary = hasSuBinary,
                        isProbingRoot = isProbingRoot,
                        onRequestShizukuPermission = {
                            if (Shizuku.getBinder() != null) {
                                Shizuku.requestPermission(0)
                            } else {
                                refreshBackendStatus(autoRequestPermission = false)
                            }
                        },
                        onRecheck = { refreshBackendStatus(autoRequestPermission = true) },
                        onUseRoot = { enableRootBackend() }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshBackendStatus(autoRequestPermission = false)
    }

    private fun refreshBackendStatus(autoRequestPermission: Boolean) {
        val state = PrivilegeBackend.getShizukuState(this)
        shizukuState = state

        if (autoRequestPermission && state == ShizukuState.PERMISSION_DENIED) {
            runCatching { Shizuku.requestPermission(0) }
        }

        val preferRoot = PrivilegeBackend.isPreferRoot(this)
        if (state == ShizukuState.READY && !preferRoot) {
            activeBackend = ActiveBackend.SHIZUKU
            return
        }

        if (preferRoot && hasSuBinary) {
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) { PrivilegeBackend.probeRootAccess() }
                activeBackend = when {
                    ok -> ActiveBackend.ROOT
                    PrivilegeBackend.getShizukuState(this@MainActivity) == ShizukuState.READY -> ActiveBackend.SHIZUKU
                    else -> ActiveBackend.NONE
                }
            }
            return
        }

        activeBackend = if (state == ShizukuState.READY) ActiveBackend.SHIZUKU else ActiveBackend.NONE
    }

    private fun enableRootBackend() {
        if (isProbingRoot) return
        isProbingRoot = true
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { PrivilegeBackend.probeRootAccess(forceRefresh = true) }
            isProbingRoot = false
            if (ok) {
                PrivilegeBackend.setPreferRoot(this@MainActivity, true)
                activeBackend = ActiveBackend.ROOT
            } else {
                Toast.makeText(this@MainActivity, R.string.root_permission_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun toggleBackend() {
        if (activeBackend == ActiveBackend.SHIZUKU) {
            enableRootBackend()
        } else if (activeBackend == ActiveBackend.ROOT) {
            PrivilegeBackend.setPreferRoot(this, false)
            refreshBackendStatus(autoRequestPermission = true)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        Shizuku.removeRequestPermissionResultListener(requestPermissionResultListener)
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
    }
}
