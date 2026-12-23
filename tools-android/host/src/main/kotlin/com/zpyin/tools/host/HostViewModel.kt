package com.zpyin.tools.host

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zpyin.tools.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class HostViewModel(app: Application) : AndroidViewModel(app) {
    private val store = PluginStore(app)
    private val backup = PluginBackup(app, store)
    private var busyCount = 0

    private val _state = MutableStateFlow(HostState())
    val state: StateFlow<HostState> = _state.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    /** Called on resume: imports new dropins (debug aid), then re-reads the list. */
    fun refresh() = work(busy = false) {
        store.importDropins().forEach { say(it.second) }
        (store.takeCrash() ?: store.takeNativeCrash())?.let { (id, trace) ->
            val label = store.readLabel(id)
            _state.update { it.copy(crash = label to trace) }
        }
    }

    fun crashSeen() = _state.update { it.copy(crash = null) }

    fun import(uri: Uri) = work(busy = true) { say(store.import(uri).second) }

    fun remove(p: PluginInfo) = work(busy = true) {
        val gone = store.remove(p.id)
        say(text(if (gone) R.string.uninstalled else R.string.remove_failed, p.label))
    }

    /** Writes all plugins and their data to [uri]. */
    fun backup(uri: Uri) = work(busy = true) { say(backup.export(uri)) }

    /** Imports the plugins in the backup at [uri] and replaces their data. */
    fun restore(uri: Uri) = work(busy = true) { say(backup.restore(uri)) }

    fun say(message: String) { _messages.trySend(message) }

    private fun text(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    /** Runs [block] then re-reads the list, serialized by [io]; the busy counter stays accurate across queued ops. */
    private fun work(busy: Boolean, block: () -> Unit) {
        if (busy) {
            busyCount++
            _state.update { it.copy(busy = true) }
        }
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    io.withLock {
                        runCatching(block).onFailure { e ->
                            say(text(R.string.operation_failed, e.message ?: e.javaClass.simpleName))
                        }
                        store.list()
                    }
                }
                _state.update { it.copy(plugins = list, loaded = true) }
            } finally {
                if (busy) {
                    busyCount = (busyCount - 1).coerceAtLeast(0)
                    _state.update { it.copy(busy = busyCount > 0, loaded = true) }
                }
            }
        }
    }

    private companion object {
        /** Import, remove, backup and scan run one at a time, also when a closed screen's work is still finishing. */
        val io = Mutex()
    }
}
