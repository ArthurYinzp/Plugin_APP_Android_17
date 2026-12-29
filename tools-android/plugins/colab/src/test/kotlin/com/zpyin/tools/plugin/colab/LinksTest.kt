package com.zpyin.tools.plugin.colab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinksTest {
    private val home = "https://colab.research.google.com/"

    @Test
    fun acceptsNotebookLinks() {
        assertEquals("${home}drive/1AbCdEfGhIjK?usp=sharing#scrollTo=x1", colabUrl(" ${home}drive/1AbCdEfGhIjK?usp=sharing#scrollTo=x1\n"))
        assertEquals("${home}drive/1AbCdEfGhIjK", colabUrl("https://drive.google.com/file/d/1AbCdEfGhIjK/view?usp=drive_link"))
        assertEquals("${home}drive/1AbCdEfGhIjK", colabUrl("https://drive.google.com/open?usp=x&id=1AbCdEfGhIjK"))
        assertEquals("${home}github/a/b/blob/main/x%20y.ipynb", colabUrl("https://github.com/a/b/blob/main/x%20y.ipynb"))
        assertEquals("${home}notebooks/intro.ipynb", colabUrl("${home}notebooks/intro.ipynb"))
        assertEquals("$home#fileId=abc", colabUrl("$home#fileId=abc"))
    }

    @Test
    fun rejectsEverythingElse() {
        listOf(
            "", "hello", home, "http://colab.research.google.com/drive/1AbCdEfGhIjK", "javascript:alert(1)",
            "https://colab.research.google.com.evil.example/drive/1AbCdEfGhIjK",
            "https://colab.research.google.com@evil.example/drive/1AbCdEfGhIjK",
            "https://github.com/a/b", "https://github.com/a/b/blob/main/x.py", "https://drive.google.com/drive/my-drive",
        ).forEach { assertNull(it, colabUrl(it)) }
    }

    @Test
    fun titlesAndSources() {
        assertEquals("x y", suggestedTitle("${home}github/a/b/blob/main/x%20y.ipynb"))
        assertEquals("c++", suggestedTitle("${home}github/a/b/blob/main/c++.ipynb"))
        assertNull(suggestedTitle("${home}drive/1AbCdEfGhIjK"))
        assertEquals("GitHub · a/b", Notebook("${home}github/a/b/blob/main/x.ipynb", "", 0).source)
        assertEquals("Google Drive", Notebook("${home}drive/1", "", 0).source)
    }

    @Test
    fun savedListRoundTrips() {
        val list = listOf(Notebook("${home}drive/1", "实验 1", 5), Notebook("${home}drive/2", "b", 3))
        assertEquals(list, decode(encode(list)))
        assertEquals("a b", decode(encode(listOf(Notebook("${home}drive/1", "a\t\nb", 1)))).single().title)
        assertEquals(emptyList<Notebook>(), decode(""))
        assertEquals(1, decode("broken\n1\thttps://evil.example/\tx\n2\t${home}drive/1\tok").size)
    }
}
