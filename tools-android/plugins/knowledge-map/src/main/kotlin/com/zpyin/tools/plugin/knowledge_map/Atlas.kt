package com.zpyin.tools.plugin.knowledge_map

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** A text in English and Chinese; Chinese falls back to English. */
internal data class Bi(val en: String, val zh: String)

/** One page of the atlas. [level]: 3 = examined, 2 = named by the lecturers, 1 = background, 0 = not in the exam, null = not rated. */
internal data class Topic(
    val course: String,
    val id: String,
    val file: String,
    val no: String,
    val title: Bi,
    val keywords: String,
    val level: Int?,
    val chapter: Int,
    val needs: List<String>,
) {
    val key get() = "$course/$id"
    val path get() = "$course/$file"
}

/** [part] is the heading of a larger section that starts with this chapter, e.g. classic control. */
internal data class Chapter(val key: String, val title: Bi?, val topics: List<Topic>, val part: Bi? = null) {
    /** The title without the letter that English titles repeat ("A · Frequency response"). */
    val name: Bi? = title?.let { Bi(it.en.removePrefix("$key · "), it.zh.removePrefix("$key · ")) }
}

internal data class Course(val code: String, val name: Bi, val chapters: List<Chapter>, val about: Bi? = null) {
    val topics = chapters.flatMap { it.topics }
    private val byId = topics.associateBy { it.id }

    fun topic(id: String): Topic? = byId[id]
    fun unlockedBy(id: String): List<Topic> = topics.filter { id in it.needs }
}

internal data class Atlas(val courses: List<Course>) {
    private val byPath = courses.flatMap { it.topics }.associateBy { it.path }

    fun course(code: String): Course? = courses.find { it.code == code }
    fun topic(key: String): Topic? = course(key.substringBefore('/'))?.topic(key.substringAfter('/'))
    fun topicAt(path: String): Topic? = byPath[path]

    companion object {
        const val MANIFEST = "_km/manifest.js"
        private val OVERLAY = Regex("x(\\d+)-\\d+\\.js")

        /**
         * Reads the atlas in [root]: the page list from the manifest, and which page builds on which from the
         * overlay scripts (`"pre"`). Both files are JSON inside one JavaScript assignment.
         */
        fun read(root: File): Atlas = try {
            val overlays = File(root, "_km/ctl").listFiles().orEmpty().sortedBy { it.name }.mapNotNull { file ->
                OVERLAY.matchEntire(file.name)?.let { it.groupValues[1] to overlay(file.readText()) }
            }
            parse(File(root, MANIFEST).readText()) { code ->
                buildMap { overlays.forEach { (number, needs) -> if (code.endsWith(number)) putAll(needs) } }
            }
        } catch (e: JSONException) {
            throw IOException("Unreadable atlas: ${e.message}", e)
        }

        fun parse(manifest: String, needsOf: (String) -> Map<String, List<String>> = { emptyMap() }): Atlas {
            val start = manifest.indexOf('{')
            val end = manifest.lastIndexOf('}')
            if (start < 0 || end < start) throw JSONException("no page list")
            val courses = JSONObject(manifest.substring(start, end + 1)).getJSONObject("courses")
            return Atlas(courses.keys().asSequence().map { code -> course(code, courses.getJSONObject(code), needsOf(code)) }.toList())
        }

        private fun course(code: String, json: JSONObject, needs: Map<String, List<String>>): Course {
            val groups = json.getJSONArray("groups").objects()
            val ids = groups.flatMap { g -> g.getJSONArray("items").objects().map { it.getString("id") } }.toSet()
            return Course(code, bi(json.getJSONArray("name")), groups.mapIndexed { index, group ->
                Chapter(group.getString("k"), group.optJSONArray("t")?.let(::bi), group.getJSONArray("items").objects().map { item ->
                    val id = item.getString("id")
                    Topic(
                        code, id, item.getString("file"), item.optString("no"), bi(item.getJSONArray("t")), item.optString("kw"),
                        if (item.has("lv")) item.getInt("lv") else null, index,
                        needs[id].orEmpty().filter { it in ids && it != id }.distinct(),
                    )
                }, group.optJSONArray("part")?.let(::bi))
            }, json.optJSONArray("blurb")?.let(::bi))
        }

        private fun overlay(script: String): Map<String, List<String>> {
            val start = script.indexOf('{', script.indexOf("{},") + 3)
            val end = script.lastIndexOf('}')
            if (start < 0 || end < start) return emptyMap()
            val json = JSONObject(script.substring(start, end + 1))
            return json.keys().asSequence().associateWith { id ->
                val pre = json.optJSONObject(id)?.optJSONArray("pre")
                if (pre == null) emptyList() else List(pre.length()) { pre.getString(it) }
            }
        }

        private fun bi(a: JSONArray): Bi {
            val en = a.getString(0)
            return Bi(en, a.optString(1).ifEmpty { en })
        }

        private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
    }
}
