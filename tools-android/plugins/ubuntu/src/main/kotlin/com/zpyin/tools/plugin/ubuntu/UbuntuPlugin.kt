package com.zpyin.tools.plugin.ubuntu

import android.content.ClipData
import android.content.res.Resources
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zpyin.tools.sdk.PluginHost
import com.zpyin.tools.sdk.ToolPlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class UbuntuPlugin : ToolPlugin {
    @Composable
    override fun Content(host: PluginHost) {
        val store = remember(host) { SettingsStore(host) }
        LaunchedEffect(store) { store.load() }
        val settings = store.value ?: return
        val dark = Machine.phase == Phase.RUNNING
        DisposableEffect(dark) {
            host.setDarkSystemBars(if (dark) true else null)
            onDispose { }
        }
        if (dark) RunningScreen(host, store, settings) else HomeScreen(host, store, settings)
    }
}

private val Bar = Color(0xFF14171F)

// ── Not running: setup, start, settings ─────────────────────────────────────

@Composable
private fun HomeScreen(host: PluginHost, store: SettingsStore, settings: Settings) {
    val res = host.pluginResources
    val files = remember(host) { Machine.files(host.storageDir) }
    var support by remember { mutableStateOf<Support?>(null) }
    var network by remember { mutableStateOf(true) }
    var checks by remember { mutableIntStateOf(0) }
    var installed by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(checks) {
        withContext(Dispatchers.IO) { Avf.support(host.context) to Avf.hasNetwork(host.context) }.let { (s, n) -> support = s; network = n }
    }
    LaunchedEffect(host) { host.whileResumed { checks++ } } // the permission may have been granted in the meantime
    LaunchedEffect(Machine.phase) { installed = withContext(Dispatchers.IO) { files.installed } }

    fun run(action: () -> Unit) {
        busy = false
        try { action() } catch (_: IllegalStateException) { busy = true }
    }
    fun withNotification(action: () -> Unit) = host.scope.launch {
        host.requestPermissions(android.Manifest.permission.POST_NOTIFICATIONS) // the task also runs without it
        run(action)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(20.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally,
        ) {
            Row(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Ubuntu", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                TextButton(host::close) { Text(res.getString(R.string.close)) }
            }
            Card {
                val phase = Machine.phase
                when {
                    phase == Phase.INSTALLING -> {
                        Text(Machine.step, style = MaterialTheme.typography.titleMedium)
                        LinearProgressIndicator({ Machine.progress.coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                        TextButton({ host.runningTask?.cancel() }) { Text(res.getString(R.string.cancel)) }
                    }
                    phase == Phase.STARTING || phase == Phase.STOPPING -> {
                        Text(res.getString(if (phase == Phase.STARTING) R.string.starting else R.string.stopping), style = MaterialTheme.typography.titleMedium)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (phase == Phase.STARTING) TextButton({ host.runningTask?.cancel() }) { Text(res.getString(R.string.cancel)) }
                    }
                    support == null || installed == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    support == Support.NO_FRAMEWORK -> Text(res.getString(R.string.no_framework))
                    support == Support.PROTECTED_ONLY -> Text(res.getString(R.string.protected_only))
                    support == Support.NO_PERMISSION -> Permission(host, res) { checks++ }
                    installed == false -> {
                        Text(res.getString(R.string.intro))
                        Hint(res.getString(R.string.install_hint))
                        Button({ withNotification { Machine.install(host, settings) } }) { Text(res.getString(R.string.install)) }
                    }
                    else -> {
                        Button({ withNotification { Machine.start(host, settings) } }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                            Text(res.getString(R.string.start), style = MaterialTheme.typography.titleMedium)
                        }
                        Hint(res.getString(R.string.start_hint))
                    }
                }
                if (!network && support == Support.READY) Hint(res.getString(R.string.no_network), MaterialTheme.colorScheme.error)
                val problem = if (busy) res.getString(R.string.busy) else Machine.problem
                if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error)
            }
            if (Machine.phase == Phase.STARTING || Machine.logLines > 0) Card { Log(res) }
            if (support == Support.READY && Machine.phase == Phase.OFF) {
                SettingsCards(host, store, settings, running = false)
                if (installed == true) EraseCard(res) {
                    scope.launch {
                        try { Machine.erase(files) } catch (e: CancellationException) { throw e } catch (e: Exception) { Machine.problem = Machine.describe(e) }
                        installed = files.installed
                    }
                }
            }
        }
    }
}

@Composable
private fun Permission(host: PluginHost, res: Resources, onCheck: () -> Unit) {
    val commands = Avf.PERMISSIONS.map { "adb shell pm grant ${host.context.packageName} $it" }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Text(res.getString(R.string.permission_title), style = MaterialTheme.typography.titleMedium)
    Text(res.getString(R.string.permission_text))
    SelectionContainer {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(TermBackground).padding(12.dp), Arrangement.spacedBy(8.dp),
        ) { commands.forEach { Text(it, color = Color(0xFFE6E8EE), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton({ scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("adb", commands.joinToString("\n")))) } }) {
            Text(res.getString(R.string.copy_commands))
        }
        TextButton(onCheck) { Text(res.getString(R.string.check_again)) }
    }
}

