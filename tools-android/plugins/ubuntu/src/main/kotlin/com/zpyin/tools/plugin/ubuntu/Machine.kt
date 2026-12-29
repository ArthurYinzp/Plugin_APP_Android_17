package com.zpyin.tools.plugin.ubuntu

import android.app.ActivityManager
import android.content.Context
import android.content.res.Resources
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.zpyin.tools.sdk.PluginContract
import com.zpyin.tools.sdk.PluginHost
import com.zpyin.tools.sdk.TaskScope
import com.zpyin.tools.sdk.TaskType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.TimeZone
import kotlin.concurrent.thread

internal data class Settings(
    val memoryGb: Int,
    val diskGb: Int = 32,
    val allCpus: Boolean = true,
    /** Guest ports that are also reachable at localhost on Android. */
    val ports: List<Int> = emptyList(),
    val fontSp: Int = 13,
    /** Desktop pixels per 100 screen pixels. */
    val desktopScale: Int = 67,
    val trackpad: Boolean = false,
) {
    fun toJson(): String = JSONObject().put("memoryGb", memoryGb).put("diskGb", diskGb).put("allCpus", allCpus)
        .put("ports", JSONArray(ports)).put("fontSp", fontSp).put("desktopScale", desktopScale).put("trackpad", trackpad).toString()

    companion object {
        fun fromJson(text: String, default: Settings): Settings {
            val j = JSONObject(text)
            val ports = j.optJSONArray("ports") ?: JSONArray()
            return Settings(
                memoryGb = j.optInt("memoryGb", default.memoryGb),
                diskGb = j.optInt("diskGb", default.diskGb),
                allCpus = j.optBoolean("allCpus", default.allCpus),
                ports = List(ports.length()) { ports.getInt(it) },
                fontSp = j.optInt("fontSp", default.fontSp),
                desktopScale = j.optInt("desktopScale", default.desktopScale),
                trackpad = j.optBoolean("trackpad", default.trackpad),
            )
        }
    }
}

internal enum class Phase { OFF, INSTALLING, STARTING, RUNNING, STOPPING }

internal data class GuestInfo(val release: String, val kernel: String, val desktop: Boolean, val oldDesktop: Boolean, val address: String?, val diskFree: Long, val diskTotal: Long)

/** The text files that set up the guest, read from the plugin package. */
private class GuestFiles(res: Resources) {
    private fun read(assets: android.content.res.AssetManager, name: String) = assets.open("guest/$name").use { it.readBytes() }
    val stage = read(res.assets, "stage.py")
    val agent = read(res.assets, "agent.py").decodeToString()
    val agentUnit = read(res.assets, "agent.service").decodeToString().replace("@USER@", USER)
    val desktop = read(res.assets, "desktop.sh").decodeToString()
    val desktopUnit = read(res.assets, "desktop.service").decodeToString().replace("@USER@", USER)
    val desktopStyle = read(res.assets, "desktop-style.py").decodeToString()
    val installDesktop = read(res.assets, "install-desktop.sh").decodeToString()
}

internal const val USER = "ubuntu"

/**
 * The one virtual machine. An object, because it outlives the plugin screen: it runs inside a foreground task
 * and is still here when the user opens the plugin again. State is Compose state and may be read anywhere.
 */
internal object Machine {
    var phase by mutableStateOf(Phase.OFF)
        private set
    /** What is happening while installing or starting. */
    var step by mutableStateOf("")
        private set
    var progress by mutableFloatStateOf(-1f)
        private set
    /** Why the machine or an installation ended unexpectedly. */
    var problem by mutableStateOf<String?>(null)
    var info by mutableStateOf<GuestInfo?>(null)
        private set
    val sessions = mutableStateListOf<Session>()
    val desktop = Desktop()
    var logLines by mutableIntStateOf(0)
        private set
    private val log = ArrayDeque<String>()

    @Volatile private var vm: Avf.Vm? = null
    private var forwards = emptyList<Forward>()

    fun files(storage: File) = Files(File(storage, PluginContract.NO_BACKUP_DIR))

    class Files(val dir: File) {
        val disk = File(dir, "ubuntu.img")
        val modules = File(dir, "modules.deb")
        val kernel = File(dir, "kernel-6.8.0-155")
        val setup = File(dir, "setup.img")
        val archive = File(dir, "ubuntu-26.04.tar.gz")
        /** Exists while a start is under way: still there at the next start if the device went down with it. */
        val attempt = File(dir, "starting")
        val installed get() = disk.isFile && modules.isFile
    }

