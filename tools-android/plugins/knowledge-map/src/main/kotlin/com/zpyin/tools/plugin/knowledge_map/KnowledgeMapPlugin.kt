package com.zpyin.tools.plugin.knowledge_map

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.zpyin.tools.sdk.PluginHost
import com.zpyin.tools.sdk.ToolPlugin
import com.zpyin.tools.sdk.ToolsTheme

class KnowledgeMapPlugin : ToolPlugin {
    @Composable
    override fun Content(host: PluginHost) {
        val app = remember(host) { AppState(host.storageDir, host.scope) }
        val pages = remember(host) {
            fun raw(id: Int) = host.pluginResources.openRawResource(id).use { it.readBytes().decodeToString() }
            Pages(app.content.root, raw(R.raw.lesson_css), raw(R.raw.lesson_js), raw(R.raw.mathjax_js))
        }
        LaunchedEffect(app) { app.load() }
        DisposableEffect(host, app.look) {
            host.setDarkSystemBars(app.look.dark)
            onDispose { host.setDarkSystemBars(null) }
        }
        KnowledgeMapUi(app, pages, host::close)
    }
}

/** Everything inside sees the chosen look as if it were the system's. */
@Composable
internal fun KnowledgeMapUi(app: AppState, pages: Pages, onClose: () -> Unit) {
    val system = LocalConfiguration.current
    val chosen = remember(system, app.look) {
        val dark = app.look.dark ?: return@remember system
        Configuration(system).apply {
            uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }
    }
    CompositionLocalProvider(LocalConfiguration provides chosen) { ToolsTheme { Screens(app, pages, onClose) } }
}

@Composable
private fun Screens(app: AppState, pages: Pages, onClose: () -> Unit) {
    val messages = remember { SnackbarHostState() }
    val saved = rememberSaveableStateHolder()
    LaunchedEffect(app.message) {
        val note = app.message ?: return@LaunchedEffect
        val answer = messages.showSnackbar(note.text, note.undo?.let { app.tr("Undo", "撤销") }, duration = SnackbarDuration.Short)
        if (answer == SnackbarResult.ActionPerformed) note.undo?.invoke()
        if (app.message === note) app.message = null
    }
    val resolver = LocalContext.current.contentResolver
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) app.import(resolver, uri) }
    val import = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }

    BackHandler(app.canGoBack) { app.back() }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            val atlas = app.atlas
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                val screen = app.screen
                // Lists and the search keep their place while another screen is open. Lessons share one page view.
                if (atlas != null) saved.SaveableStateProvider(if (screen is Screen.Lesson) "Lesson" else screen.toString()) { Column { when (screen) {
                    Screen.Home -> Home(app, atlas, import, onClose)
                    Screen.Search -> Search(app, atlas)
                    is Screen.InCourse -> atlas.course(screen.code)?.let { CourseScreen(app, it) }
                    is Screen.Lesson -> atlas.topic(screen.key)?.let { LessonScreen(app, atlas, pages, it) }
                    is Screen.Animation -> {
                        Bar(app, app.tr("Animation", "动画")) { Display(app) }
                        PageView(app, pages, screen.path, isSystemInDarkTheme(), Modifier.fillMaxSize().navigationBarsPadding()) { _, _ -> }
                    }
                } } } else {
                    Row(Modifier.fillMaxWidth().padding(8.dp), Arrangement.End, Alignment.CenterVertically) { Display(app); Act(Icons.close, app.tr("Close", "关闭"), onClose) }
                    if (app.loaded) Empty(app, import)
                }
            }
            SnackbarHost(messages, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = 64.dp))
        }
    }
}

// ── Shared pieces ───────────────────────────────────────────────────────────

@Composable
private fun Act(icon: ImageVector, label: String, onClick: () -> Unit) = IconButton(onClick) { Icon(icon, label) }

/**
 * Language and light / dark, on every screen like on the web page: one button on a phone, the three languages
 * side by side where there is room.
 */