@Composable
private fun Log(res: Resources) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(res.getString(R.string.log), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton({ scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Ubuntu", Machine.logText()))) } }) { Text(res.getString(R.string.log_copy)) }
    }
    val text = remember(Machine.logLines) { Machine.logText().lines().takeLast(14).joinToString("\n") }
    Text(
        text.ifEmpty { res.getString(R.string.log_empty) },
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(TermBackground).padding(12.dp).horizontalScroll(rememberScrollState()),
        color = Color(0xFFB8BECB), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, softWrap = false,
    )
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) = Surface(
    Modifier.widthIn(max = 720.dp).fillMaxWidth(), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainer,
) { Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp), content = content) }

@Composable
private fun Hint(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Text(text, color = color, style = MaterialTheme.typography.bodyMedium)

// ── Settings ────────────────────────────────────────────────────────────────

@Composable
private fun SettingsCards(host: PluginHost, store: SettingsStore, settings: Settings, running: Boolean) {
    val res = host.pluginResources
    val total = remember { totalMemoryGb(host.context) }
    Card {
        Choice(res.getString(R.string.memory), "${settings.memoryGb} GB", settings.memoryGb, 1..(total * 2 / 3).coerceAtLeast(2)) { v -> store.change { it.copy(memoryGb = v) } }
        Hint(res.getString(R.string.memory_hint, total))
        // Steps of 8 GB. The disk file never shrinks, so a smaller value would have no effect.
        Choice(res.getString(R.string.disk), "${settings.diskGb} GB", settings.diskGb / 8, 1..32) { v -> store.change { it.copy(diskGb = maxOf(it.diskGb, v * 8)) } }
        Hint(res.getString(R.string.disk_hint))
        Toggle(res.getString(R.string.cpus), res.getString(R.string.cpus_hint), settings.allCpus) { v -> store.change { it.copy(allCpus = v) } }
        if (running) Hint(res.getString(R.string.next_start))
    }
    Card {
        Ports(res, settings.ports) { ports ->
            store.change { it.copy(ports = ports) }
            if (running) Machine.applyPorts(ports) else null
        }
    }
    Card {
        Choice(res.getString(R.string.scale), "${settings.desktopScale} %", settings.desktopScale / 5, 6..20) { v -> store.change { it.copy(desktopScale = v * 5) } }
        Hint(res.getString(R.string.scale_hint))
        Toggle(res.getString(R.string.trackpad), res.getString(R.string.trackpad_hint), settings.trackpad) { v -> store.change { it.copy(trackpad = v) } }
        Hint(res.getString(R.string.gestures))
    }
}

@Composable
private fun Choice(title: String, value: String, current: Int, range: IntRange, onChange: (Int) -> Unit) {
    Column {
        Row { Text(title, Modifier.weight(1f)); Text(value, color = MaterialTheme.colorScheme.primary) }
        Slider(
            current.coerceIn(range).toFloat(), { v -> Math.round(v).let { if (it != current) onChange(it) } },
            valueRange = range.first.toFloat()..range.last.toFloat(), steps = (range.last - range.first - 1).coerceAtLeast(0),
        )
    }
}

@Composable
private fun Toggle(title: String, hint: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title); Hint(hint) }
        Switch(on, onChange)
    }
}

