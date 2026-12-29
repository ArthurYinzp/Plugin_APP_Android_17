package com.zpyin.tools.host

import android.app.Application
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
import java.io.File

/** The import path after the system has parsed a package: identity, signature, versions, replacement. */
@RunWith(RobolectricTestRunner::class)
class PluginImportTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var app: Application
    private lateinit var store: PluginStore

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        store = PluginStore(app, FakePackages(), pluginAlive = { false })
        ShadowBuild.setSupported64BitAbis(arrayOf("arm64-v8a"))
    }

    private fun import(pkg: File) = store.importPackage(pkg)
    private fun pkg() = tmp.newFile()

    @Test
    fun validPackageIsInstalledReadOnlyAndListed() {
        assertTrue(import(fakePackage(pkg())).first)
        val info = store.list().single()
        assertEquals("demo", info.id)
        assertEquals("Demo", info.label)
        assertTrue(info.compatible)
        val dir = PluginLayout.pluginDir(app, "demo")
        assertFalse(File(dir, PluginLayout.APK).canWrite())
        val meta = PluginLayout.readMeta(File(dir, PluginLayout.META))
        assertEquals("com.zpyin.tools.plugin.demo.Demo", meta.entry)
    }

    @Test
    fun wrongOrMissingSignatureIsRejected() {
        assertFalse(import(fakePackage(pkg(), signers = "other-key")).first)
        assertFalse(import(fakePackage(pkg(), signers = "")).first)
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun everyHostSignerIsRequiredAndNoHostSignerMeansNoImport() {
        val two = PluginStore(app, FakePackages(setOf("a", "b")), pluginAlive = { false })
        assertFalse(two.importPackage(fakePackage(pkg(), signers = "a")).first)
        assertTrue(two.importPackage(fakePackage(pkg(), signers = "a,b,c")).first)
        val none = PluginStore(app, FakePackages(emptySet()), pluginAlive = { false })
        assertFalse(none.importPackage(fakePackage(pkg())).first)
    }

    @Test
    fun foreignPackagesUnsafeIdsAndMissingEntryAreRejected() {
        assertFalse(import(fakePackage(pkg(), packageName = "com.example.app")).first)
        assertFalse(import(fakePackage(pkg(), id = "../escape", packageName = "com.zpyin.tools.plugin.x")).first)
        assertFalse(import(fakePackage(pkg(), entry = null)).first)
        assertFalse(import(fakePackage(pkg(), api = 99)).first)
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun otherSharedLibraryVersionsAreRejected() {
        assertFalse(import(fakePackage(pkg(), libs = "libs-000000000000")).first)
        assertTrue(import(fakePackage(pkg(), libs = PluginLayout.hostLibs(app))).first)
    }

    @Test
    fun installedPluginBuiltForOtherLibrariesIsShownAsIncompatible() {
        import(fakePackage(pkg()))
        val meta = File(PluginLayout.pluginDir(app, "demo"), PluginLayout.META)
        PluginLayout.writeMeta(meta, PluginLayout.readMeta(meta).copy(libs = "libs-000000000000"))
        meta.setLastModified(meta.lastModified() + 5_000L)
        assertEquals(Compatibility.LIBRARIES, store.list().single().compatibility)
    }

    @Test
    fun missingFingerprintCountsAsTheLegacyVersions() {
        assertEquals(Compatibility.OK, PluginLayout.compatibility(1, "", PluginLayout.LEGACY_LIBS))
        assertEquals(Compatibility.LIBRARIES, PluginLayout.compatibility(1, "", "libs-after-upgrade"))
        assertEquals(Compatibility.API, PluginLayout.compatibility(99, "", PluginLayout.LEGACY_LIBS))
        assertTrue(PluginLayout.hostLibs(app).matches(Regex("libs-[0-9a-f]{12}")))
    }

    @Test
    fun updateReplacesThePackageAndKeepsData() {
        import(fakePackage(pkg(), version = "1.0.0"))
        val data = File(PluginLayout.dataDir(app, "demo").apply { mkdirs() }, "state").apply { writeText("saved") }
        assertTrue(import(fakePackage(pkg(), version = "2.0.0")).first)
        assertEquals("2.0.0", store.list().single().version)
        assertEquals("saved", data.readText())
        val leftovers = PluginLayout.pluginsDir(app).list().orEmpty().filter { it.startsWith(".") }
        assertTrue(leftovers.isEmpty())
    }

    @Test
    fun nativeCodeForOtherProcessorsOnlyIsRejectedAndKeepsTheInstalledVersion() {
        assertTrue(import(fakePackage(pkg(), version = "1.0.0")).first)
        ShadowBuild.setSupported64BitAbis(arrayOf("x86_64"))
        assertFalse(import(fakePackage(pkg(), version = "2.0.0")).first)
        assertEquals("1.0.0", store.list().single().version)
        assertEquals(listOf("demo"), PluginLayout.pluginsDir(app).list().orEmpty().toList())
    }

    @Test
    fun importMovesThePackageInsteadOfCopyingIt() {
        val file = fakePackage(File(PluginLayout.pluginsDir(app).apply { mkdirs() }, ".importtest.apk"))
        val bytes = file.readBytes()
        assertTrue(import(file).first)
        assertFalse(file.exists())
        assertTrue(bytes.contentEquals(File(PluginLayout.pluginDir(app, "demo"), PluginLayout.APK).readBytes()))
    }

    @Test
    fun rejectedUpdateLeavesTheInstalledVersion() {
        import(fakePackage(pkg(), version = "1.0.0"))
        assertFalse(import(fakePackage(pkg(), version = "2.0.0", signers = "other-key")).first)
        assertEquals("1.0.0", store.list().single().version)
    }
}
