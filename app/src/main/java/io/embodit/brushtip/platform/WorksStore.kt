package io.embodit.brushtip.platform

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.embodit.brushtip.domain.ink.WorkEntry
import io.embodit.brushtip.domain.ink.Works
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The saved demo sheets (ink-brush design `dataModel.works`): `files/works/<id>.png` (the canvas snapshot as it is,
 * 960²) and the index `files/works/works.json` ([Works]: the same character + school keeps the newest only, at most
 * 20). Every function suspends onto [io] and the index is touched by one caller at a time, so they are safe to call
 * from the main thread's coroutines.
 */
class WorksStore(context: Context, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val app = context.applicationContext
    private val dir = File(app.filesDir, "works")
    private val indexFile = File(dir, "works.json")
    private val mutex = Mutex()
    private var cached: Works? = null

    /** The entries, newest first; entries whose picture is gone are dropped from the index. */
    suspend fun list(): List<WorkEntry> = withContext(io) { mutex.withLock { load().entries } }

    /**
     * Saves a sheet: [argb] is `sizePx × sizePx` opaque ARGB, row 0 on top ([io.embodit.brushtip.domain.ink.InkCanvas.snapshotArgb]).
     * Replaces the sheet of the same character and school and drops the oldest beyond 20. Null when the write failed
     * (nothing changed then).
     */
    suspend fun save(char: String, schoolId: String, argb: IntArray, sizePx: Int, timestamp: Long = System.currentTimeMillis()): WorkEntry? =
        withContext(io) {
            mutex.withLock {
                runCatching {
                    require(sizePx > 0 && argb.size >= sizePx * sizePx) { "snapshot of ${argb.size} for $sizePx px" }
                    dir.mkdirs()
                    val entry = Works.newEntry(char, schoolId, timestamp)
                    val bitmap = Bitmap.createBitmap(argb, sizePx, sizePx, Bitmap.Config.ARGB_8888)
                    val tmp = File(dir, entry.fileName + ".tmp")
                    try {
                        val ok = tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        check(ok) { "png encoder refused" }
                    } finally {
                        bitmap.recycle()
                    }
                    val target = File(dir, entry.fileName)
                    if (!tmp.renameTo(target)) {
                        target.delete()
                        check(tmp.renameTo(target)) { "rename failed" }
                    }
                    val change = load().add(entry)
                    writeIndex(change.works)
                    // the entry itself is in `removed` when the same id was saved twice: its file was just rewritten
                    change.removed.filter { it.fileName != entry.fileName }.forEach { File(dir, it.fileName).delete() }
                    BtLog.i("WORKS saved ${entry.id} char=$char school=$schoolId kept=${change.works.size} dropped=${change.removed.size}")
                    entry
                }.onFailure { BtLog.e("WORKS save failed: $it", it) }.getOrNull()
            }
        }

    /** Deletes one sheet and its picture; false when there was no such entry. */
    suspend fun delete(id: String): Boolean = withContext(io) {
        mutex.withLock {
            runCatching {
                val change = load().remove(id)
                if (change.removed.isEmpty()) return@runCatching false
                writeIndex(change.works)
                change.removed.forEach { File(dir, it.fileName).delete() }
                BtLog.i("WORKS deleted $id kept=${change.works.size}")
                true
            }.onFailure { BtLog.e("WORKS delete failed: $it", it) }.getOrDefault(false)
        }
    }

    /** The picture file of an entry (it may be gone). */
    fun file(entry: WorkEntry): File = File(dir, entry.fileName)

    /** The sheet as a bitmap, sampled down by powers of two until its edge is at most [maxPx] (0 = full size). */
    suspend fun loadBitmap(entry: WorkEntry, maxPx: Int = 0): Bitmap? = withContext(io) {
        runCatching {
            val f = file(entry)
            if (!Works.safeFile(entry.fileName) || !f.isFile) return@runCatching null
            val opts = BitmapFactory.Options()
            if (maxPx > 0) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
                opts.inSampleSize = sample
            }
            BitmapFactory.decodeFile(f.path, opts)
        }.onFailure { BtLog.e("WORKS load failed: $it", it) }.getOrNull()
    }

    /** The sheet for a window page (`Image(bitmap = …)`). */
    suspend fun loadImage(entry: WorkEntry, maxPx: Int = 0): ImageBitmap? = loadBitmap(entry, maxPx)?.asImageBitmap()

    /**
     * Copies the sheet into the shared gallery: `Pictures/BrushTip/BrushTip-<char>-<school>-<date>.png` through
     * MediaStore (no storage permission: the app only adds its own picture). True when the picture is there.
     */
    suspend fun exportToGallery(entry: WorkEntry): Boolean = withContext(io) {
        val resolver = app.contentResolver
        var uri: android.net.Uri? = null
        runCatching {
            val src = file(entry)
            check(Works.safeFile(entry.fileName) && src.isFile) { "no picture for ${entry.id}" }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(entry.timestamp))
            val school = entry.schoolId.filter { it.isLetterOrDigit() }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "BrushTip-${entry.char}-$school-$stamp.png")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + GALLERY_FOLDER)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val target = checkNotNull(resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)) { "MediaStore gave no row" }
            uri = target
            checkNotNull(resolver.openOutputStream(target)) { "MediaStore gave no stream" }.use { out -> src.inputStream().use { it.copyTo(out) } }
            resolver.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            BtLog.i("WORKS exported ${entry.id} to $target")
            true
        }.onFailure { e ->
            BtLog.e("WORKS export failed: $e", e)
            uri?.let { runCatching { resolver.delete(it, null, null) } }
        }.getOrDefault(false)
    }

    private fun load(): Works {
        cached?.let { return it }
        val read = Works.fromJson(runCatching { if (indexFile.isFile) indexFile.readText() else null }.getOrNull())
        val alive = Works(read.entries.filter { File(dir, it.fileName).isFile })
        if (alive.size != read.size) runCatching { writeIndex(alive) }
        cached = alive
        return alive
    }

    private fun writeIndex(works: Works) {
        dir.mkdirs()
        val tmp = File(dir, indexFile.name + ".tmp")
        tmp.writeText(works.toJson())
        if (!tmp.renameTo(indexFile)) {
            indexFile.delete()
            check(tmp.renameTo(indexFile)) { "index rename failed" }
        }
        cached = works
    }

    companion object {
        const val GALLERY_FOLDER = "BrushTip"
    }
}