@Composable
private fun Ports(res: Resources, ports: List<Int>, onApply: (List<Int>) -> String?) {
    var text by remember { mutableStateOf(ports.joinToString(", ")) }
    var error by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        OutlinedTextField(text, { text = it; error = null }, Modifier.weight(1f), label = { Text(res.getString(R.string.ports)) }, singleLine = true, isError = error != null)
        FilledTonalButton({
            val parsed = parsePorts(text)
            error = if (parsed == null) res.getString(R.string.ports_bad) else onApply(parsed)
        }) { Text(res.getString(R.string.apply)) }
    }
    error?.let { Hint(it, MaterialTheme.colorScheme.error) }
    Hint(res.getString(R.string.ports_hint))
}

@Composable
private fun EraseCard(res: Resources, onErase: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    Card {
        Hint(res.getString(R.string.backup_note))
        TextButton({ asking = true }) { Text(res.getString(R.string.erase), color = MaterialTheme.colorScheme.error) }
    }
    if (asking) Question(res, R.string.erase_question, R.string.erase_text, R.string.erase, { asking = false }) { asking = false; onErase() }
}

@Composable
private fun Question(res: Resources, title: Int, text: Int, action: Int, onDismiss: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(res.getString(title)) },
    text = { Text(res.getString(text)) },
    confirmButton = { TextButton(onYes) { Text(res.getString(action), color = MaterialTheme.colorScheme.error) } },
    dismissButton = { TextButton(onDismiss) { Text(res.getString(R.string.cancel)) } },
)

// ── Running ─────────────────────────────────────────────────────────────────

private enum class Tab { TERMINAL, DESKTOP, FILES, SETTINGS }

@Composable
private fun RunningScreen(host: PluginHost, store: SettingsStore, settings: Settings) {
    val res = host.pluginResources
    var tab by remember { mutableStateOf(Tab.TERMINAL) }
    var current by remember { mutableStateOf<Session?>(null) }
    var asking by remember { mutableStateOf(false) }
    val session = current?.takeIf { it in Machine.sessions } ?: Machine.sessions.firstOrNull()
    // The end of the desktop installation is only visible in the guest, so look again when switching tabs.
    LaunchedEffect(tab) { Machine.refreshInfo() }

    Column(Modifier.fillMaxSize().background(Bar).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Machine.sessions.forEachIndexed { i, s ->
                    BarChip("${res.getString(R.string.terminal)} ${i + 1}", tab == Tab.TERMINAL && s == session) { tab = Tab.TERMINAL; current = s }
                }
                BarChip("+", false) { current = Machine.newSession(); tab = Tab.TERMINAL }
                BarChip(res.getString(R.string.desktop), tab == Tab.DESKTOP) { tab = Tab.DESKTOP }
                BarChip(res.getString(R.string.files), tab == Tab.FILES) { tab = Tab.FILES }
                BarChip(res.getString(R.string.settings), tab == Tab.SETTINGS) { tab = Tab.SETTINGS }
            }
            if (tab == Tab.TERMINAL && session != null) TextButton({ Machine.close(session) }) { Text(res.getString(R.string.close_terminal), color = Color(0xFFD5D9E2)) }
            if (tab == Tab.DESKTOP && Machine.info?.desktop == true) CopyFromDesktop(res)
            TextButton({ asking = true }) { Text(res.getString(R.string.stop), color = Color(0xFFFF9DA0)) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                Tab.TERMINAL -> if (session == null) Box(Modifier.fillMaxSize().background(TermBackground), Alignment.Center) {
                    Button({ current = Machine.newSession() }) { Text(res.getString(R.string.new_terminal)) }
                } else TerminalScreen(session, settings.fontSp, res::getString) { size -> store.change { it.copy(fontSp = size) } }
                Tab.DESKTOP -> DesktopScreen(settings, res::getString) {
                    current = Machine.newSession(installDesktop = true)
                    tab = Tab.TERMINAL
                }
                Tab.FILES -> FilesScreen(host, res)
                Tab.SETTINGS -> Page {
                    Card {
                        Machine.info?.let { info ->
                            Text(res.getString(R.string.about, info.release, info.kernel))
                            info.address?.let { Hint(res.getString(R.string.address, it)) }
                            Hint(res.getString(R.string.disk_free, Formatter.formatFileSize(host.context, info.diskFree), Formatter.formatFileSize(host.context, info.diskTotal)))
                        }
                        Machine.problem?.let { Hint(it, MaterialTheme.colorScheme.error) }
                    }
                    SettingsCards(host, store, settings, running = true)
                    Card { Log(res) }
                }
            }
        }
    }
    if (asking) Question(res, R.string.stop_question, R.string.stop_text, R.string.stop, { asking = false }) { asking = false; host.runningTask?.cancel() }
}

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) = Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally, content)
}

