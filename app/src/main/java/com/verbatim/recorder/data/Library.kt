package com.verbatim.recorder.data

import com.verbatim.recorder.S
import com.verbatim.recorder.R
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
    /** Hidden from the library until unlocked with fingerprint/PIN. */
    val isPrivate: Boolean = false,
    /** Translated transcript lines by language tag (aligned with [segments]). */
    val translations: Map<String, List<String>> = emptyMap(),
    /** Calendar attendees when recorded in meeting mode: suggested speaker names. */
    val attendees: List<String> = emptyList(),
    val folderBackedUp: Boolean = false,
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

    private val db = VerbatimDb.open(context)
    private val dao = db.recordings()
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()

    private val _items = MutableStateFlow<List<Recording>>(emptyList())
    val items: StateFlow<List<Recording>> = _items
    private val loadedLatch = java.util.concurrent.CountDownLatch(1)

    init {
        // Load off the main thread so the app opens instantly; edits made meanwhile are kept
        kotlin.concurrent.thread(name = "verbatim-library-load") {
            val loaded = runCatching { load() }.getOrDefault(emptyList())
            synchronized(this) {
                val early = _items.value
                _items.value = loaded.filter { l -> early.none { it.id == l.id } } + early
            }
            loadedLatch.countDown()
        }
    }

    /** Blocks (off the main thread) until the library has loaded. */
    fun awaitLoaded() { loadedLatch.await(10, java.util.concurrent.TimeUnit.SECONDS) }

    /** Called whenever a recording is added (cloud backup hooks in here). */
    var onAdded: ((Recording) -> Unit)? = null

    private fun load(): List<Recording> {
        // One-time move from the old single-file index
        if (indexFile.exists() && dao.count() == 0) {
            runCatching {
                val old = json.decodeFromString(listSerializer, indexFile.readText())
                dao.upsert(old.map { row(it) })
                indexFile.renameTo(File(context.filesDir, "library.migrated.json"))
            }.onFailure {
                indexFile.copyTo(File(context.filesDir, "library.broken.json"), overwrite = true)
            }
        }
        return dao.allJson().mapNotNull { runCatching { json.decodeFromString(Recording.serializer(), it) }.getOrNull() }
    }

    private fun row(r: Recording) = RecordingRow(r.id, json.encodeToString(Recording.serializer(), r), r.createdAt)

    private fun save(changed: List<Recording>) {
        if (changed.isEmpty()) return
        val rows = changed.map { row(it) }
        writer.execute { runCatching { dao.upsert(rows) } }
    }

    private fun remove(id: String) = writer.execute { runCatching { dao.delete(id) } }

    // --- Undo for trim/cut: keep the original file for this session ---------------------
    private data class EditUndo(val before: Recording, val backup: File, val peaks: ByteArray?)
    private val editUndo = HashMap<String, EditUndo>()
    private val undoDir = File(context.cacheDir, "undo").apply { deleteRecursively(); mkdirs() }

    fun canUndoEdit(id: String) = editUndo.containsKey(id)

    @Synchronized
    fun undoEdit(id: String): Boolean {
        val u = editUndo.remove(id) ?: return false
        val current = get(id) ?: return false
        if (!u.backup.exists()) return false
        file(current).delete()
        u.backup.renameTo(File(dir, u.before.fileName)) || run { u.backup.copyTo(File(dir, u.before.fileName), true); u.backup.delete(); true }
        u.peaks?.let { savePeaks(id, it) }
        update(id) { now -> u.before.copy(notes = now.notes, tags = now.tags, title = now.title, starred = now.starred, folder = now.folder) }
        return true
    }

    /** Noise reduction / echo reduction / levelling. The original is kept for Undo this session. */
    fun cleanUp(r: Recording, opts: com.verbatim.recorder.audio.AudioCleaner.Options, onProgress: (Float) -> Unit) {
        val tmp = File(context.cacheDir, "clean").apply { mkdirs() }
        val full = File(tmp, "full.pcm")
        val cleaned = File(tmp, "clean.pcm")
        val fmt = if (r.format.encodable) r.format else AudioFormatType.M4A
        val out = File(dir, "${r.id}_${System.currentTimeMillis()}.${fmt.ext}")
        try {
            val info = Codec.decode(file(r), full) { onProgress(it * 0.15f) }
            com.verbatim.recorder.audio.AudioCleaner.processPcm(full, cleaned, info.rate, info.channels, opts) { onProgress(0.15f + it * 0.7f) }
            full.delete()
            val useFmt = if (fmt == AudioFormatType.OPUS && info.rate !in com.verbatim.recorder.audio.RecordingConfig.OPUS_RATES) AudioFormatType.M4A else fmt
            val target = if (useFmt != fmt) File(dir, out.nameWithoutExtension + "." + useFmt.ext) else out
            Codec.encode(cleaned, target, info.rate, info.channels, useFmt, if (r.bitrateKbps > 0) r.bitrateKbps else 128) { onProgress(0.85f + it * 0.15f) }
            if (!Codec.isPlayable(target)) throw IllegalStateException(S(R.string.cleaned_file_failed_validation))
            val peaksNew = PcmMath.computePeaks(cleaned, info.rate, info.channels)
            val old = file(r)
            val backup = File(undoDir, "${r.id}.${old.extension}")
            val oldPeaks = peaks(r.id)
            editUndo.remove(r.id)?.backup?.delete()
            val backedUp = old.renameTo(backup) || runCatching { old.copyTo(backup, true); old.delete(); true }.getOrDefault(false)
            if (backedUp) editUndo[r.id] = EditUndo(r, backup, oldPeaks)
            savePeaks(r.id, peaksNew)
            update(r.id) { it.copy(fileName = target.name, format = useFmt, sizeBytes = target.length(), driveFileId = null) }
            if (!backedUp) old.delete()
        } catch (e: Exception) {
            out.delete(); throw e
        } finally {
            full.delete(); cleaned.delete()
        }
    }

    /** Re-encodes a recording into another format (e.g. shrink WAV to M4A). */
    fun convert(r: Recording, target: com.verbatim.recorder.audio.AudioFormatType, bitrateKbps: Int = 128) {
        val tmp = File(context.cacheDir, "convert_${r.id}.pcm")
        val out = File(dir, "${r.id}_${System.currentTimeMillis()}.${target.ext}")
        try {
            val info = Codec.decode(file(r), tmp)
            var rate = info.rate
            val fmt = if (target == com.verbatim.recorder.audio.AudioFormatType.OPUS && rate !in com.verbatim.recorder.audio.RecordingConfig.OPUS_RATES) com.verbatim.recorder.audio.AudioFormatType.M4A else target
            Codec.encode(tmp, out, rate, info.channels, fmt, bitrateKbps)
            if (!Codec.isPlayable(out)) throw IllegalStateException(S(R.string.converted_file_failed_validation))
            val old = file(r)
            update(r.id) { it.copy(fileName = out.name, format = fmt, sizeBytes = out.length(), bitrateKbps = bitrateKbps, driveFileId = null) }
            old.delete()
        } catch (e: Exception) {
            out.delete(); throw e
        } finally {
            tmp.delete()
        }
    }

    /** Moves recordings older than [days] to the trash (starred ones are kept). */
    fun autoDelete(days: Int): Int {
        if (days <= 0) return 0
        val cutoff = System.currentTimeMillis() - days * 24L * 3600 * 1000
        val old = _items.value.filter { it.trashedAt == null && !it.starred && it.createdAt < cutoff }.map { it.id }.toSet()
        if (old.isNotEmpty()) trashMany(old)
        return old.size
    }

    fun get(id: String): Recording? = _items.value.firstOrNull { it.id == id }
    fun file(r: Recording) = File(dir, r.fileName)
    fun peaks(id: String): ByteArray? = File(peaksDir, "$id.bin").takeIf { it.exists() }?.readBytes()
    fun savePeaks(id: String, bytes: ByteArray) = File(peaksDir, "$id.bin").writeBytes(bytes)

    @Synchronized
    fun add(r: Recording) {
        _items.value = _items.value + r
        save(listOf(r))
        runCatching { onAdded?.invoke(r) }
    }

    @Synchronized
    fun update(id: String, transform: (Recording) -> Recording) {
        var changed: Recording? = null
        _items.value = _items.value.map { if (it.id == id) transform(it).also { n -> changed = n } else it }
        changed?.let { save(listOf(it)) }
    }

    @Synchronized
    fun updateMany(ids: Set<String>, transform: (Recording) -> Recording) {
        val changed = mutableListOf<Recording>()
        _items.value = _items.value.map { if (it.id in ids) transform(it).also { n -> changed += n } else it }
        save(changed)
    }

    fun trash(id: String) = update(id) { it.copy(trashedAt = System.currentTimeMillis()) }
    fun trashMany(ids: Set<String>) = updateMany(ids) { it.copy(trashedAt = System.currentTimeMillis()) }
    fun restore(id: String) = update(id) { it.copy(trashedAt = null) }

    @Synchronized
    fun deleteForever(id: String) {
        val r = get(id) ?: return
        file(r).delete()
        File(peaksDir, "$id.bin").delete()
        _items.value = _items.value.filterNot { it.id == id }
        remove(id)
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
        // Keep the original around so the edit can be undone this session
        val backup = File(undoDir, "${r.id}.${old.extension}")
        val oldPeaks = peaks(r.id)
        editUndo.remove(r.id)?.backup?.delete()
        val backedUp = old.renameTo(backup) || runCatching { old.copyTo(backup, true); old.delete(); true }.getOrDefault(false)
        if (backedUp) editUndo[r.id] = EditUndo(r, backup, oldPeaks)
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
                translations = emptyMap(),
            )
        }
        if (!backedUp) old.delete()
    }

    /** Copies an audio file from another app into the library. */
    fun importUri(uri: Uri): Recording = importUriDetailed(uri).first

    /** [importUri], plus the source codec when the file had to be converted. */
    fun importUriDetailed(uri: Uri): Pair<Recording, String?> {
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
            ?: throw IllegalStateException(S(R.string.couldn_t_read_the_file))
        return importFileDetailed(dest, id, name.substringBeforeLast('.'), "Imported")
    }

    /** Registers a file already placed in [dir] (imports and watch recordings). */
    fun importFile(dest: File, id: String, title: String, preset: String): Recording = importFileDetailed(dest, id, title, preset).first

    /**
     * Like [importFile], and reports the source codec if the file had to be converted.
     * Files the phone can't play itself (WMA, AIFF, ALAC, APE, AC-3, ADPCM WAV...) and the
     * audio of video files are converted once: lossless sources to FLAC, others to M4A.
     */
    fun importFileDetailed(original: File, id: String, title: String, preset: String): Pair<Recording, String?> {
        var dest = original
        var convertedFrom: String? = null
        var bitrate = 0
        val tmpPcm = File(context.cacheDir, "import_$id.pcm")
        var durationMs = 0L
        var rate = 0
        var channels = 1
        var peaks = ByteArray(0)
        try {
            val d = Codec.decodeDetailed(dest, tmpPcm)
            rate = d.rate; channels = d.channels
            val needsConversion = when (d.engine) {
                com.verbatim.recorder.audio.DecodeEngine.FFMPEG -> true
                com.verbatim.recorder.audio.DecodeEngine.OWN ->
                    com.verbatim.recorder.audio.decode.AudioDecoders.sniff(dest) != com.verbatim.recorder.audio.decode.AudioDecoders.Kind.WAV ||
                        d.codec.contains("ADPCM")
                com.verbatim.recorder.audio.DecodeEngine.ANDROID -> Codec.hasVideo(dest)
            }
            if (needsConversion && tmpPcm.length() > 0) {
                val fmt = if (d.lossless || rate > 48_000) AudioFormatType.FLAC else AudioFormatType.M4A
                if (fmt == AudioFormatType.M4A) bitrate = if (channels == 1) 96 else 160
                val out = File(dir, "$id.${fmt.ext}")
                try {
                    Codec.encode(tmpPcm, out, rate, channels, fmt, bitrate)
                    if (!Codec.isPlayable(out)) throw IllegalStateException(S(R.string.converted_file_failed_validation))
                } catch (e: Exception) {
                    out.delete(); throw e
                }
                if (dest != out) dest.delete()
                dest = out
                convertedFrom = d.codec
            }
            durationMs = PcmMath.durationMs(tmpPcm.length(), rate, channels)
            peaks = PcmMath.computePeaks(tmpPcm, rate, channels)
        } catch (e: Exception) {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(dest.absolutePath)
                durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                rate = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() ?: 0
                if (durationMs <= 0) throw IllegalArgumentException()
            } catch (_: Exception) {
                dest.delete()
                throw IllegalArgumentException(S(R.string.can_t_open_this_file), e)
            } finally {
                mmr.release()
            }
        } finally {
            tmpPcm.delete()
        }
        savePeaks(id, peaks)
        val rec = Recording(
            id = id,
            title = title.ifBlank { S(R.string.imported_audio) },
            fileName = dest.name,
            format = AudioFormatType.fromExtension(dest.extension),
            durationMs = durationMs,
            createdAt = System.currentTimeMillis(),
            sizeBytes = dest.length(),
            sampleRate = rate,
            channels = channels,
            preset = preset,
            titleEdited = preset == "Imported",
            bitrateKbps = bitrate,
        )
        add(rec)
        return rec to convertedFrom
    }

    /**
     * Android 8-9 have no scoped MediaStore paths: write into the public folder directly
     * (with storage permission) or, without it, the app's own external folder.
     */
    private fun legacySave(src: File, name: String, type: String): Uri {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        @Suppress("DEPRECATION")
        val base = if (granted) Environment.getExternalStoragePublicDirectory(type) else (context.getExternalFilesDir(type) ?: context.filesDir)
        val dir = File(base, "Verbatim").apply { mkdirs() }
        var out = File(dir, name)
        var n = 2
        while (out.exists()) out = File(dir, name.substringBeforeLast('.') + " ($n)." + name.substringAfterLast('.')).also { n++ }
        src.copyTo(out)
        android.media.MediaScannerConnection.scanFile(context, arrayOf(out.absolutePath), null, null)
        return Uri.fromFile(out)
    }

    /** Copies a recording to the shared Recordings/Verbatim folder (survives uninstall). */
    fun exportToSharedStorage(r: Recording): Uri? {
        if (Build.VERSION.SDK_INT < 29) return legacySave(file(r), safeName(r.title) + "." + r.extension, Environment.DIRECTORY_MUSIC)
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
        if (Build.VERSION.SDK_INT < 29) return legacySave(file, file.name, Environment.DIRECTORY_DOWNLOADS)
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
        return Intent.createChooser(send, if (uris.size == 1) S(R.string.share_recording) else S(R.string.share_recordings, uris.size))
    }

    fun shareIntent(r: Recording): Intent = shareIntent(listOf(r))

    companion object {
        fun safeName(s: String) =
            s.replace(Regex("[^\\p{L}\\p{N} ._-]"), " ").replace(Regex("\\s+"), " ").trim().take(80).ifBlank { "Recording" }
    }
}
