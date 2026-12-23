package com.zpyin.tools.host

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowBuild
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class PluginBackupTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var app: Application
    private lateinit var store: PluginStore
    private lateinit var backup: PluginBackup

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        store = PluginStore(app, FakePackages(), pluginAlive = { false })
        backup = PluginBackup(app, store, pluginAlive = { false })
        ShadowBuild.setSupported64BitAbis(arrayOf("arm64-v8a"))
    }

    private fun data(id: String, path: String) = File(PluginLayout.dataDir(app, id), path)

    private fun install(id: String, version: String = "1.0.0") =
        assertTrue(store.importPackage(fakePackage(tmp.newFile(), id = id, version = version)).first)

    private fun write(id: String, path: String, text: String) =
        data(id, path).apply { parentFile?.mkdirs() }.writeText(text)

    private fun zip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            for ((name, text) in entries) {
                z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry()
            }
        }
    }.toByteArray()

    @Test
    fun roundTripMovesPluginsAndDataToAnEmptyDevice() {
        install("one"); install("two")
        write("one", "state.txt", "hello")
        write("one", "sub/dir/more.txt", "nested")
        val file = ByteArrayOutputStream().also { assertEquals(2, backup.write(it)) }.toByteArray()
        store.remove("one"); store.remove("two")
        assertTrue(store.list().isEmpty())

        backup.read(file.inputStream())

        assertEquals(listOf("one", "two"), store.list().map { it.id })
        assertEquals("hello", data("one", "state.txt").readText())
        assertEquals("nested", data("one", "sub/dir/more.txt").readText())
        assertFalse(PluginLayout.restoreDir(app).exists())
    }

    @Test
    fun restoreReplacesDataAndLeavesOtherPluginsAlone() {
        install("one")
        write("one", "state.txt", "old")
        val file = ByteArrayOutputStream().also(backup::write).toByteArray()
        write("one", "state.txt", "new"); write("one", "extra.txt", "x")
        install("other"); write("other", "keep.txt", "kept")

        backup.read(file.inputStream())

        assertEquals("old", data("one", "state.txt").readText())
        assertFalse(data("one", "extra.txt").exists())
        assertEquals("kept", data("other", "keep.txt").readText())
        assertEquals(2, store.list().size)
    }

    @Test
    fun badOrEscapingFilesChangeNothing() {
        install("one"); write("one", "state.txt", "safe")
        listOf(
            "not a zip".toByteArray(),
            zip("something" to "else"),
            zip("tools-backup" to "99"),
            zip("tools-backup" to "1", "data/one/../../../evil" to "x"),
            zip("tools-backup" to "1", "data/one/state.txt" to "changed", "/etc/evil" to "x"),
            zip("tools-backup" to "1", "plugins/../evil.tplug" to "x"),
        ).forEach { file ->
            assertTrue(runCatching { backup.read(file.inputStream()) }.isFailure)
            assertEquals("safe", data("one", "state.txt").readText())
        }
    }

    @Test
    fun truncatedBackupChangesNothing() {
        install("one"); write("one", "state.txt", "old")
        val file = ByteArrayOutputStream().also(backup::write).toByteArray()
        write("one", "state.txt", "current")
        assertTrue(runCatching { backup.read(file.copyOf(file.size / 3).inputStream()) }.isFailure)
        assertEquals("current", data("one", "state.txt").readText())
    }

    /** Every entry is intact, only the zip's own directory is missing: reading alone would not notice. */
    @Test
    fun backupCutOffBetweenEntriesChangesNothing() {
        install("one"); write("one", "state.txt", "old")
        val file = ByteArrayOutputStream().also(backup::write).toByteArray()
        write("one", "state.txt", "current")
        val directory = String(file, Charsets.ISO_8859_1).indexOf("PK\u0001\u0002")
        assertTrue(directory > 0)
        assertTrue(runCatching { backup.read(file.copyOf(directory).inputStream()) }.isFailure)
        assertTrue(runCatching { backup.read(file.copyOf(file.size - 1).inputStream()) }.isFailure)
        assertEquals("current", data("one", "state.txt").readText())
    }

    @Test
    fun damagedPluginsAreSkippedAndNamed() {
        install("one"); install("two")
        File(PluginLayout.pluginDir(app, "two"), PluginLayout.APK).delete()
        val target = tmp.newFile()
        val message = backup.export(Uri.fromFile(target))
        assertTrue(message, message.contains("Skipped, damaged: two"))
        store.remove("one"); store.remove("two")
        backup.restore(Uri.fromFile(target))
        assertEquals(listOf("one"), store.list().map { it.id })
    }

    @Test
    fun rejectedPackageKeepsCurrentData() {
        install("one"); write("one", "state.txt", "mine")
        val foreign = fakePackage(tmp.newFile(), id = "one", signers = "other-key").readBytes()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("tools-backup")); z.write("1".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("plugins/one.tplug")); z.write(foreign); z.closeEntry()
            z.putNextEntry(ZipEntry("data/one/state.txt")); z.write("theirs".toByteArray()); z.closeEntry()
        }
        val message = backup.read(out.toByteArray().inputStream())
        assertTrue(message, message.contains("Failed"))
        assertEquals("mine", data("one", "state.txt").readText())
    }

    @Test
    fun interruptedDataSwapIsRepaired() {
        val root = PluginLayout.dataRoot(app).apply { mkdirs() }
        File(root, ".one.old").mkdirs()
        File(root, ".one.old/state.txt").writeText("saved")
        store.recoverInterrupted()
        assertEquals("saved", data("one", "state.txt").readText())
    }

    @Test
    fun refusesWhileAPluginIsRunning() {
        val busy = PluginBackup(app, store, pluginAlive = { true })
        val target = Uri.fromFile(tmp.newFile())
        assertTrue(runCatching { busy.restore(target) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { busy.export(target) }.exceptionOrNull() is IllegalStateException)
    }
}
