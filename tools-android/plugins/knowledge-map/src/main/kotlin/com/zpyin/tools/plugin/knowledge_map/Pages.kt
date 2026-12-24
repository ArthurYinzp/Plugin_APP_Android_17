package com.zpyin.tools.plugin.knowledge_map

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

/** An answer for the page view: what a web server for the atlas would send. */
internal class Reply(val type: String, val body: InputStream)

/**
 * Serves the imported files to the page view under a made-up address that never reaches the network (the host
 * has no INTERNET permission). Lesson pages get [css] and [js] added, which take away the page's own bars.
 */
internal class Pages(private val root: File, private val css: String, private val js: String, private val mathjax: String) {
    /** Null if there is nothing at [url]; the caller answers 404, also for web fonts and other outside files. */
    fun reply(url: String): Reply? {
        if (url.startsWith("https://cdnjs.cloudflare.com/ajax/libs/mathjax/")) return Reply("text/javascript", mathjax.byteInputStream())
        val path = path(url) ?: return null
        val base = root.canonicalFile
        val file = File(base, path).canonicalFile
        if (!file.startsWith(base) || !file.isFile) return null
        val type = TYPES[file.extension.lowercase()] ?: return null
        if (type != "text/html" || path.startsWith("_km/")) return Reply(type, file.inputStream())
        val html = file.readText()
        val end = html.lastIndexOf("</body>").let { if (it < 0) html.length else it }
        val head = html.indexOf("</head>").let { if (it < 0) 0 else it }
        val page = buildString(html.length + css.length + js.length + 64) {
            append(html, 0, head).append("<style>").append(css).append("</style>")
            append(html, head, end).append("<script>").append(js).append("</script>").append(html, end, html.length)
        }
        return Reply(type, ByteArrayInputStream(page.encodeToByteArray()))
    }

    companion object {
        private const val ORIGIN = "https://appassets.androidplatform.net/" // reserved for this use, never on the internet
        private val TYPES = mapOf(
            "html" to "text/html", "js" to "text/javascript", "css" to "text/css", "json" to "application/json",
            "woff2" to "font/woff2", "woff" to "font/woff", "ttf" to "font/ttf", "svg" to "image/svg+xml",
            "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif", "webp" to "image/webp",
            "mp4" to "video/mp4",
        )

        fun url(path: String, lang: Lang, dark: Boolean) = "$ORIGIN$path?lang=${lang.id}&theme=${if (dark) "dark" else "light"}"

        /** The file inside the atlas that [url] stands for, or null if it is somewhere else. */
        fun path(url: String): String? =
            if (url.startsWith(ORIGIN)) java.net.URLDecoder.decode(url.removePrefix(ORIGIN).substringBefore('#').substringBefore('?').replace("+", "%2B"), "UTF-8") else null
    }
}