    fun logText(): String = synchronized(log) { log.joinToString("\n") }

    private fun addLog(line: String) {
        synchronized(log) {
            log.addLast(line)
            while (log.size > 600) log.removeFirst()
        }
        logLines++
    }

    fun open(): Channel {
        val vm = checkNotNull(vm) { "Ubuntu is not running" }
        return Channel(vm.connect(AGENT_PORT))
    }

    // ── Installing ──────────────────────────────────────────────────────────

    fun install(host: PluginHost, settings: Settings): Job {
        check(phase == Phase.OFF)
        problem = null
        val files = files(host.storageDir)
        val res = host.pluginResources
        val job = host.startTask(TaskType.LONG_RUNNING, res.getString(R.string.installing)) {
            try {
                withContext(Dispatchers.IO) { install(files, settings, res) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = res.getString(R.string.install_failed, describe(e))
            }
        }
        phase = Phase.INSTALLING // after startTask, which throws if another plugin's task is running
        step = res.getString(R.string.step_download)
        progress = 0f
        job.invokeOnCompletion { phase = Phase.OFF; progress = -1f }
        return job
    }

    private fun TaskScope.install(files: Files, settings: Settings, res: Resources) {
        files.dir.mkdirs()
        if (!files.disk.isFile && files.dir.usableSpace < NEEDED_BYTES) {
            throw IOException(res.getString(R.string.no_space, NEEDED_BYTES shr 30))
        }
        val check = { coroutineContext.ensureActive() }
        fun show(text: String, value: Float) {
            step = text
            progress = value
            update(text, value)
        }
        val downloading = res.getString(R.string.step_download)
        val report = { done: Long, total: Long ->
            show(downloading + "  ${done shr 20} / ${total shr 20} MB", (done.toDouble() / total).toFloat())
        }
        if (!files.modules.isFile) {
            val raw = File(files.dir, "modules.download")
            download(Sources.modules, raw, check, report)
            padToSector(raw)
            if (!raw.renameTo(files.modules)) throw IOException("Can't store the kernel modules")
        }
        if (!files.disk.isFile) {
            try {
                download(Sources.system, files.archive, check, report)
            } catch (_: GoneException) {
                File(files.archive.path + ".part").delete()
                download(Sources.currentSystem(), files.archive, check, report)
            }
            val unpacking = res.getString(R.string.step_unpack)
            show(unpacking, 0f)
            val image = File(files.dir, "ubuntu.unpacked")
            unpackImage(files.archive, image, check) { show(unpacking, it) }
            grow(image, settings.diskGb)
            if (!image.renameTo(files.disk)) throw IOException("Can't store the disk")
            files.archive.delete()
        }
    }

    /** Only the size limit changes: the file stays sparse, and the guest enlarges its file system at the next start. */
    private fun grow(disk: File, gb: Int) = RandomAccessFile(disk, "rw").use {
        val size = gb.toLong() shl 30
        if (size > it.length()) it.setLength(size)
    }

    // ── Running ─────────────────────────────────────────────────────────────

    fun start(host: PluginHost, settings: Settings): Job {
        check(phase == Phase.OFF)
        problem = null
        val files = files(host.storageDir)
        val res = host.pluginResources
        val context = host.context.applicationContext
        val job = host.startTask(TaskType.LONG_RUNNING, res.getString(R.string.plugin_name)) {
            update(res.getString(R.string.starting))
            try {
                withContext(Dispatchers.IO) { boot(context, res, files, settings) { update(it) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = describe(e)
            }
        }
        phase = Phase.STARTING
        step = res.getString(R.string.starting)
        job.invokeOnCompletion { phase = Phase.OFF }
        return job
    }

    private suspend fun boot(context: Context, res: Resources, files: Files, settings: Settings, notify: (String) -> Unit) {
        if (!files.kernel.isFile) res.assets.open("kernel.bin").use { unpackKernel(it, files.kernel) }
        grow(files.disk, settings.diskGb)
        writeSetup(files, GuestFiles(res))
        // If the device restarted during the last attempt, the simplest processor layout is the safest guess.
        val unfinished = files.attempt.exists()
        if (unfinished) addLog("The last start did not finish: using one processor core")
        var all = settings.allCpus && !unfinished
        while (true) {
            val end = runOnce(context, res, files, settings, all, notify)
            if (end.ready) {
                if (end.reason != Avf.SHUTDOWN && end.reason != Avf.REBOOT) problem = res.getString(R.string.stopped_unexpectedly, end.reason)
                if (end.reason != Avf.REBOOT) return
                phase = Phase.STARTING // "sudo reboot" ends the machine; start it again as a computer would
                step = res.getString(R.string.starting)
            } else if (all) {
                addLog("Stopped before it was ready (${end.reason}): trying again with one processor core")
                all = false
            } else {
                throw IOException(res.getString(R.string.start_failed, end.reason))
            }
        }
    }

    private class End(val ready: Boolean, val reason: String)

    private suspend fun runOnce(
        context: Context, res: Resources, files: Files, settings: Settings, allCpus: Boolean, notify: (String) -> Unit,
    ): End = coroutineScope {
        val stopped = CompletableDeferred<String>()
        files.attempt.writeText("")
        RandomAccessFile(files.attempt, "rw").use { it.fd.sync() }
        var ready = false
        try {
            val started = Avf.start(
                context,
                VmSpec(
                    kernel = files.kernel,
                    params = KERNEL_PARAMS,
                    disks = listOf(files.disk to true, files.setup to false, files.modules to false),
                    memoryBytes = settings.memoryGb.toLong() shl 30,
                    allCpus = allCpus,
                ),
            ) { stopped.complete(it) }
            vm = started
            drain("console", started.console) { line -> plainText(line).let { if (it.isNotBlank()) addLog(it) } }
            drain("log", started.log) {}

            val guest = awaitAgent(stopped)
            if (guest != null) {
                ready = true
                files.attempt.delete()
                info = guest
                phase = Phase.RUNNING
                notify(res.getString(R.string.running))
                applyPorts(settings.ports)
                if (sessions.isEmpty()) newSession()
                val upkeep = launch { keepUp() }
                try { stopped.await() } finally { upkeep.cancel() }
            } else if (!stopped.isCompleted) {
                addLog("No answer from Ubuntu")
                runCatching { started.stop() }
                withTimeoutOrNull(5_000) { stopped.await() }
                stopped.complete("TIMEOUT")
            }
            End(ready, stopped.await())
        } finally {
            withContext(NonCancellable) {
                phase = Phase.STOPPING
                val running = vm
                if (running != null && !stopped.isCompleted) {
                    // Cancelled by the user: shut down properly, and only pull the plug if that takes too long.
                    if (ready) {
                        runCatching { withTimeoutOrNull(5_000) { kotlinx.coroutines.runInterruptible { open().use { it.request("poweroff") } } } }
                        withTimeoutOrNull(30_000) { stopped.await() }
                    }
                    if (!stopped.isCompleted) runCatching { running.stop() }
                }
                files.attempt.delete()
                closeAll()
                vm = null
            }
        }
    }

    private fun drain(name: String, input: InputStream, line: (String) -> Unit) {
        thread(name = "vm-$name", isDaemon = true) {
            runCatching { input.bufferedReader().forEachLine { line(it.take(500)) } }
        }
    }

    /** Null if the machine stopped or did not answer in time. The first start sets everything up, so it takes longer. */
    private suspend fun awaitAgent(stopped: CompletableDeferred<String>): GuestInfo? = withTimeoutOrNull(START_TIMEOUT_MS) {
        while (!stopped.isCompleted) {
            runCatching { readInfo() }.onSuccess { return@withTimeoutOrNull it }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            delay(500)
        }
        null
    }

    private fun readInfo(): GuestInfo = open().use { c ->
        val j = c.request("info")
        val addresses = j.getJSONArray("addresses")
        GuestInfo(
            j.getString("release"), j.getString("kernel"), j.getBoolean("desktop"), j.getBoolean("oldDesktop"),
            if (addresses.length() > 0) addresses.getString(0) else null, j.getLong("diskFree"), j.getLong("diskTotal"),
        )
    }

    /** The guest's clock stands still while the device sleeps, and its address arrives a little after the start. */
    private suspend fun keepUp() {
        while (true) {
            runCatching {
                open().use { it.request("time", "epoch" to System.currentTimeMillis() / 1000.0) }
                info = readInfo()
            }
            delay(if (info?.address == null) 3_000 else 60_000)
        }
    }

    suspend fun refreshInfo() = withContext(Dispatchers.IO) { runCatching { info = readInfo() } }

    private fun writeSetup(files: Files, guest: GuestFiles) {
        val config = JSONObject()
            .put("epoch", System.currentTimeMillis() / 1000.0)
            .put("modulesSize", Sources.modules.bytes)
            .put("hostname", "ubuntu")
            .put("timezone", TimeZone.getDefault().id)
            .put("user", USER)
            .put("agent", guest.agent)
            .put("agentUnit", guest.agentUnit)
            .put("desktop", guest.desktop)
            .put("desktopUnit", guest.desktopUnit)
            .put("desktopStyle", guest.desktopStyle)
            .put("installDesktop", guest.installDesktop)
        files.setup.writeBytes(setupDisk(guest.stage, config.toString().toByteArray()))
    }

    // ── Using ───────────────────────────────────────────────────────────────

    fun newSession(installDesktop: Boolean = false): Session = Session(installDesktop).also { session ->
        sessions.add(session)
        session.start()
    }

    fun close(session: Session) {
        session.close()
        sessions.remove(session)
    }

    @Synchronized
    fun applyPorts(ports: List<Int>): String? {
        forwards.filter { it.port !in ports }.forEach { it.close() }
        val kept = forwards.filter { it.port in ports }
        var failed: String? = null
        forwards = kept + (ports - kept.map { it.port }.toSet()).mapNotNull { port ->
            try { Forward(port, ::open) } catch (e: IOException) { failed = "$port: ${e.message}"; null }
        }
        return failed
    }

    private fun closeAll() {
        synchronized(this) {
            forwards.forEach { it.close() }
            forwards = emptyList()
        }
        desktop.disconnect()
        sessions.forEach { it.close() }
        sessions.clear()
        info = null
    }

    /** Deletes the disk with everything in Ubuntu, and all downloads. */
    suspend fun erase(files: Files) = withContext(Dispatchers.IO) {
        check(phase == Phase.OFF)
        files.dir.deleteRecursively()
    }

    fun describe(e: Throwable): String = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName

    /**
     * stage.py runs first and hands over to systemd. Everything after "--" goes to Python, so what Android adds
     * at the end is harmless. The text must not contain spaces or quotes beyond these.
     *
     * The balloon driver must stay off. It hands free memory back to Android, but on MediaTek's GenieZone
     * hypervisor (Galaxy Tab S11, Android 17) Ubuntu then reads wrong data from that memory: files and the file
     * system's checksums break within seconds. Avf.kt also asks Android not to offer the balloon.
     */
    internal const val KERNEL_PARAMS =
        "root=/dev/vda rw rootwait console=ttyS0 loglevel=5 panic=-1 systemd.show_status=1 " +
            "initcall_blacklist=virtio_balloon_driver_init " +
            "init=/usr/bin/python3 -- -c exec(open('/dev/vdb','rb').read($STAGE_BYTES))"

    private const val START_TIMEOUT_MS = 240_000L
    private const val NEEDED_BYTES = 6L shl 30
}

/** Loads and saves [Settings]; the host waits for a save that is under way when the plugin closes. */
internal class SettingsStore(private val host: PluginHost) {
    private val file = AtomicFile(File(host.storageDir, "settings.json"))
    private val writes = Mutex()
    var value by mutableStateOf<Settings?>(null)
        private set

    suspend fun load() {
        if (value != null) return
        val default = Settings(memoryGb = (totalMemoryGb(host.context) / 3).coerceIn(1, 4))
        value = withContext(Dispatchers.IO) {
            try { Settings.fromJson(file.readFully().decodeToString(), default) } catch (_: Exception) { default }
        }
    }

    fun change(edit: (Settings) -> Settings) {
        value = edit(value ?: return)
        host.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                writes.withLock {
                    val latest = value ?: return@withLock
                    withContext(Dispatchers.IO) {
                        try {
                            val out = file.startWrite()
                            try {
                                out.write(latest.toJson().toByteArray())
                                file.finishWrite(out)
                            } catch (e: IOException) {
                                file.failWrite(out)
                                throw e
                            }
                        } catch (_: IOException) {
                            // Only preferences: they apply now and are asked for again next time.
                        }
                    }
                }
            }
        }
    }
}

internal fun totalMemoryGb(context: Context): Int {
    val memory = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
    return ((memory.totalMem + (1L shl 29)) shr 30).toInt()
}
