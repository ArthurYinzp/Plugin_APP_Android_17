package com.zpyin.tools.host

import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zpyin.tools.sdk.ToolsTheme
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private val vm: HostViewModel by viewModels()
    private var lastOpen = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        enableStrictModeIfDebuggable(this)
        enableTransparentEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ToolsTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                val snackbar = remember { SnackbarHostState() }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    uri?.let(vm::import)
                }
                val backupTarget = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                    uri?.let(vm::backup)
                }
                val backupSource = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    uri?.let(vm::restore)
                }
                LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
                HostScreen(
                    state = state,
                    snackbar = snackbar,
                    onOpen = ::open,
                    onImport = { picker.launch(arrayOf("*/*")) },
                    onRemove = vm::remove,
                    onBackup = { backupTarget.launch("Tools-backup-${LocalDate.now()}.zip") },
                    onRestore = { backupSource.launch(arrayOf("*/*")) },
                    onCrashSeen = vm::crashSeen,
                )
            }
        }
    }

    /**
     * Ignores a second tap while the first plugin screen is still starting, and any tap during an import,
     * backup or restore: a plugin must not write while its files are being copied or replaced.
     */
    private fun open(p: PluginInfo) {
        if (vm.state.value.busy) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastOpen < 600) return
        lastOpen = now
        startActivity(PluginActivity.intent(this, p.id))
    }

    /** The only refresh point: re-read the list (a few small files) on resume. Zero background cost. */
    override fun onResume() {
        super.onResume()
        vm.refresh()
    }
}
