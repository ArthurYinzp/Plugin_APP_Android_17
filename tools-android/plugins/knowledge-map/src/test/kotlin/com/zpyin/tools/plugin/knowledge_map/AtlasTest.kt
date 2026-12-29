package com.zpyin.tools.plugin.knowledge_map

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A made-up atlas in the same format as a real one. */
internal object Sample {
    private const val MANIFEST = """window.KM_DATA={"homeHref":"../index.html","courses":{"ABC123":{"code":"ABC123","name":["Kites","风筝"],"groups":[
        {"k":"0","t":null,"items":[{"id":"home","file":"00.html","no":"","t":["Overview","总览"]}]},
        {"k":"A","t":["A · Lift","升力"],"items":[
          {"id":"a1","file":"a1.html","no":"A1","t":["Wind {speed}","风速"],"kw":"breeze","lv":3},
          {"id":"a2","file":"a2.html","no":"A2","t":["Angle ${'$'}\\alpha_0${'$'}","攻角 ${'$'}\\alpha_0${'$'}"],"lv":1}]},
        {"k":"B","t":["B · Line","线"],"items":[{"id":"b1","file":"b1.html","no":"B1","t":["Pull","拉力"]}]}]}}};
"""
    private const val OVERLAY = """/* generated */
window.KMX=Object.assign(window.KMX||{},{"a2":{"pre":["a1"],"z":[["x {} y","{},"]]},"b1":{"pre":["a1","a2","b1","gone"]}});
"""
    fun files(prefix: String = "") = linkedMapOf(
        prefix + "_km/manifest.js" to MANIFEST,
        prefix + "_km/ctl/x123-1.js" to OVERLAY,
        prefix + "_km/anim/kite.html" to "<html><head></head><body>kite</body></html>",
        prefix + "ABC123/a1.html" to "<html><head><title>t</title></head><body><main>A1</main></body></html>",
        prefix + "ABC123/_src/build.py" to "print()",
        prefix + ".DS_Store" to "x",
    )

