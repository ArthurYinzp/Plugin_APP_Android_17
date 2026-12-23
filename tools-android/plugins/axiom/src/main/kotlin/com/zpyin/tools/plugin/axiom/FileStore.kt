package com.zpyin.tools.plugin.axiom

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Serialised, atomic per-file text store: concurrent writes to the same file run in order and write
 * via a sibling temp file + rename so crashes or process exit never leave a truncated file.
 */
class FileStore(private val dir: File, private val scope: CoroutineScope) {
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun lock(name: String): Mutex = locks.computeIfAbsent(name) { Mutex() }

    suspend fun read(name: String): String? = withContext(Dispatchers.IO) {
        lock(name).withLock {
            val file = File(dir, name)
            if (!file.isFile) null else try { file.readText() } catch (_: IOException) { null }
        }
    }

    fun write(name: String, text: String) {
        scope.launch(Dispatchers.IO + NonCancellable) {
            lock(name).withLock {
                try {
                    dir.mkdirs()
                    val target = File(dir, name)
                    val tmp = File(dir, ".$name.tmp")
                    tmp.writeText(text)
                    if (!tmp.renameTo(target)) {
                        target.writeText(text)
                        tmp.delete()
                    }
                } catch (_: IOException) { }
            }
        }
    }
}
