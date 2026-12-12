package com.verbatim.recorder.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.verbatim.recorder.audio.AudioFormatType
import com.verbatim.recorder.audio.Codec
import com.verbatim.recorder.audio.PcmMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class Bookmark(val ms: Long, val label: String = "")

@Serializable
data class TranscriptSegment(val startMs: Long, val endMs: Long, val text: String, val speaker: Int = -1)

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
    val tags: List<String> = emptyList(),
    val color: Int = 0,
    val bookmarks: List<Bookmark> = emptyList(),
    val transcript: String? = null,
    val segments: List<TranscriptSegment> = emptyList(),
    val speakerNames: Map<Int, String> = emptyMap(),
    val summary: List<String> = emptyList(),
    val actionItems: List<String> = emptyList(),
    val keywords: List<String> = emptyList(),
    val driveFileId: String? = null,
    /** True once the user names it: smart titles never overwrite a name you chose. */
    val titleEdited: Boolean = false,
    val trashedAt: Long? = null,
) {
    val extension: String get() = fileName.substringAfterLast('.', format.ext)

    fun speakerName(s: Int): String = speakerNames[s] ?: "Speaker ${s + 1}"

    fun matches(q: String): Boolean =
        listOf(title, notes, folder, preset, transcript.orEmpty(), tags.joinToString(" "), summary.joinToString(" "), actionItems.joinToString(" "))
            .any { it.contains(q, ignoreCase = true) }
}

