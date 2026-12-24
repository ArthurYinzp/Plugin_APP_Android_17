package com.zpyin.tools.plugin.knowledge_map

import android.content.ContentResolver
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Same three choices as the atlas itself: titles in both with Chinese text, English only, Chinese only. */
internal enum class Lang(val id: String, val label: String, val short: String) { BOTH("both", "中英对照", "中英"), EN("en", "English", "EN"), ZH("zh", "中文", "中文") }

/** Light or dark for the app and its lessons; [dark] is null when it follows the system. */
internal enum class Look(val dark: Boolean?) { SYSTEM(null), LIGHT(false), DARK(true) }

internal enum class Mark { GAP, KNOWN }

internal sealed interface Screen {
    data object Home : Screen
    data object Search : Screen
    data class InCourse(val code: String) : Screen
    data class Lesson(val key: String) : Screen
    /** An animation of the atlas on the whole screen; [path] is relative to its root. */
    data class Animation(val path: String) : Screen
}

/** A line for the snackbar, with a way back if [undo] is given. */
internal class Message(val text: String, val undo: (() -> Unit)? = null)

internal class AppState(private val dir: File, private val scope: CoroutineScope) {
    val content = ContentStore(dir)

    var loaded by mutableStateOf(false)
        private set
    var atlas by mutableStateOf<Atlas?>(null)
        private set
    /** Changes with every import, so open pages reload. */
    var revision by mutableIntStateOf(0)
        private set
    var importing by mutableStateOf(false)
        private set
    var message by mutableStateOf<Message?>(null)

    var lang by mutableStateOf(Lang.BOTH)
        private set
    var look by mutableStateOf(Look.SYSTEM)
        private set
    var last by mutableStateOf<String?>(null)
        private set
    val opened = mutableStateMapOf<String, Unit>()
    val marks = mutableStateMapOf<String, Mark>()
    /** Where the user put nodes, by topic key, in dp; nodes never moved are not listed. */
    val moved = mutableStateMapOf<String, Offset>()

    private val stack = mutableStateListOf<Screen>(Screen.Home)
    val screen: Screen get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    /** Kept while the plugin is open, so going back returns to the same place. */
    val cameras = HashMap<String, Camera>()
    val scrolls = HashMap<String, Int>()
    val showList = mutableStateMapOf<String, Boolean>()

    private val file = AtomicFile(File(dir, "progress.json"))
    private val writes = Mutex()

    fun tr(en: String, zh: String): String = if (lang == Lang.EN) en else zh
    fun main(text: Bi): String = if (lang == Lang.EN) text.en else text.zh
    /** The second line under a title, only in the bilingual view. */
    fun second(text: Bi): String? = text.en.takeIf { lang == Lang.BOTH && it != text.zh }

    suspend fun load() {
        if (loaded) return
        val (found, progress) = withContext(Dispatchers.IO) {
            val atlas = try { content.open() } catch (_: IOException) { null }
            atlas to try { file.readFully().decodeToString() } catch (_: IOException) { null }
        }
        if (progress != null) try { restore(JSONObject(progress)) } catch (_: JSONException) { }
        atlas = found
        loaded = true
    }

    // ── Navigation ──────────────────────────────────────────────────────────

    fun go(to: Screen) {
        if (to is Screen.Lesson) visit(to.key)
        if (to != screen) stack.add(to)
    }

    /** Previous / next page: Back still returns to where the reading started. */
    fun turnTo(topic: Topic) {
        visit(topic.key)
        stack[stack.lastIndex] = Screen.Lesson(topic.key)
    }

    fun back() { if (canGoBack) stack.removeAt(stack.lastIndex) }

    private fun visit(key: String) {
        opened[key] = Unit
        last = key
        // The map follows the reading: going back to it shows the page that was read last.
        cameras[key.substringBefore('/')]?.let { if (it.selected != key.substringAfter('/')) { it.selected = key.substringAfter('/'); it.follow = true } }
        save()
    }