@Composable
private fun Display(app: AppState) {
    val wide = LocalConfiguration.current.screenWidthDp >= 840
    if (wide) SingleChoiceSegmentedButtonRow {
        Lang.entries.forEachIndexed { i, l ->
            SegmentedButton(l == app.lang, { app.choose(l) }, SegmentedButtonDefaults.itemShape(i, Lang.entries.size), icon = {}) { Text(l.short) }
        }
    }
    Box {
        var menu by remember { mutableStateOf(false) }
        if (wide) Act(Icons.look, app.tr("Light or dark", "明暗"), { menu = true })
        else OutlinedButton({ menu = true }, contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.widthIn(min = 48.dp).padding(horizontal = 2.dp)) {
            Text(app.lang.short, maxLines = 1, softWrap = false)
        }
        DropdownMenu(menu, { menu = false }) {
            @Composable
            fun Choice(label: String, on: Boolean, choose: () -> Unit) =
                DropdownMenuItem({ Text(label) }, { menu = false; choose() }, trailingIcon = { if (on) Icon(Icons.check, app.tr("Chosen", "已选")) })
            if (!wide) {
                Lang.entries.forEach { l -> Choice(l.label, l == app.lang) { app.choose(l) } }
                HorizontalDivider()
            }
            Choice(app.tr("Follow the system", "明暗跟随系统"), app.look == Look.SYSTEM) { app.choose(Look.SYSTEM) }
            Choice(app.tr("Light", "浅色"), app.look == Look.LIGHT) { app.choose(Look.LIGHT) }
            Choice(app.tr("Dark", "深色"), app.look == Look.DARK) { app.choose(Look.DARK) }
        }
    }
}

/** What the atlas says about a page and the exam. */
private fun levelText(app: AppState, level: Int): String = when (level) {
    3 -> app.tr("★ Examined: past paper or sample question", "★ 真题或样题考过")
    2 -> app.tr("☆ Named by the lecturers or the revision outline", "☆ 老师或复习提纲点名")
    1 -> app.tr("Background: unlikely as its own question", "打底用，推断不单独出题")
    else -> app.tr("Not in the written exam", "笔试不考")
}

/** Whether every word of the search is somewhere in the page's course, number, titles or keywords. */
private fun Topic.matches(words: List<String>): Boolean {
    val text = "$course $no ${title(title.en)} ${title(title.zh)} $keywords".lowercase()
    return words.all { it in text }
}

private fun words(query: String) = query.lowercase().split(' ').filter { it.isNotEmpty() }

