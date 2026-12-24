package com.zpyin.tools.plugin.colab

import android.content.ClipData
import android.content.res.Resources
import android.util.AtomicFile
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zpyin.tools.sdk.PluginHost
import com.zpyin.tools.sdk.ToolPlugin
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class ColabPlugin : ToolPlugin {
    @Composable
    override fun Content(host: PluginHost) {
        val state = remember(host) { ColabState(host) }
        LaunchedEffect(state) { state.load() }
        ColabScreen(state, host.pluginResources, host::close)
    }
}

internal class ColabState(private val host: PluginHost) {
    /** Most recently opened first; null until loaded, so nothing can be saved over an unread file. */
    var notebooks by mutableStateOf<List<Notebook>?>(null)
        private set
    val messages = SnackbarHostState()

    private val file = AtomicFile(File(host.storageDir, "notebooks.tsv"))
    private val writes = Mutex()

    suspend fun load() {
        if (notebooks != null) return
        notebooks = withContext(Dispatchers.IO) {
            try { decode(file.readFully().decodeToString()) } catch (_: IOException) { emptyList() }
        }.sortedByDescending { it.openedAt }
    }

    fun open(url: String) {
        if (!openTab(host.context, url)) say(R.string.no_browser)
    }

    fun open(notebook: Notebook) {
        open(notebook.url)
        put(notebook.copy(openedAt = System.currentTimeMillis()))
    }

    /** Adds [notebook], or replaces the entry with the same address. */
    fun put(notebook: Notebook) = change { list ->
        (list.filterNot { it.url == notebook.url } + notebook).sortedByDescending { it.openedAt }
    }

    fun remove(notebook: Notebook) {
        change { list -> list.filterNot { it.url == notebook.url } }
        val res = host.pluginResources
        host.scope.launch {
            messages.currentSnackbarData?.dismiss()
            val answer = messages.showSnackbar(res.getString(R.string.removed), res.getString(R.string.undo), duration = SnackbarDuration.Short)
            if (answer == SnackbarResult.ActionPerformed) put(notebook)
        }
    }

    private fun change(edit: (List<Notebook>) -> List<Notebook>) {
        notebooks = edit(notebooks ?: return)
        host.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                val saved = writes.withLock {
                    val latest = notebooks.orEmpty() // a later change may already be in; writing it twice is harmless
                    withContext(Dispatchers.IO) {
                        try {
                            val out = file.startWrite()
                            try {
                                out.write(encode(latest).encodeToByteArray())
                                file.finishWrite(out)
                            } catch (e: IOException) {
                                file.failWrite(out)
                                throw e
                            }
                            true
                        } catch (_: IOException) {
                            false
                        }
                    }
                }
                if (!saved) say(R.string.save_failed)
            }
        }
    }

    private fun say(text: Int) {
        val message = host.pluginResources.getString(text)
        host.scope.launch { messages.showSnackbar(message) }
    }
}

private class Action(val icon: ImageVector, val title: Int, val hint: Int, val url: String)

private val actions = listOf(
    Action(Icons.add, R.string.new_notebook, R.string.new_notebook_hint, Pages.NEW),
    Action(Icons.open, R.string.open_colab, R.string.open_colab_hint, Pages.HOME),
    Action(Icons.code, R.string.github, R.string.github_hint, Pages.GITHUB),
    Action(Icons.bolt, R.string.plans, R.string.plans_hint, Pages.PLANS),
)

@Composable
private fun ColabScreen(state: ColabState, res: Resources, onClose: () -> Unit) {
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Notebook?>(null) }

    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(res.getString(R.string.plugin_name), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    IconButton(onClick = onClose) { Icon(Icons.close, res.getString(R.string.close)) }
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    if (maxWidth >= 720.dp) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            Column(
                                Modifier.widthIn(max = 320.dp).fillMaxHeight().verticalScroll(rememberScrollState()).navigationBarsPadding(),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                actions.forEach { ActionCard(it, res, Modifier.fillMaxWidth()) { state.open(it.url) } }
                            }
                            NotebookList(state, res, Modifier.weight(1f), { adding = true }, { renaming = it })
                        }
                    } else {
                        NotebookList(state, res, Modifier.fillMaxSize().padding(horizontal = 16.dp), { adding = true }, { renaming = it }) {
                            actions.chunked(2).forEach { pair ->
                                Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    pair.forEach { ActionCard(it, res, Modifier.weight(1f)) { state.open(it.url) } }
                                }
                            }
                        }
                    }
                }
            }
            SnackbarHost(state.messages, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing))
        }
    }

    if (adding) {
        NotebookDialog(res, null, state.notebooks.orEmpty(), onDismiss = { adding = false }) { state.put(it); adding = false }
    }
    renaming?.let { notebook ->
        NotebookDialog(res, notebook, emptyList(), onDismiss = { renaming = null }) { state.put(it); renaming = null }
    }
}