    // ── Changes ─────────────────────────────────────────────────────────────

    fun choose(language: Lang) { lang = language; save() }

    fun choose(theme: Look) { look = theme; save() }

    fun mark(key: String, mark: Mark) {
        if (marks[key] == mark) marks.remove(key) else marks[key] = mark
        save()
    }

    fun resetMap(course: Course) {
        val before = course.topics.mapNotNull { t -> moved[t.key]?.let { t.key to it } }
        before.forEach { (key, _) -> moved.remove(key) }
        save()
        message = Message(tr("Nodes are back in place", "节点已归位")) { moved.putAll(before); save() }
    }

    fun import(resolver: ContentResolver, uri: Uri) {
        if (importing) return
        importing = true
        scope.launch {
            val text = try {
                val fresh = withContext(Dispatchers.IO) {
                    val copy = content.download
                    try {
                        val from = resolver.openInputStream(uri) ?: throw IOException("Could not open the file")
                        from.use { input -> copy.outputStream().use { input.copyTo(it) } }
                        content.import(copy) { ensureActive() }
                    } finally {
                        copy.delete()
                    }
                }
                atlas = fresh
                revision++
                cameras.clear()
                scrolls.clear()
                while (stack.size > 1) stack.removeAt(stack.lastIndex) // screens may show pages that are gone
                val pages = fresh.courses.sumOf { it.topics.size }
                tr("Imported ${fresh.courses.size} courses, $pages pages", "已导入 ${fresh.courses.size} 门课、$pages 页")
            } catch (e: CancellationException) {
                throw e
            } catch (_: NotAnAtlas) {
                tr("This zip is not a Knowledge Map folder", "这个 zip 里没有知识地图（缺少 _km 文件夹）")
            } catch (e: Exception) { // damaged zip, no space, provider gone or refusing: the old atlas stays
                tr("Import failed: ", "导入失败：") + (e.message ?: e.javaClass.simpleName)
            } finally {
                importing = false
            }
            message = Message(text)
        }
    }

    // ── Persistence ─────────────────────────────────────────────────────────

    /** Starts at once and survives closing the plugin; the host waits for it before ending the process. */
    fun save() {
        if (!loaded) return // nothing may be written over an unread file
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                val saved = writes.withLock {
                    val text = snapshot().toString() // taken under the lock: a later change may already be in
                    withContext(Dispatchers.IO) { write(text) }
                }
                if (!saved) message = Message(tr("Could not save your progress", "进度没有保存成功"))
            }
        }
    }

    private fun write(text: String): Boolean = try {
        val out = file.startWrite()
        try {
            out.write(text.encodeToByteArray())
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
        true
    } catch (_: IOException) {
        false
    }

    private fun snapshot() = JSONObject()
        .put("lang", lang.id)
        .put("look", look.name)
        .put("last", last)
        .put("opened", JSONArray(opened.keys.sorted()))
        .put("marks", JSONObject().also { json -> marks.forEach { (k, v) -> json.put(k, v.name) } })
        .put("moved", JSONObject().also { json ->
            moved.forEach { (k, v) -> json.put(k, JSONArray().put(v.x.toDouble()).put(v.y.toDouble())) }
        })

    private fun restore(json: JSONObject) {
        lang = Lang.entries.find { it.id == json.optString("lang") } ?: Lang.BOTH
        look = Look.entries.find { it.name == json.optString("look") } ?: Look.SYSTEM
        last = json.optString("last").ifEmpty { null }
        json.optJSONArray("opened")?.let { a -> repeat(a.length()) { opened[a.getString(it)] = Unit } }
        json.optJSONObject("marks")?.let { o ->
            o.keys().forEach { k -> Mark.entries.find { it.name == o.getString(k) }?.let { marks[k] = it } }
        }
        json.optJSONObject("moved")?.let { o ->
            o.keys().forEach { k -> val a = o.getJSONArray(k); moved[k] = Offset(a.getDouble(0).toFloat(), a.getDouble(1).toFloat()) }
        }
    }
}
