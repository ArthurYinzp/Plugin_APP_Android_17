package com.zpyin.tools.host

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zpyin.tools.R
import com.zpyin.tools.sdk.PluginContract

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostScreen(
    state: HostState,
    snackbar: SnackbarHostState,
    onOpen: (PluginInfo) -> Unit,
    onImport: () -> Unit,
    onRemove: (PluginInfo) -> Unit,
    onBackup: () -> Unit,
    onRestore: () -> Unit,
    onCrashSeen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val bar = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val grid = rememberLazyGridState()
    val fabExpanded by remember { derivedStateOf { grid.firstVisibleItemIndex == 0 } }
    var removingId by rememberSaveable { mutableStateOf<String?>(null) }
    val removing = removingId?.let { id -> state.plugins.firstOrNull { it.id == id } }
    var confirmRestore by rememberSaveable { mutableStateOf(false) }
    val startImport = { if (!state.busy) onImport() }

    Scaffold(
        modifier = Modifier.nestedScroll(bar.nestedScrollConnection),
        containerColor = colors.background,
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    BackupMenu(
                        enabled = state.loaded && !state.busy,
                        canBackup = state.plugins.any { it.compatibility != Compatibility.DAMAGED },
                        onBackup = onBackup,
                        onRestore = { confirmRestore = true },
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.background,
                    // Dark mode stays pure black when collapsed (OLED); light mode tints the bar.
                    scrolledContainerColor = if (isSystemInDarkTheme()) colors.background else colors.surfaceContainer,
                ),
                scrollBehavior = bar,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (state.plugins.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = startImport,
                    expanded = fabExpanded,
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary,
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    text = { Text(stringResource(R.string.import_plugin)) },
                )
            }
        },
    ) { insets ->
        // Content scrolls under the transparent navigation bar; only the last item keeps clear of it.
        val dir = LocalLayoutDirection.current
        Box(Modifier.fillMaxSize()) {
            when {
                !state.loaded -> Unit // the first read takes milliseconds: don't flash the empty state
                state.plugins.isEmpty() -> EmptyState(Modifier.padding(insets), startImport)
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 300.dp), // 1 column on phones, 2–3 on tablets
                    state = grid,
                    contentPadding = PaddingValues(
                        start = insets.calculateStartPadding(dir) + 20.dp,
                        end = insets.calculateEndPadding(dir) + 20.dp,
                        top = insets.calculateTopPadding() + 4.dp,
                        bottom = insets.calculateBottomPadding() + 104.dp, // room for the FAB
                    ),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item(key = "header", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                        val n = state.plugins.size
                        Text(
                            pluralStringResource(R.plurals.plugin_count, n, n),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
                        )
                    }
                    items(state.plugins, key = { it.id }, contentType = { "plugin" }) { p ->
                        PluginCard(p, Modifier.animateItem(), onOpen = { onOpen(p) }, onRemove = { removingId = p.id })
                    }
                }
            }
            if (state.busy) {
                LinearProgressIndicator(
                    Modifier.fillMaxWidth().padding(top = insets.calculateTopPadding()).align(Alignment.TopCenter),
                )
            }
        }
    }

    state.crash?.let { (label, trace) -> CrashDialog(label, trace, onCrashSeen) }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text(stringResource(R.string.restore_title)) },
            text = { Text(stringResource(R.string.restore_body)) },
            confirmButton = {
                TextButton(onClick = { confirmRestore = false; onRestore() }) { Text(stringResource(R.string.restore_choose)) }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    removing?.let { p ->
        AlertDialog(
            onDismissRequest = { removingId = null },
            title = { Text(stringResource(R.string.remove_title, p.label)) },
            text = { Text(stringResource(R.string.remove_body)) },
            confirmButton = {
                TextButton(onClick = { removingId = null; onRemove(p) }) {
                    Text(stringResource(R.string.remove), color = colors.error)
                }
            },
            dismissButton = { TextButton(onClick = { removingId = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun BackupMenu(enabled: Boolean, canBackup: Boolean, onBackup: () -> Unit, onRestore: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }, enabled = enabled) {
            Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.more))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.backup)) },
                enabled = canBackup,
                onClick = { menu = false; onBackup() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.restore)) },
                onClick = { menu = false; onRestore() },
            )
        }
    }
}