@Composable
private fun BarChip(label: String, selected: Boolean, onClick: () -> Unit) = Box(
    Modifier.padding(vertical = 6.dp).clip(RoundedCornerShape(10.dp)).background(if (selected) Color(0xFF343A4B) else Color.Transparent)
        .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
) { Text(label, color = if (selected) Color.White else Color(0xFFA9B0BF), style = MaterialTheme.typography.labelLarge) }

@Composable
private fun CopyFromDesktop(res: Resources) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var done by remember { mutableStateOf(false) }
    TextButton({ scope.launch { done = copyFromDesktop(clipboard); kotlinx.coroutines.delay(1500); done = false } }) {
        Text(res.getString(if (done) R.string.copied else R.string.copy_from_desktop), color = Color(0xFFD5D9E2))
    }
}

// ── Files ───────────────────────────────────────────────────────────────────

private class GuestFile(val name: String, val size: Long)

@Composable
private fun FilesScreen(host: PluginHost, res: Resources) {
    val resolver = host.context.contentResolver
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<GuestFile>?>(null) }
    var message by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        withContext(Dispatchers.IO) {
            runCatching {
                Machine.open().use { it.request("list") }.getJSONArray("files").let { a ->
                    List(a.length()) { i -> a.getJSONObject(i).let { GuestFile(it.getString("name"), it.getLong("size")) } }
                }
            }
        }.onSuccess { list = it }.onFailure { message = Machine.describe(it) }
    }
    fun transfer(names: List<String>, action: (Int) -> Unit) = scope.launch {
        working = true
        try {
            names.forEachIndexed { i, name ->
                message = res.getString(R.string.transferring, name)
                withContext(Dispatchers.IO) { action(i) }
                message = res.getString(R.string.transferred, name)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = res.getString(R.string.transfer_failed, Machine.describe(e))
        } finally {
            working = false
        }
        refresh()
    }
    fun nameOf(uri: Uri): String = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "file"

    val send = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val names = withContext(Dispatchers.IO) { uris.map(::nameOf) }
            transfer(names) { i ->
                checkNotNull(resolver.openInputStream(uris[i])) { "Can't read the file" }.use { input -> Machine.open().use { it.sendFile(names[i], input) } }
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val name = saving
        if (uri != null && name != null) transfer(listOf(name)) {
            checkNotNull(resolver.openOutputStream(uri, "wt")) { "Can't write the file" }.use { out -> Machine.open().use { it.receiveFile(name, out) } }
        }
    }
    LaunchedEffect(Unit) { refresh() }

    Page {
        Card {
            Text(res.getString(R.string.files_hint))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ send.launch(arrayOf("*/*")) }, enabled = !working) { Text(res.getString(R.string.send_files)) }
                TextButton({ scope.launch { refresh() } }) { Text(res.getString(R.string.refresh)) }
            }
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message.isNotEmpty()) Hint(message)
        }
        val files = list
        if (files != null) Card {
            if (files.isEmpty()) Hint(res.getString(R.string.no_files))
            files.forEach { file ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(file.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Hint(Formatter.formatFileSize(host.context, file.size))
                    }
                    TextButton({ saving = file.name; save.launch(file.name) }, enabled = !working) { Text(res.getString(R.string.save_file)) }
                }
            }
        }
    }
}
