package com.zpyin.tools.plugin.fx_991cw

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger

/** The one text file with everything that stays when the calculator is closed. */
class FileStore(private val dir: File, private val scope: CoroutineScope) {
    private val lock = Mutex()

    suspend fun read(): String? = withContext(Dispatchers.IO) {
        lock.withLock { try { File(dir, NAME).takeIf { it.isFile }?.readText() } catch (_: IOException) { null } }
    }

    /**
     * Starts at once on the caller's thread, so writes queue in call order. The coroutine stays a child of
     * [scope] and only its body is NonCancellable: the host waits for the scope before ending the process.
     */
    fun write(text: String) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { lock.withLock { withContext(Dispatchers.IO) { replace(text) } } }
        }
    }

    private fun replace(text: String) {
        try {
            dir.mkdirs()
            val target = File(dir, NAME); val tmp = File(dir, ".$NAME.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(target)) { target.writeText(text); tmp.delete() }
        } catch (_: IOException) { }
    }

    private companion object { const val NAME = "calculator.txt" }
}

/** Turns what a [Machine] remembers into text, one "name<tab>value" to a line, and back. */
object Memo {
    fun write(m: Machine): String = buildString {
        fun line(k: String, v: String) { append(k).append('\t').append(v).append('\n') }
        line("app", m.app.name)
        m.set.write().forEach { (k, v) -> line("set.$k", v) }
        m.vars.toSortedMap().forEach { (k, v) -> line("var.$k", real(v.re) + (if (v.isReal) "" else " " + real(v.im))) }
        m.defined.toSortedMap().forEach { (k, v) -> line("def.$k", RowText.write(v)) }
        m.memory.params.toSortedMap().forEach { (k, v) -> line("dist.$k", real(v)) }
        m.memory.mats.toSortedMap().forEach { (k, v) -> line("mat.$k", "${v.rows} ${v.cols} ${v.vector} " + v.a.joinToString(" ", transform = ::real)) }
    }

    /** Lines that cannot be read are left out. */
    fun read(m: Machine, text: String) {
        val all = text.lines().mapNotNull { l -> l.indexOf('\t').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1) } }
        m.set.read(all.filter { it.first.startsWith("set.") }.associate { it.first.drop(4) to it.second })
        var app: App? = null
        for ((k, v) in all) try {
            val name = k.substringAfter('.')
            when (k.substringBefore('.')) {
                "app" -> app = App.entries.find { it.name == v }
                "var" -> v.split(' ').map(::real).let { m.vars[name] = if (it.size > 1) Num(it[0], it[1]) else Num(it[0]) }
                "def" -> m.defined[name] = RowText.read(v)
                "dist" -> m.memory.params[name] = real(v)
                "mat" -> v.split(' ').let { p ->
                    val r = p[0].toInt(); val c = p[1].toInt(); val a = p.drop(3).map(::real)
                    if (r in 1..4 && c in 1..4 && a.size == r * c) m.memory.mats[name] = Mat(r, c, a, p[2] == "true")
                }
            }
        } catch (_: RuntimeException) { }
        app?.let { m.app = it; m.open(it) }
    }

    /** The exact form "p2:1/3+5:2" (terms root:quotient, p for a multiple of π) or the digits. */
    private fun real(r: Real): String = r.ex?.let { e -> (if (e.pi) "p" else "x") + e.terms.entries.joinToString("+") { "${it.key}:${it.value}" } } ?: r.v.toString()

    private fun real(s: String): Real {
        if (s[0] != 'p' && s[0] != 'x') return Real.approx(BigDecimal(s))
        val t = s.drop(1).split('+').filter { it.isNotEmpty() }.map { it.substringBefore(':').toInt() to rat(it.substringAfter(':')) }
        return Real.of(when {
            t.isEmpty() -> Exact.ZERO
            s[0] == 'p' -> Exact.pi(t[0].second)
            t.size == 1 -> Exact.of(t[0].second, t[0].first)
            else -> Exact.of(t[0].second, t[0].first, t[1].second, t[1].first)
        })
    }
    private fun rat(s: String) = Rat.of(BigInteger(s.substringBefore('/')), BigInteger(s.substringAfter('/', "1")))
}