    fun zip(to: File, files: Map<String, String> = files()): File = to.apply {
        ZipOutputStream(outputStream()).use { z -> files.forEach { (name, text) -> z.putNextEntry(ZipEntry(name)); z.write(text.encodeToByteArray()) } }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class AtlasTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun home() = tmp.newFolder()

    @Test fun readsPagesAndWhatTheyBuildOn() {
        val atlas = ContentStore(home()).import(Sample.zip(tmp.newFile()))
        val course = atlas.courses.single()
        assertEquals(listOf("home", "a1", "a2", "b1"), course.topics.map { it.id })
        assertEquals(listOf("a1"), course.topic("a2")!!.needs)
        assertEquals("unknown pages and the page itself are dropped", listOf("a1", "a2"), course.topic("b1")!!.needs)
        assertEquals(listOf("a2", "b1"), course.unlockedBy("a1").map { it.id })
        assertEquals(3, course.topic("a1")!!.level)
        assertNull(course.topic("b1")!!.level)
        assertEquals("a1", atlas.topicAt("ABC123/a1.html")!!.id)
        assertEquals("a2", atlas.topic("ABC123/a2")!!.id)
    }

    @Test fun acceptsAFolderZippedOnAMac() {
        val home = home()
        val files = Sample.files("My Map/") + ("__MACOSX/My Map/_km/manifest.js" to "junk")
        ContentStore(home).import(Sample.zip(tmp.newFile(), files))
        assertTrue(File(home, "content/ABC123/a1.html").isFile)
        assertFalse(File(home, "content/ABC123/_src").exists())
        assertFalse(File(home, "content/.DS_Store").exists())
        assertEquals(listOf("content"), home.list()!!.toList())
    }

    @Test fun aBadZipLeavesTheOldAtlas() {
        val home = home()
        val store = ContentStore(home)
        store.import(Sample.zip(tmp.newFile()))
        val bad = listOf(
            Sample.zip(tmp.newFile(), mapOf("readme.txt" to "hi")),
            Sample.zip(tmp.newFile(), mapOf("_km/manifest.js" to "window.KM_DATA={broken")),
            tmp.newFile().apply { writeText("not a zip") },
        )
        bad.forEach { zip ->
            try { store.import(zip); fail("accepted $zip") } catch (_: IOException) { }
            assertEquals(4, store.open()!!.courses.single().topics.size)
        }
        try { store.import(Sample.zip(tmp.newFile())) { throw InterruptedException() }; fail() } catch (_: InterruptedException) { }
        assertNotNull(store.open())
        assertEquals(listOf("content"), home.list()!!.toList())
    }

    @Test fun acceptsBackslashesAndCleansUpAfterAKill() {
        val home = home()
        listOf("incoming/x", "previous/x").forEach { File(home, it).apply { parentFile!!.mkdirs(); writeText("x") } }
        File(home, "import.zip").writeText("x")
        val files = Sample.files("Map/").mapKeys { it.key.replace('/', '\\') }
        ContentStore(home).import(Sample.zip(tmp.newFile(), files))
        assertEquals(4, ContentStore(home).open()!!.courses.single().topics.size)
        assertEquals(listOf("content"), home.list()!!.toList())
    }

    @Test fun aNodeDraggedFarAwayStaysInReach() {
        val course = ContentStore(home()).import(Sample.zip(tmp.newFile())).courses.single()
        val layout = MapLayout(course)
        val far = layout.bounds(course, mapOf("ABC123/a1" to androidx.compose.ui.geometry.Offset(-900f, 5000f)))
        assertEquals(-900f, far.left)
        assertEquals(5000f + MapLayout.NODE.height, far.bottom)
        assertEquals(layout.bounds, layout.bounds(course, emptyMap()))
    }

    @Test fun aZipCannotWriteOutsideTheAtlas() {
        val home = File(home(), "data").apply { mkdirs() }
        ContentStore(home).import(Sample.zip(tmp.newFile(), Sample.files() + ("../../evil.html" to "x") + ("ABC123/../../../evil.html" to "x")))
        assertFalse(home.parentFile!!.walk().any { it.name == "evil.html" })
    }

    @Test fun recoversFromACrashBetweenTheTwoRenames() {
        val home = home()
        val store = ContentStore(home)
        store.import(Sample.zip(tmp.newFile()))
        File(home, "content").renameTo(File(home, "previous"))
        assertNotNull(store.open())
        assertNull(ContentStore(home()).open())
    }

    @Test fun setsFormulasInTitles() {
        assertEquals("Angle α0", title("Angle \$\\alpha_0\$").text)
        assertEquals("e−sT and (1+w)/(1−w)", title("\$e^{-sT}\$ and \$(1+w)/(1-w)\$").text)
        assertEquals("det(sI−A+BH)=0", title("\$\\det(sI-A+BH)=0\$").text)
        assertEquals("s=σ+jω", title("\$s=\\sigma+j\\omega\$").text)
        assertEquals("plain - text_1", title("plain - text_1").text)
        title("\$x^\$ \$\\\$ \${\$ \$_{\$") // unfinished formulas must not crash
    }

    @Test fun servesOnlyTheAtlas() {
        val home = home()
        val store = ContentStore(home)
        store.import(Sample.zip(tmp.newFile()))
        File(home, "progress.json").writeText("{}")
        val pages = Pages(store.root, "CSS", "JS", "MATH")
        fun text(url: String) = pages.reply(url)?.body?.use { it.readBytes().decodeToString() }
        val url = Pages.url("ABC123/a1.html", Lang.BOTH, true)
        assertEquals("ABC123/a1.html", Pages.path(url))
        assertEquals("<html><head><title>t</title><style>CSS</style></head><body><main>A1</main><script>JS</script></body></html>", text(url))
        assertEquals("<html><head><style>${Pages.NARROW}</style><script>${Pages.INHERIT}</script></head><body>kite</body></html>", text(Pages.url("_km/anim/kite.html", Lang.EN, false)))
        assertEquals("MATH", text("https://cdnjs.cloudflare.com/ajax/libs/mathjax/3.2.2/es5/tex-svg.js"))
        assertNull(text(Pages.url("../progress.json", Lang.EN, false)))
        assertNull(text(Pages.url("%2e%2e/progress.json", Lang.EN, false)))
        assertNull(text(Pages.url("nothing.html", Lang.EN, false)))
        assertNull(text("https://example.com/ABC123/a1.html"))
    }

    @Test fun nodesDoNotOverlap() = checkLayout(ContentStore(home()).import(Sample.zip(tmp.newFile())))

    private fun checkLayout(atlas: Atlas) = atlas.courses.forEach { course ->
        val rects = MapLayout(course).nodes.values.map { androidx.compose.ui.geometry.Rect(it, MapLayout.NODE) }
        assertEquals(course.topics.size, rects.size)
        rects.forEachIndexed { i, a -> rects.drop(i + 1).forEach { assertFalse(a.overlaps(it)) } }
    }

    /** With -Pkm.zip: every page of a real atlas is there and every title reads as text. */
    @Test fun realAtlas() {
        val zip = System.getProperty("km.zip").orEmpty()
        assumeTrue(zip.isNotEmpty())
        val home = home()
        val atlas = ContentStore(home).import(File(zip))
        checkLayout(atlas)
        val pages = Pages(File(home, "content"), "", "", "")
        atlas.courses.forEach { c ->
            println("${c.code}: ${c.topics.size} pages, ${c.topics.sumOf { it.needs.size }} links")
            c.topics.forEach { t ->
                assertNotNull(t.path, pages.reply(Pages.url(t.path, Lang.BOTH, true)))
                listOf(t.title.en, t.title.zh).map { title(it).text }.forEach { assertFalse(it, it.contains(Regex("[$\\\\{}^]"))) }
            }
        }
    }
}