@Composable
private fun Bar(app: AppState, text: String, small: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Act(Icons.back, app.tr("Back", "返回"), app::back)
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            if (!small.isNullOrEmpty()) Text(small, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(title(text), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

@Composable
private fun CardBox(onClick: (() -> Unit)?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, MaterialTheme.shapes.medium, colors.surfaceContainerLow, border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column((if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(16.dp), content = content)
    }
}

/** One page in a list: number, title and what the user has done with it. */
@Composable
private fun TopicRow(app: AppState, topic: Topic, modifier: Modifier = Modifier, selected: Boolean = false, course: String? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(if (selected) colors.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(topic.no, Modifier.width(36.dp), style = MaterialTheme.typography.labelLarge, color = colors.primary, maxLines = 1)
        Column(Modifier.weight(1f)) {
            Text(title(app.main(topic.title)), style = MaterialTheme.typography.bodyLarge)
            val under = listOfNotNull(course, app.second(topic.title)).joinToString(" · ")
            if (under.isNotEmpty()) Text(title(under), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if ((topic.level ?: 0) >= 2) Text(if (topic.level == 3) "★" else "☆", color = STAR)
        when (app.marks[topic.key]) {
            Mark.GAP -> Icon(Icons.flag, app.tr("Gap", "有漏洞"), Modifier.size(18.dp), GAP)
            Mark.KNOWN -> Icon(Icons.check, app.tr("Known", "已掌握"), Modifier.size(18.dp), KNOWN)
            null -> if (topic.key in app.opened) Box(Modifier.padding(horizontal = 6.dp).size(6.dp).background(colors.primary, CircleShape)) else Spacer(Modifier.width(18.dp))
        }
    }
}

@Composable
private fun bottomSpace() = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp

// ── Home ────────────────────────────────────────────────────────────────────

@Composable
private fun Empty(app: AppState, onImport: () -> Unit) {
    Column(
        Modifier.fillMaxSize().navigationBarsPadding().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("知识地图 · Knowledge Map", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(
            app.tr("Import your Knowledge Map folder as a zip. It stays in this app and works offline.", "把 Knowledge Map 文件夹压缩成 zip，再从这里导入。内容只保存在本机，离线可用。"),
            Modifier.widthIn(max = 420.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        if (app.importing) LinearProgressIndicator(Modifier.widthIn(max = 240.dp))
        else Button(onImport) { Text(app.tr("Import zip", "导入 zip")) }
    }
}

@Composable
private fun Home(app: AppState, atlas: Atlas, onImport: () -> Unit, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(app.tr("Knowledge Map", "知识地图"), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Display(app)
        Box {
            var menu by remember { mutableStateOf(false) }
            Act(Icons.more, app.tr("More", "更多")) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text(app.tr("Import a newer zip", "导入新版 zip")) }, { menu = false; onImport() }, enabled = !app.importing)
            }
        }
        Act(Icons.close, app.tr("Close", "关闭"), onClose)
    }
    if (app.importing) LinearProgressIndicator(Modifier.fillMaxWidth())
    val gaps = atlas.courses.flatMap { it.topics }.filter { app.marks[it.key] == Mark.GAP }
    val whole: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan) = { GridItemSpan(maxLineSpan) }
    LazyVerticalGrid(
        GridCells.Adaptive(300.dp), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomSpace()),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("search", whole) {
            Surface({ app.go(Screen.Search) }, shape = CircleShape, color = colors.surfaceContainerLow, border = BorderStroke(1.dp, colors.outlineVariant)) {
                Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Icon(Icons.search, null, tint = colors.onSurfaceVariant)
                    Text(app.tr("Search all pages", "搜索全部页面"), color = colors.onSurfaceVariant)
                }
            }
        }
        app.last?.let(atlas::topic)?.let { topic ->
            item("last", whole) {
                Surface({ app.go(Screen.Lesson(topic.key)) }, shape = MaterialTheme.shapes.medium, color = colors.primaryContainer) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(app.tr("Continue", "继续学习") + " · ${topic.course} ${topic.no}", style = MaterialTheme.typography.labelLarge)
                            Text(title(app.main(topic.title)), style = MaterialTheme.typography.titleMedium)
                        }
                        Icon(Icons.next, null)
                    }
                }
            }
        }
        items(atlas.courses, key = { it.code }) { course ->
            val known = course.topics.count { app.marks[it.key] == Mark.KNOWN }
            val open = course.topics.count { it.key in app.opened }
            val gap = course.topics.count { app.marks[it.key] == Mark.GAP }
            CardBox({ app.go(Screen.InCourse(course.code)) }) {
                Text(course.code, style = MaterialTheme.typography.labelLarge, color = colors.primary)
                Text(app.main(course.name), style = MaterialTheme.typography.titleLarge)
                app.second(course.name)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
                course.about?.let { Text(app.main(it), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator({ known / course.topics.size.coerceAtLeast(1).toFloat() }, Modifier.fillMaxWidth(), color = KNOWN, drawStopIndicator = {})
                Spacer(Modifier.height(8.dp))
                Text(
                    app.tr("${course.topics.size} pages · $open opened · $known known · $gap gaps", "${course.topics.size} 页 · 看过 $open · 已掌握 $known · 漏洞 $gap"),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                )
            }
        }
        if (gaps.isNotEmpty()) {
            item("gaps", whole) { Text(app.tr("Knowledge gaps", "知识漏洞"), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium) }
            items(gaps, key = { it.key }, span = { GridItemSpan(maxLineSpan) }) { t -> TopicRow(app, t, course = t.course) { app.go(Screen.Lesson(t.key)) } }
        }
    }
}

@Composable
private fun Search(app: AppState, atlas: Atlas) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() } // coming back to results: no keyboard over them
    val words = words(query)
    val found = remember(words, atlas) { if (words.isEmpty()) emptyList() else atlas.courses.flatMap { it.topics }.filter { it.matches(words) } }
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Act(Icons.back, app.tr("Back", "返回"), app::back)
        OutlinedTextField(query, { query = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true, placeholder = { Text(app.tr("Search all pages", "搜索全部页面")) })
    }
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = bottomSpace())) {
        if (words.isNotEmpty() && found.isEmpty()) item { Text(app.tr("Nothing found", "没有找到"), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(found, key = { it.key }) { t -> TopicRow(app, t, course = t.course) { app.go(Screen.Lesson(t.key)) } }
    }
}

// ── Course ──────────────────────────────────────────────────────────────────

@Composable
private fun CourseScreen(app: AppState, course: Course) {
    val list = app.showList[course.code] == true
    Bar(app, app.main(course.name), course.code) {
        SingleChoiceSegmentedButtonRow(Modifier.padding(end = 4.dp)) {
            listOf(app.tr("Map", "图谱"), app.tr("List", "目录")).forEachIndexed { i, label ->
                SegmentedButton(list == (i == 1), { app.showList[course.code] = i == 1 }, SegmentedButtonDefaults.itemShape(i, 2), icon = {}) { Text(label) }
            }
        }
        Display(app)
    }
    if (list) Contents(app, course, null, Modifier.fillMaxSize()) { app.go(Screen.Lesson(it.key)) }
    else CourseMap(app, course)
}

@Composable
private fun Contents(app: AppState, course: Course, current: Topic?, modifier: Modifier, onOpen: (Topic) -> Unit) {
    var query by rememberSaveable(course.code) { mutableStateOf("") }
    val words = words(query)
    val rows = remember(course, words) {
        if (words.isNotEmpty()) course.topics.filter { it.matches(words) }
        else course.chapters.flatMap { c -> listOfNotNull<Any>(c.part, c.takeIf { it.title != null }) + c.topics }
    }
    val state: LazyListState = rememberLazyListState((rows.indexOf(current as Any?) - 2).coerceAtLeast(0))
    LaunchedEffect(current) { // previous / next beside the list: keep the current page in sight
        val at = rows.indexOf(current as Any?)
        if (at >= 0 && state.layoutInfo.visibleItemsInfo.let { v -> v.isNotEmpty() && (at <= v.first().index || at >= v.last().index) }) state.animateScrollToItem((at - 2).coerceAtLeast(0))
    }
    Column(modifier) {
        OutlinedTextField(
            query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), singleLine = true, shape = CircleShape,
            placeholder = { Text(app.tr("Search this course", "搜索本课程")) }, leadingIcon = { Icon(Icons.search, null) },
            trailingIcon = if (query.isEmpty()) null else ({ Act(Icons.close, app.tr("Clear", "清除")) { query = "" } }),
        )
        LazyColumn(Modifier.weight(1f).imePadding(), state, contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = bottomSpace())) {
            if (rows.isEmpty()) item { Text(app.tr("Nothing found", "没有找到"), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(rows, key = { when (it) { is Topic -> it.id; is Chapter -> "chapter " + it.key; else -> "part " + (it as Bi).en } }, contentType = { it::class }) { row ->
                when (row) {
                    is Topic -> TopicRow(app, row, selected = row == current) { onOpen(row) }
                    is Chapter -> Column(Modifier.padding(start = 12.dp, top = 20.dp, bottom = 6.dp)) {
                        Text(title("${row.key} · ${app.main(row.name!!)}"), style = MaterialTheme.typography.titleSmall)
                        app.second(row.name)?.let { Text(title(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    is Bi -> Text(
                        app.main(row), Modifier.padding(top = 20.dp).fillMaxWidth().clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun CourseMap(app: AppState, course: Course) {
    val layout = remember(course) { MapLayout(course) }
    val camera = remember(course) { app.cameras.getOrPut(course.code) { Camera() } }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val low = maxHeight < 480.dp // a phone on its side: the card goes beside the selected node instead of over it
        MapView(app, course, layout, camera) { app.go(Screen.Lesson(it.key)) }
        Column(Modifier.align(Alignment.TopEnd).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable
            fun Tool(icon: ImageVector, label: String, onClick: () -> Unit) =
                Surface(shape = CircleShape, color = colors.surfaceContainerHigh, border = BorderStroke(1.dp, colors.outlineVariant)) { Act(icon, label, onClick) }
            Tool(Icons.fit, app.tr("Show the whole map", "显示全图")) {
                val b = layout.bounds(course, app.moved)
                camera.glide(scope, b.center * density, camera.fitZoom(androidx.compose.ui.geometry.Rect(b.topLeft * density, b.size * density)))
            }
            if (course.topics.any { it.key in app.moved }) Tool(Icons.reset, app.tr("Put nodes back", "节点归位")) { app.resetMap(course) }
        }
        camera.selected?.let(course::topic)?.let { topic ->
            fun jump(t: Topic) {
                camera.selected = t.id
                camera.glide(scope, center(app.moved[t.key] ?: layout.nodes.getValue(t.id), density), camera.zoom.coerceAtLeast(0.72f))
            }
            CardBox(null, Modifier.align(if (low) Alignment.BottomStart else Alignment.BottomCenter).navigationBarsPadding().padding(12.dp).widthIn(max = if (low) 320.dp else 560.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(title(listOf(topic.no, app.main(topic.title)).filter { it.isNotEmpty() }.joinToString("  ")), style = MaterialTheme.typography.titleMedium)
                        app.second(topic.title)?.let { Text(title(it), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
                        topic.level?.let { Text(levelText(app, it), style = MaterialTheme.typography.labelMedium, color = if (it >= 2) STAR else colors.onSurfaceVariant) }
                    }
                    Button({ app.go(Screen.Lesson(topic.key)) }) { Text(app.tr("Open", "打开")) }
                }
                @Composable
                fun Links(label: String, topics: List<Topic>) {
                    if (topics.isEmpty()) return
                    // One line that scrolls: some pages lead to a dozen others, and the card must not cover the map.
                    Row(Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        topics.forEach { SuggestionChip({ jump(it) }, { Text(it.no.ifEmpty { title(app.main(it.title)).text }) }) }
                    }
                }
                Links(app.tr("Needs", "先学"), topic.needs.mapNotNull(course::topic))
                Links(app.tr("Leads to", "之后"), course.unlockedBy(topic.id))
                Marks(app, topic)
            }
        }
    }
}

@Composable
private fun Marks(app: AppState, topic: Topic) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    @Composable
    fun Chip(mark: Mark, icon: ImageVector, label: String, tint: Color) =
        FilterChip(app.marks[topic.key] == mark, { app.mark(topic.key, mark) }, { Text(label, maxLines = 1) }, leadingIcon = { Icon(icon, null, Modifier.size(18.dp), tint) })
    Chip(Mark.GAP, Icons.flag, app.tr("Gap", "有漏洞"), GAP)
    Chip(Mark.KNOWN, Icons.check, app.tr("Known", "已掌握"), KNOWN)
}

// ── Lesson ──────────────────────────────────────────────────────────────────

@Composable
private fun LessonScreen(app: AppState, atlas: Atlas, pages: Pages, topic: Topic) {
    val course = atlas.course(topic.course) ?: return
    val index = course.topics.indexOf(topic)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        var contents by rememberSaveable { mutableStateOf(false) }
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                Contents(app, course, topic, Modifier.width(320.dp).fillMaxHeight()) { app.turnTo(it) }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            Column(Modifier.weight(1f)) {
                Bar(app, app.main(topic.title), listOf(topic.course, topic.no).filter { it.isNotEmpty() }.joinToString(" · ")) {
                    Text("${index + 1}/${course.topics.size}", Modifier.padding(end = if (wide) 12.dp else 0.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!wide) Act(Icons.list, app.tr("Contents", "目录")) { contents = true }
                    Display(app)
                }
                PageView(app, pages, topic.path, isSystemInDarkTheme(), Modifier.weight(1f).fillMaxWidth()) { path, turn ->
                    val target = atlas.topicAt(path)
                    if (target != null) { if (turn) app.turnTo(target) else app.go(Screen.Lesson(target.key)) }
                    else if (path == Pages.SEARCH) app.go(Screen.Search)
                    else if (path.startsWith("_km/")) app.go(Screen.Animation(path))
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    val before = course.topics.getOrNull(index - 1)
                    val after = course.topics.getOrNull(index + 1)
                    IconButton({ before?.let(app::turnTo) }, enabled = before != null) { Icon(Icons.previous, app.tr("Previous page", "上一页")) }
                    Marks(app, topic)
                    IconButton({ after?.let(app::turnTo) }, enabled = after != null) { Icon(Icons.next, app.tr("Next page", "下一页")) }
                }
            }
        }
        // A phone gets the list as a drawer over the page, as on the web.
        AnimatedVisibility(contents && !wide, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).clickable(remember { MutableInteractionSource() }, null) { contents = false })
        }
        AnimatedVisibility(contents && !wide, enter = slideInHorizontally { -it }, exit = slideOutHorizontally { -it }) {
            Surface(Modifier.width(min(320.dp, maxWidth * 0.86f)).fillMaxHeight()) {
                Contents(app, course, topic, Modifier.fillMaxSize().padding(top = 8.dp)) { contents = false; app.turnTo(it) }
            }
        }
        BackHandler(contents && !wide) { contents = false }
    }
}
