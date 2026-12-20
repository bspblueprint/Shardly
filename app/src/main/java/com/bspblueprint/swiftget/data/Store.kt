package com.bspblueprint.swiftget.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The download list and settings, kept in one small JSON file in the app's private storage.
 * Every change goes through [update]/[edit]; the file is written at most once a second, and
 * straight away with [flush].
 */
class Store(private val dir: File, private val scope: CoroutineScope) {
    @Serializable
    private data class Saved(
        val items: List<DownloadItem> = emptyList(),
        val settings: AppSettings = AppSettings(),
        val nextId: Long = 1L,
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file = File(dir, "downloads.json")
    private val lock = Any()

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private var nextId = 1L
    private var saveJob: Job? = null

    init {
        val saved = runCatching { json.decodeFromString<Saved>(file.readText()) }.getOrNull()
            ?: runCatching { json.decodeFromString<Saved>(File(dir, "downloads.json.bak").readText()) }.getOrNull()
            ?: Saved()
        _items.value = saved.items
        _settings.value = saved.settings
        nextId = maxOf(saved.nextId, (saved.items.maxOfOrNull { it.id } ?: 0L) + 1)
    }

    fun get(id: Long): DownloadItem? = _items.value.firstOrNull { it.id == id }

    /** Adds a new item; [make] gets the new id. */
    fun add(make: (Long) -> DownloadItem): DownloadItem = synchronized(lock) {
        val item = make(nextId++)
        _items.value = listOf(item) + _items.value
        item
    }.also { flush() }

    /** Changes one item. Returns the new item, or null if it's gone (deleted meanwhile). */
    fun update(id: Long, change: (DownloadItem) -> DownloadItem): DownloadItem? {
        var out: DownloadItem? = null
        synchronized(lock) {
            _items.value = _items.value.map { if (it.id == id) change(it).also { n -> out = n } else it }
        }
        scheduleSave()
        return out
    }

    fun remove(id: Long) {
        synchronized(lock) { _items.value = _items.value.filterNot { it.id == id } }
        flush()
    }

    fun editSettings(change: (AppSettings) -> AppSettings) {
        synchronized(lock) { _settings.value = change(_settings.value) }
        flush()
    }

    private fun scheduleSave() {
        if (saveJob?.isActive == true) return
        saveJob = scope.launch(Dispatchers.IO) {
            delay(1000)
            write()
        }
    }

    fun flush() {
        scope.launch(Dispatchers.IO) { write() }
    }

    /** Writes to a temp file first, so a crash mid-write never leaves a broken list. */
    @Synchronized
    fun write() {
        val text = synchronized(lock) { json.encodeToString(Saved(_items.value, _settings.value, nextId)) }
        runCatching {
            val tmp = File(dir, "downloads.json.tmp")
            tmp.writeText(text)
            if (file.exists()) file.copyTo(File(dir, "downloads.json.bak"), overwrite = true)
            if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
        }
    }
}