@Composable
private fun PluginCard(p: PluginInfo, modifier: Modifier, onOpen: () -> Unit, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var menu by remember { mutableStateOf(false) }
    Card(
        onClick = onOpen,
        modifier = modifier,
        enabled = p.compatible,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = colors.surfaceContainerLow,
            disabledContainerColor = colors.surfaceContainerLow,
        ),
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(Modifier.padding(start = 18.dp, top = 18.dp, bottom = 18.dp, end = 6.dp)) {
            PluginIcon(p)
            Column(Modifier.weight(1f).padding(start = 16.dp, top = 2.dp)) {
                Text(p.label, style = type.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(
                    when (p.compatibility) {
                        Compatibility.OK -> p.description
                        Compatibility.API ->
                            stringResource(R.string.needs_update, p.api, PluginContract.MIN_SUPPORTED_API, PluginContract.API_VERSION)
                        Compatibility.LIBRARIES -> stringResource(R.string.needs_rebuild)
                        Compatibility.DAMAGED -> stringResource(R.string.damaged)
                    },
                    style = type.bodyMedium,
                    color = if (p.compatible) colors.onSurfaceVariant else colors.error,
                    minLines = 2, // equal card heights across the grid
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (p.version.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "v${p.version}",
                        style = type.labelSmall,
                        color = colors.primary,
                        modifier = Modifier.background(colors.primaryContainer, CircleShape)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(
                        painterResource(R.drawable.ic_more),
                        contentDescription = stringResource(R.string.more),
                        tint = colors.onSurfaceVariant,
                    )
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.remove)) },
                        onClick = { menu = false; onRemove() },
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginIcon(p: PluginInfo) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val icon = p.icon
    if (icon != null) {
        Image(icon, contentDescription = null, modifier = Modifier.size(ICON_DP.dp).clip(shape))
    } else {
        Box(
            Modifier.size(ICON_DP.dp).background(Brush.linearGradient(listOf(colors.primary, colors.secondary)), shape),
            Alignment.Center,
        ) {
            Text(p.label.take(1).uppercase(), style = MaterialTheme.typography.titleLarge, color = Color.White)
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier, onImport: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Centred when it fits; scrolls on short windows (landscape phones, split screen, large fonts).
    Box(modifier.fillMaxSize(), Alignment.Center) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(200.dp).background(
                    Brush.radialGradient(listOf(colors.primary.copy(alpha = 0.22f), Color.Transparent)),
                ),
                Alignment.Center,
            ) {
                Image(
                    painterResource(R.drawable.ic_logo),
                    contentDescription = null,
                    modifier = Modifier.size(104.dp).clip(RoundedCornerShape(30.dp)),
                )
            }
            Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.empty),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 380.dp),
            )
            Spacer(Modifier.height(28.dp))
            Button(onClick = onImport, contentPadding = PaddingValues(start = 20.dp, end = 24.dp, top = 12.dp, bottom = 12.dp)) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.import_plugin))
            }
        }
    }
}

/** Shown once after a plugin crashed its process; the stack trace is selectable for copying. */
@Composable
private fun CrashDialog(label: String, trace: String, onDismiss: () -> Unit) {
    var details by rememberSaveable(label, trace) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.crash_title, label)) },
        text = {
            if (details) {
                SelectionContainer(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(trace, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            } else {
                Text(stringResource(R.string.crash_body))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
        dismissButton = if (details) null else {
            { TextButton(onClick = { details = true }) { Text(stringResource(R.string.crash_details)) } }
        },
    )
}