@Composable
private fun NotebookList(
    state: ColabState,
    res: Resources,
    modifier: Modifier,
    onAdd: () -> Unit,
    onRename: (Notebook) -> Unit,
    header: (@Composable () -> Unit)? = null,
) {
    val list = state.notebooks
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = bottom + 16.dp)) {
        if (header != null) item("actions") { Column { header() } }
        item("title") {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(res.getString(R.string.saved), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onAdd, enabled = list != null) { Text(res.getString(R.string.add)) }
            }
        }
        if (list != null && list.isEmpty()) {
            item("empty") {
                Text(
                    res.getString(R.string.empty), Modifier.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(list.orEmpty(), key = { it.url }) { notebook ->
            NotebookRow(notebook, res, Modifier.animateItem(), { state.open(notebook) }, { onRename(notebook) }, { state.remove(notebook) })
        }
    }
}

@Composable
private fun ActionCard(action: Action, res: Resources, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick, modifier, shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerLow, border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(action.icon, null, Modifier.padding(bottom = 8.dp), tint = colors.primary)
            Text(res.getString(action.title), style = MaterialTheme.typography.titleMedium)
            Text(res.getString(action.hint), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun NotebookRow(notebook: Notebook, res: Resources, modifier: Modifier, onOpen: () -> Unit, onRename: () -> Unit, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    Surface(
        modifier.fillMaxWidth().padding(vertical = 4.dp), shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerLow, border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(Modifier.clickable(onClick = onOpen).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                Text(notebook.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(notebook.source, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.more, res.getString(R.string.more), tint = colors.onSurfaceVariant) }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem({ Text(res.getString(R.string.edit)) }, onClick = { menu = false; onRename() })
                    DropdownMenuItem({ Text(res.getString(R.string.copy)) }, onClick = {
                        menu = false
                        scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(notebook.title, notebook.url))) }
                    })
                    DropdownMenuItem({ Text(res.getString(R.string.remove)) }, onClick = { menu = false; onRemove() })
                }
            }
        }
    }
}

/** Adds a link, or renames [existing]. */
@Composable
private fun NotebookDialog(res: Resources, existing: Notebook?, saved: List<Notebook>, onDismiss: () -> Unit, onSave: (Notebook) -> Unit) {
    var link by remember { mutableStateOf(existing?.url.orEmpty()) }
    var name by remember { mutableStateOf(existing?.title.orEmpty()) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val url = remember(link) { existing?.url ?: colabUrl(link) }
    // Adding a saved link again without a name keeps the name it has.
    val suggestion = remember(url) { url?.let { u -> saved.firstOrNull { it.url == u }?.title?.ifBlank { null } ?: suggestedTitle(u) ?: Notebook(u, "", 0).source } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(res.getString(if (existing == null) R.string.add else R.string.edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (existing == null) {
                    val bad = link.isNotBlank() && url == null
                    OutlinedTextField(
                        link, { link = it }, Modifier.fillMaxWidth(), label = { Text(res.getString(R.string.link)) }, singleLine = true, isError = bad,
                        supportingText = if (bad) ({ Text(res.getString(R.string.bad_link)) }) else null,
                        trailingIcon = {
                            TextButton(onClick = {
                                scope.launch {
                                    val clip = clipboard.getClipEntry()?.clipData
                                    if (clip != null && clip.itemCount > 0) clip.getItemAt(0).text?.let { link = it.toString().trim() }
                                }
                            }) { Text(res.getString(R.string.paste)) }
                        },
                    )
                }
                OutlinedTextField(
                    name, { name = it }, Modifier.fillMaxWidth(), label = { Text(res.getString(R.string.name)) }, singleLine = true,
                    placeholder = suggestion?.let { { Text(it) } },
                )
            }
        },
        confirmButton = {
            TextButton(enabled = url != null, onClick = {
                onSave(Notebook(url!!, name.trim().ifEmpty { suggestion!! }, existing?.openedAt ?: System.currentTimeMillis()))
            }) { Text(res.getString(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(res.getString(R.string.cancel)) } },
    )
}