/** Colour labels (index 0 = none). */
val LABEL_COLORS = listOf(0x00000000L, 0xFFFF5A5F, 0xFFFFB547, 0xFF5BD69B, 0xFF8AB4FF, 0xFFC792EA, 0xFF9AA0AA).map { it.toInt() }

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

    /** Called whenever a recording is added (cloud backup hooks in here). */
    var onAdded: ((Recording) -> Unit)? = null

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
        runCatching { onAdded?.invoke(r) }
    }

    @Synchronized
    fun update(id: String, transform: (Recording) -> Recording) {
        val list = _items.value.map { if (it.id == id) transform(it) else it }
        persist(list); _items.value = list
    }

    @Synchronized
    fun updateMany(ids: Set<String>, transform: (Recording) -> Recording) {
        val list = _items.value.map { if (it.id in ids) transform(it) else it }
        persist(list); _items.value = list
    }

    fun trash(id: String) = update(id) { it.copy(trashedAt = System.currentTimeMillis()) }
    fun trashMany(ids: Set<String>) = updateMany(ids) { it.copy(trashedAt = System.currentTimeMillis()) }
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

    fun tags(): List<String> =
        _items.value.filter { it.trashedAt == null }.flatMap { it.tags }.distinct().sorted()

    fun storageBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    /**
     * Keeps only [ranges] of the recording (trim = one range, cut = two). Bookmarks and
     * transcript timestamps are shifted to match the new timeline.
     */
    fun edit(r: Recording, ranges: List<LongRange>) {
        val tmp = File(context.cacheDir, "edit").apply { mkdirs() }
        val outFormatGuess = if (r.format.encodable) r.format else AudioFormatType.M4A
        val stamp = System.currentTimeMillis()
        val out = File(dir, "${r.id}_$stamp.${outFormatGuess.ext}")
        val old = file(r)
        val res = try {
            Codec.keepRanges(old, out, r.format, r.bitrateKbps, ranges, tmp)
        } catch (e: Exception) {
            out.delete(); throw e
        }
        val finalFile = if (res.format.ext != out.extension) File(dir, "${r.id}_$stamp.${res.format.ext}").also { out.renameTo(it) } else out
        savePeaks(r.id, res.peaks)

        fun remap(ms: Long): Long? {
            var offset = 0L
            for (rg in ranges) {
                if (ms in rg) return offset + (ms - rg.first)
                offset += rg.last - rg.first
            }
            return null
        }
        update(r.id) {
            it.copy(
                fileName = finalFile.name,
                format = res.format,
                durationMs = res.durationMs,
                sizeBytes = finalFile.length(),
                sampleRate = res.rate,
                channels = res.channels,
                bookmarks = it.bookmarks.mapNotNull { b -> remap(b.ms)?.let { m -> b.copy(ms = m) } },
                segments = it.segments.mapNotNull { s ->
                    val st = remap(s.startMs) ?: return@mapNotNull null
                    s.copy(startMs = st, endMs = remap(s.endMs) ?: (st + (s.endMs - s.startMs)))
                },
                driveFileId = null,
            )
        }
        old.delete()
    }

    /** Copies an audio file from another app into the library. */
    fun importUri(uri: Uri): Recording {
        val resolver = context.contentResolver
        var name = "Imported audio"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.let { name = it }
        }
        val ext = name.substringAfterLast('.', "").lowercase().ifBlank {
            resolver.getType(uri)?.substringAfter('/')?.let { if (it == "mpeg") "mp3" else it } ?: "audio"
        }
        val id = "imp_" + System.currentTimeMillis()
        val dest = File(dir, "$id.$ext")
        resolver.openInputStream(uri)?.use { ins -> dest.outputStream().use { ins.copyTo(it) } }
            ?: throw IllegalStateException("Couldn't read the file")
        return importFile(dest, id, name.substringBeforeLast('.'), "Imported")
    }

    /** Registers a file already placed in [dir] (imports and watch recordings). */
    fun importFile(dest: File, id: String, title: String, preset: String): Recording {
        val tmpPcm = File(context.cacheDir, "import_$id.pcm")
        var durationMs = 0L
        var rate = 0
        var channels = 1
        var peaks = ByteArray(0)
        try {
            val info = Codec.decode(dest, tmpPcm)
            rate = info.rate; channels = info.channels
            durationMs = PcmMath.durationMs(tmpPcm.length(), rate, channels)
            peaks = PcmMath.computePeaks(tmpPcm, rate, channels)
        } catch (e: Exception) {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(dest.absolutePath)
                durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                rate = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() ?: 0
            } catch (_: Exception) {
                dest.delete()
                throw IllegalArgumentException("That file isn't audio Android can play")
            } finally {
                mmr.release()
            }
        } finally {
            tmpPcm.delete()
        }
        savePeaks(id, peaks)
        val rec = Recording(
            id = id,
            title = title.ifBlank { "Imported audio" },
            fileName = dest.name,
            format = AudioFormatType.fromExtension(dest.extension),
            durationMs = durationMs,
            createdAt = System.currentTimeMillis(),
            sizeBytes = dest.length(),
            sampleRate = rate,
            channels = channels,
            preset = preset,
            titleEdited = preset == "Imported",
        )
        add(rec)
        return rec
    }

    /** Copies a recording to the shared Recordings/Verbatim folder (survives uninstall). */
    fun exportToSharedStorage(r: Recording): Uri? {
        val resolver = context.contentResolver
        val relPath = if (Build.VERSION.SDK_INT >= 31) Environment.DIRECTORY_RECORDINGS + "/Verbatim"
        else Environment.DIRECTORY_MUSIC + "/Verbatim"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName(r.title) + "." + r.extension)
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

    /** Saves any generated file (PDF, DOCX, TXT…) to Downloads/Verbatim. */
    fun saveToDownloads(file: File, mime: String): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Verbatim")
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
        return uri
    }

    fun shareDir(): File = File(context.cacheDir, "share").apply { mkdirs() }

    fun uriFor(f: File): Uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)

    /** Shares copies named after the recordings' titles, not their internal ids. */
    fun shareIntent(recs: List<Recording>): Intent {
        val dir = shareDir().apply { listFiles()?.forEach { it.delete() } }
        val used = mutableSetOf<String>()
        val uris = ArrayList(recs.map { r ->
            var base = safeName(r.title)
            var n = 2
            while (!used.add(base)) base = safeName(r.title) + " ($n)".also { n++ }
            val copy = File(dir, base + "." + r.extension)
            file(r).copyTo(copy, overwrite = true)
            uriFor(copy)
        })
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).setType(recs[0].format.mime).putExtra(Intent.EXTRA_STREAM, uris[0]).putExtra(Intent.EXTRA_SUBJECT, recs[0].title)
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).setType("audio/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, if (uris.size == 1) "Share recording" else "Share ${uris.size} recordings")
    }

    fun shareIntent(r: Recording): Intent = shareIntent(listOf(r))

    companion object {
        fun safeName(s: String) =
            s.replace(Regex("[^\\p{L}\\p{N} ._-]"), " ").replace(Regex("\\s+"), " ").trim().take(80).ifBlank { "Recording" }
    }
}
