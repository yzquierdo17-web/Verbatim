package com.verbatim.recorder.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.verbatim.recorder.audio.AudioFormatType
import com.verbatim.recorder.audio.Codec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class Bookmark(val ms: Long, val label: String = "")

@Serializable
data class Recording(
    val id: String,
    val title: String,
    val fileName: String,
    val format: AudioFormatType,
    val durationMs: Long,
    val createdAt: Long,
    val sizeBytes: Long,
    val sampleRate: Int,
    val channels: Int,
    val bitrateKbps: Int = 0,
    val preset: String = "",
    val folder: String = "",
    val starred: Boolean = false,
    val notes: String = "",
    val bookmarks: List<Bookmark> = emptyList(),
    val transcript: String? = null,
    val trashedAt: Long? = null,
) {
    fun matches(q: String): Boolean =
        listOf(title, notes, folder, preset, transcript.orEmpty()).any { it.contains(q, ignoreCase = true) }
}

/**
 * The recording library: audio files in app storage, metadata in one JSON index
 * (written atomically), waveform peaks in small side files. Deletes go to a 30-day
 * trash first, and new recordings are also copied to the phone's Recordings folder,
 * so nothing ever silently disappears.
 */
class Library(private val context: Context) {
    val dir = File(context.filesDir, "recordings").apply { mkdirs() }
    val partialDir = File(context.filesDir, "partial").apply { mkdirs() }
    private val peaksDir = File(context.filesDir, "peaks").apply { mkdirs() }
    private val indexFile = File(context.filesDir, "library.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listSerializer = ListSerializer(Recording.serializer())

    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Recording>> = _items

    private fun load(): List<Recording> =
        if (!indexFile.exists()) emptyList()
        else runCatching { json.decodeFromString(listSerializer, indexFile.readText()) }
            .getOrElse {
                // Never lose the index: keep the unreadable copy for manual recovery
                indexFile.copyTo(File(context.filesDir, "library.broken.json"), overwrite = true)
                emptyList()
            }

    private fun persist(list: List<Recording>) {
        val tmp = File(context.filesDir, "library.json.tmp")
        tmp.writeText(json.encodeToString(listSerializer, list))
        tmp.renameTo(indexFile)
    }

    fun get(id: String): Recording? = _items.value.firstOrNull { it.id == id }
    fun file(r: Recording) = File(dir, r.fileName)
    fun peaks(id: String): ByteArray? = File(peaksDir, "$id.bin").takeIf { it.exists() }?.readBytes()
    fun savePeaks(id: String, bytes: ByteArray) = File(peaksDir, "$id.bin").writeBytes(bytes)

    @Synchronized
    fun add(r: Recording) {
        val list = _items.value + r
        persist(list); _items.value = list
    }

    @Synchronized
    fun update(id: String, transform: (Recording) -> Recording) {
        val list = _items.value.map { if (it.id == id) transform(it) else it }
        persist(list); _items.value = list
    }

    fun trash(id: String) = update(id) { it.copy(trashedAt = System.currentTimeMillis()) }
    fun restore(id: String) = update(id) { it.copy(trashedAt = null) }

    @Synchronized
    fun deleteForever(id: String) {
        val r = get(id) ?: return
        file(r).delete()
        File(peaksDir, "$id.bin").delete()
        val list = _items.value.filterNot { it.id == id }
        persist(list); _items.value = list
    }

    fun emptyTrash() = _items.value.filter { it.trashedAt != null }.forEach { deleteForever(it.id) }

    fun purgeTrash(maxAgeMs: Long = 30L * 24 * 3600 * 1000) {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        _items.value.filter { (it.trashedAt ?: Long.MAX_VALUE) < cutoff }.forEach { deleteForever(it.id) }
    }

    fun folders(): List<String> =
        _items.value.filter { it.trashedAt == null }.map { it.folder }.filter { it.isNotBlank() }.distinct().sorted()

    fun storageBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    fun trim(r: Recording, startMs: Long, endMs: Long) {
        val tmp = File(context.cacheDir, "trim").apply { mkdirs() }
        val newName = "${r.id}_${System.currentTimeMillis()}.${r.format.ext}"
        val out = File(dir, newName)
        val old = file(r)
        val res = try {
            Codec.trim(old, out, r.format, r.bitrateKbps, startMs, endMs, tmp)
        } catch (e: Exception) {
            out.delete(); throw e
        }
        savePeaks(r.id, res.peaks)
        update(r.id) {
            it.copy(
                fileName = newName,
                durationMs = res.durationMs,
                sizeBytes = out.length(),
                sampleRate = res.rate,
                channels = res.channels,
                bookmarks = it.bookmarks.filter { b -> b.ms in startMs..endMs }.map { b -> b.copy(ms = b.ms - startMs) },
            )
        }
        old.delete()
    }

    /** Copies a recording to the shared Recordings/Verbatim folder (survives uninstall). */
    fun exportToSharedStorage(r: Recording): Uri? {
        val resolver = context.contentResolver
        val relPath = if (Build.VERSION.SDK_INT >= 31) Environment.DIRECTORY_RECORDINGS + "/Verbatim"
        else Environment.DIRECTORY_MUSIC + "/Verbatim"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName(r.title) + "." + r.format.ext)
            put(MediaStore.MediaColumns.MIME_TYPE, r.format.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { out -> file(r).inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    /** Shares a copy named after the recording's title, not its internal id. */
    fun shareIntent(r: Recording): Intent {
        val shareDir = File(context.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val copy = File(shareDir, safeName(r.title) + "." + r.format.ext)
        file(r).copyTo(copy, overwrite = true)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", copy)
        val send = Intent(Intent.ACTION_SEND)
            .setType(r.format.mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, r.title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, "Share recording")
    }

    private fun safeName(s: String) =
        s.replace(Regex("[^\\p{L}\\p{N} ._-]"), " ").replace(Regex("\\s+"), " ").trim().take(80).ifBlank { "Recording" }
}
