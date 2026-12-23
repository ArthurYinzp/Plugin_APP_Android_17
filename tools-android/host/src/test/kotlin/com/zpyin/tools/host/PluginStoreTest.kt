package com.zpyin.tools.host

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class PluginStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var app: Application
    private lateinit var store: PluginStore

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        PluginLayout.pluginsDir(app).deleteRecursively()
        File(app.filesDir, "plugin-data").deleteRecursively()
        PluginLayout.crashFile(app).delete()
        store = PluginStore(app, pluginAlive = { false })
    }

    @Test
    fun metaRoundTripPreservesUnicodeAndFields() {
        val file = tmp.newFile("plugin.properties")
        val original = PluginMeta(
            label = "摆线减速器 Cycloid",
            description = "计算与绘图 · v1",
            version = "1.2.3",
            api = 1,
            entry = "com.zpyin.tools.plugin.cycloid.CycloidPlugin",
        )
        PluginLayout.writeMeta(file, original)
        assertEquals(original, PluginLayout.readMeta(file))
    }

    @Test
    fun crashFileMatchesFilesDirAndTakeCrashRemovesIt() {
        val crashFile = PluginLayout.crashFile(app)
        assertEquals(File(app.filesDir, PluginLayout.CRASH_FILE).canonicalPath, crashFile.canonicalPath)

        assertNull(store.takeCrash())
        crashFile.parentFile?.mkdirs()
        crashFile.writeText("axiom\njava.lang.IllegalStateException: boom\n\tat line 1")

        val crash = store.takeCrash()
        assertNotNull(crash)
        assertEquals("axiom", crash!!.first)
        assertTrue(crash.second.contains("IllegalStateException: boom"))
        assertFalse(crashFile.exists())
        assertNull(store.takeCrash())
    }

    @Test
    fun readLabelUsesMetaAndFallsBackSafely() {
        writeFakePlugin("compass", label = "Compass", version = "1.1.0", api = 1)
        assertEquals("Compass", store.readLabel("compass"))
        assertEquals("missing", store.readLabel("missing"))
        assertEquals("../bad", store.readLabel("../bad"))
    }

    @Test
    fun listSortsSkipsDamagedAndUpdatesCacheOnMtimeChange() {
        writeFakePlugin("zeta", label = "Zeta", version = "1.0.0", api = 1)
        writeFakePlugin("alpha", label = "Alpha", version = "2.0.0", api = 1)
        // Damaged directory without plugin.properties should be ignored
        File(PluginLayout.pluginsDir(app), "broken").mkdirs()
        // Directory with invalid ID should be ignored
        File(PluginLayout.pluginsDir(app), "InvalidID").mkdirs()

        val first = store.list()
        assertEquals(listOf("alpha", "zeta"), first.map { it.id })
        assertEquals(listOf("Alpha", "Zeta"), first.map { it.label })

        // Unchanged mtime returns cached PluginInfo instances
        val second = store.list()
        assertSame(first[0], second[0])

        // Updating metadata with a newer mtime invalidates cache
        val metaFile = File(PluginLayout.pluginDir(app, "alpha"), PluginLayout.META)
        PluginLayout.writeMeta(metaFile, PluginMeta("Alpha Renamed", "desc", "2.1.0", 1, ".Alpha"))
        metaFile.setLastModified(metaFile.lastModified() + 5_000L)

        val third = store.list()
        assertEquals("Alpha Renamed", third[0].label)
        assertEquals("2.1.0", third[0].version)
    }

    @Test
    fun recoverInterruptedRestoresBackupAndCleansLeftovers() {
        val root = PluginLayout.pluginsDir(app).apply { mkdirs() }
        // Case 1: .foo.old without foo -> restore foo
        val fooOld = File(root, ".foo.old").apply { mkdirs() }
        File(fooOld, PluginLayout.META).writeText("label=Foo\napi=1\nentry=.Foo\n")

        // Case 2: .bar.old when bar already exists -> delete .bar.old
        File(root, "bar").mkdirs()
        val barOld = File(root, ".bar.old").apply { mkdirs() }

        // Case 3: .baz.new staging leftover -> delete
        val bazNew = File(root, ".baz.new").apply { mkdirs() }

        // Case 4: stale temp APK in cacheDir -> delete
        val staleTmp = File(app.cacheDir, "import12345.apk").apply { writeText("junk") }

        store.recoverInterrupted()

        assertTrue(File(root, "foo").isDirectory)
        assertFalse(fooOld.exists())
        assertFalse(barOld.exists())
        assertFalse(bazNew.exists())
        assertFalse(staleTmp.exists())
    }

    @Test
    fun removeDeletesPluginAndDataAndBroadcastsClose() {
        writeFakePlugin("sample", label = "Sample", version = "1.0.0", api = 1)
        val dataDir = PluginLayout.dataDir(app, "sample").apply { mkdirs() }
        File(dataDir, "state.txt").writeText("saved")

        var alive = true
        PluginStore(app, pluginAlive = { alive.also { alive = false } }).remove("sample") // exits when asked

        assertFalse(PluginLayout.pluginDir(app, "sample").exists())
        assertFalse(dataDir.exists())
        val broadcasts = shadowOf(app).broadcastIntents
        val closeIntent = broadcasts.lastOrNull { it.action == PluginLayout.ACTION_CLOSE_PLUGIN }
        assertNotNull(closeIntent)
        assertEquals("sample", closeIntent!!.getStringExtra(PluginLayout.EXTRA_ID))
        assertEquals(app.packageName, closeIntent.`package`)
    }

    @Test(expected = IllegalArgumentException::class)
    fun removeRejectsUnsafeId() {
        store.remove("../escape")
    }

    @Test
    fun copyToBoundedRespectsLimit() {
        val data = ByteArray(100) { it.toByte() }
        val out1 = ByteArrayOutputStream()
        assertEquals(100L, ByteArrayInputStream(data).copyToBounded(out1, 100L))
        assertArrayEquals(data, out1.toByteArray())

        val out2 = ByteArrayOutputStream()
        assertEquals(32L, ByteArrayInputStream(data).copyToBounded(out2, 32L))
        assertArrayEquals(data.copyOf(32), out2.toByteArray())
    }

    @Test
    fun extractNativeLibsSelectsPreferredAbiSkipsTraversalAndMarksReadOnly() {
        val apk = tmp.newFile("fake.apk")
        ZipOutputStream(apk.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("lib/arm64-v8a/libengine.so"))
            z.write("arm64-bytes".toByteArray())
            z.closeEntry()

            z.putNextEntry(ZipEntry("lib/arm64-v8a/sub/nested.so"))
            z.write("nested".toByteArray())
            z.closeEntry()

            z.putNextEntry(ZipEntry("lib/arm64-v8a/../evil.so"))
            z.write("evil".toByteArray())
            z.closeEntry()

            z.putNextEntry(ZipEntry("lib/arm64-v8a/not-a-lib.txt"))
            z.write("txt".toByteArray())
            z.closeEntry()

            z.putNextEntry(ZipEntry("lib/armeabi-v7a/libold.so"))
            z.write("v7a".toByteArray())
            z.closeEntry()
        }

        val outDir = tmp.newFolder("libs")
        PluginStore.extractNativeLibs(apk, outDir, supportedAbis = arrayOf("arm64-v8a", "armeabi-v7a"))

        val extracted = outDir.listFiles().orEmpty().map { it.name }
        assertEquals(listOf("libengine.so"), extracted)
        val libFile = File(outDir, "libengine.so")
        assertEquals("arm64-bytes", libFile.readText())
        assertFalse("Native lib must be read-only for Safer DCL", libFile.canWrite())
        // Re-enable write so JUnit TemporaryFolder cleanup succeeds cleanly
        libFile.setWritable(true)
    }

    @Test
    fun extractNativeLibsRejectsOversizedZipBomb() {
        val apk = tmp.newFile("bomb.apk")
        ZipOutputStream(apk.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("lib/arm64-v8a/libhuge.so"))
            z.write(ByteArray(2048) { 1 })
            z.closeEntry()
        }
        val outDir = tmp.newFolder("bomb-libs")
        val result = runCatching {
            PluginStore.extractNativeLibs(apk, outDir, supportedAbis = arrayOf("arm64-v8a"), maxBytes = 1024L)
        }
        assertTrue("Expected failure when native libs exceed limit", result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun importBadUriFailsGracefullyAndLeavesNoTempFiles() {
        val nonApk = tmp.newFile("bad.tplug").apply { writeText("not a zip") }
        val (ok, _) = store.import(Uri.fromFile(nonApk))
        assertFalse(ok)
        val leftover = app.cacheDir.listFiles { f -> f.name.startsWith("import") && f.name.endsWith(".apk") }.orEmpty()
        assertTrue("Temp file should be cleaned up", leftover.isEmpty())
    }

    private fun writeFakePlugin(id: String, label: String, version: String, api: Int) {
        val dir = PluginLayout.pluginDir(app, id).apply { mkdirs() }
        PluginLayout.writeMeta(
            File(dir, PluginLayout.META),
            PluginMeta(label = label, description = "desc", version = version, api = api, entry = ".Entry"),
        )
    }
}
