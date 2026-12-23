package com.zpyin.tools.plugin.colab

import java.net.URI
import java.net.URLDecoder

/** Pages of the official site. */
internal object Pages {
    const val HOME = "https://colab.research.google.com/"
    const val NEW = "https://colab.research.google.com/#create=true"
    const val GITHUB = "https://colab.research.google.com/github/"
    const val PLANS = "https://colab.research.google.com/signup"
}

/** A saved notebook; [url] always points at colab.research.google.com. */
internal data class Notebook(val url: String, val title: String, val openedAt: Long) {
    /** Where the notebook lives, for the second line of a row. */
    val source: String
        get() {
            val path = url.removePrefix(Pages.HOME).substringBefore('?').substringBefore('#')
            return when {
                path.startsWith("github/") -> "GitHub · " + path.split('/').drop(1).take(2).joinToString("/")
                path.startsWith("gist/") -> "GitHub Gist"
                path.startsWith("drive/") -> "Google Drive"
                else -> "Colab"
            }
        }
}

/** Turns a pasted Colab, Drive or GitHub link into the Colab address of that notebook; null if it is none of these. */
internal fun colabUrl(input: String): String? {
    val uri = runCatching { URI(input.trim()) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() != "https" || uri.rawUserInfo != null || uri.port != -1) return null
    val path = uri.rawPath.orEmpty().trim('/')
    val parts = path.split('/')
    return when (uri.host?.lowercase()) {
        "colab.research.google.com" -> {
            // Keep the query and fragment: they carry shared-link keys and the cell to scroll to.
            val rest = path + (uri.rawQuery?.let { "?$it" } ?: "") + (uri.rawFragment?.let { "#$it" } ?: "")
            (Pages.HOME + rest).takeIf { parts[0] in setOf("drive", "github", "gist", "notebooks") && parts.size > 1 || "fileId=" in uri.rawFragment.orEmpty() }
        }
        "drive.google.com" -> {
            val id = if (parts.size >= 3 && parts[0] == "file" && parts[1] == "d") parts[2]
            else uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("id=") }?.removePrefix("id=")
            id?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{10,}")) }?.let { Pages.HOME + "drive/" + it }
        }
        "github.com", "www.github.com" ->
            (Pages.HOME + "github/" + path).takeIf { parts.size >= 5 && parts[2] == "blob" && path.endsWith(".ipynb") }
        else -> null
    }
}

/** A readable name taken from the link, or null when it only holds an ID. */
internal fun suggestedTitle(url: String): String? {
    val last = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
    if (!last.endsWith(".ipynb")) return null
    return runCatching { URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last).removeSuffix(".ipynb").ifBlank { null }
}

/** One notebook per line: time, address, title. */
internal fun encode(list: List<Notebook>): String =
    list.joinToString("\n") { "${it.openedAt}\t${it.url}\t${it.title.replace(Regex("\\s+"), " ").trim()}" }

internal fun decode(text: String): List<Notebook> = text.lines().mapNotNull { line ->
    val f = line.split('\t', limit = 3)
    val time = f[0].toLongOrNull()
    if (f.size < 3 || time == null || !f[1].startsWith(Pages.HOME)) null else Notebook(f[1], f[2], time)
}.distinctBy { it.url }
