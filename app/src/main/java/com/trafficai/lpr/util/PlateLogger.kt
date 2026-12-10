package com.trafficai.lpr.util

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Every confirmed plate is written down automatically, on the device only:
 * - Documents/TrafficAI/plakalar.csv: time;plate;video offset (if recording);photo
 * - Pictures/TrafficAI/Plakalar/TrafficAI_plaka_<time>_<plate>.jpg: the vehicle's best photo
 * The same plate is not written again within [REPEAT_MS]. Records older than [KEEP_MS] are deleted
 * by [prune]: hourly by [PruneWorker] (also while the app is closed), so nothing is kept 24 h.
 */
class PlateLogger(private val context: Context) {
    private val io = Executors.newSingleThreadExecutor()
    private val lastLogged = HashMap<String, Long>()

    /** [recOffsetMs]: time into the running recording, null if not recording. Photo is copied here. */
    fun log(plate: String, atMs: Long, photo: Bitmap?, recOffsetMs: Long?) {
        synchronized(lastLogged) {
            val last = lastLogged[plate]
            if (last != null && atMs - last < REPEAT_MS) return
            lastLogged[plate] = atMs
            lastLogged.entries.removeAll { atMs - it.value > REPEAT_MS }
        }
        // The track may recycle its crop at any time: copy it now (a failed copy just means no photo).
        val copy = runCatching { photo?.takeUnless { it.isRecycled }?.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        val now = Date()
        io.execute {
            try {
                val photoName = copy?.let { "$PHOTO_PREFIX${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(now)}_$plate.jpg" }
                if (copy != null) {
                    GallerySaver.saveImage(context, copy, photoName!!, "TrafficAI/Plakalar")
                    copy.recycle()
                }
                val offset = recOffsetMs?.let { "%02d:%02d".format(it / 60_000, it / 1000 % 60) } ?: ""
                val line = "${SimpleDateFormat(TIME_FMT, Locale.US).format(now)};$plate;$offset;${photoName ?: ""}\n"
                appendCsv(context, line)
                Log.d("TrafficAI", "PLATELOG ${line.trim()}")
            } catch (t: Throwable) {
                Log.w("TrafficAI", "plate log", t)
            }
        }
    }

    /** Old records are deleted now and then every hour, even when the app is not running. */
    fun startPruning() {
        io.execute { runCatching { prune(context) } }
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "plate-prune", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PruneWorker>(1, TimeUnit.HOURS).build()
        )
    }

    fun close() = io.shutdown()

    class PruneWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
        override fun doWork(): Result {
            runCatching { prune(applicationContext) }.onFailure { Log.w("TrafficAI", "prune", it) }
            return Result.success()
        }
    }

    companion object {
        private const val REPEAT_MS = 60_000L
        /** 23 h + hourly pruning: no record is older than 24 h. */
        const val KEEP_MS = 23 * 3_600_000L
        private const val TIME_FMT = "yyyy-MM-dd HH:mm:ss"
        private const val HEADER = "zaman;plaka;video_suresi;foto\n"
        private const val BOM = "\uFEFF" // so Excel shows the CSV as UTF-8
        private const val CSV_NAME = "plakalar.csv"
        private const val PHOTO_PREFIX = "TrafficAI_plaka_"
        private val CSV_LOCK = Any()

        @Suppress("DEPRECATION")
        private fun legacyCsv() =
            File(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "TrafficAI").apply { mkdirs() }, CSV_NAME)

        /**
         * Our CSV in MediaStore (Android 10+), or null. After a reinstall the old plakalar.csv belongs to no app and
         * is not visible; the new one is then saved as "plakalar (1).csv", so any plakalar*.csv we can see is ours.
         */
        private fun findCsv(context: Context): Uri? {
            val files = MediaStore.Files.getContentUri("external")
            return context.contentResolver.query(
                files, arrayOf(MediaStore.Files.FileColumns._ID),
                "${MediaStore.Files.FileColumns.RELATIVE_PATH}=? AND ${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?",
                arrayOf("${Environment.DIRECTORY_DOCUMENTS}/TrafficAI/", "plakalar%.csv"),
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
            )?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(files, c.getLong(0)) else null }
        }

        private fun appendCsv(context: Context, line: String): Unit = synchronized(CSV_LOCK) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                val f = legacyCsv()
                f.appendText((if (!f.exists()) BOM + HEADER else "") + line)
                return
            }
            val existing = findCsv(context)
            val uri = existing ?: context.contentResolver.insert(MediaStore.Files.getContentUri("external"), ContentValues().apply {
                put(MediaStore.Files.FileColumns.DISPLAY_NAME, CSV_NAME)
                put(MediaStore.Files.FileColumns.MIME_TYPE, "text/csv")
                put(MediaStore.Files.FileColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/TrafficAI/")
            }) ?: return
            context.contentResolver.openOutputStream(uri, "wa")?.use { o ->
                if (existing == null) o.write((BOM + HEADER).toByteArray())
                o.write(line.toByteArray())
            }
        }

        /** One saved plate: time (as written), plate, video offset ("" if not recording), photo file name ("" if none). */
        class Row(val time: String, val plate: String, val offset: String, val photo: String)

        /** Saved plates of the last [KEEP_MS], newest first (at most [limit]). */
        fun recent(context: Context, limit: Int = 200, nowMs: Long = System.currentTimeMillis()): List<Row> = synchronized(CSV_LOCK) {
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) findCsv(context) else null
            val text = when {
                uri != null -> context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> legacyCsv().takeIf { it.exists() }?.readText()
                else -> null
            } ?: return emptyList()
            val rows = text.removePrefix(BOM).lines().drop(1).filter { it.isNotBlank() }
            keepRecent(rows, nowMs - KEEP_MS).asReversed().take(limit).map {
                val c = it.split(';')
                Row(c[0], c.getOrElse(1) { "" }, c.getOrElse(2) { "" }, c.getOrElse(3) { "" })
            }
        }

        /** A small thumbnail of a saved plate photo (by file name), or null. */
        fun thumbnail(context: Context, photo: String, w: Int, h: Int): Bitmap? = runCatching {
            if (photo.isEmpty()) return null
            val files = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val id = context.contentResolver.query(files, arrayOf(MediaStore.Images.Media._ID),
                "${MediaStore.Images.Media.DISPLAY_NAME}=?", arrayOf(photo), null
            )?.use { c -> if (c.moveToFirst()) c.getLong(0) else null } ?: return null
            val uri = android.content.ContentUris.withAppendedId(files, id)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) context.contentResolver.loadThumbnail(uri, android.util.Size(w, h), null)
            else context.contentResolver.openInputStream(uri)?.use {
                // Decoded at a fraction of the size: a list of photos must not take much memory.
                android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 })
            }
        }.getOrNull()

        /** Deletes plate photos and CSV lines older than [KEEP_MS]. */
        fun prune(context: Context, nowMs: Long = System.currentTimeMillis()) {
            val cutoff = nowMs - KEEP_MS
            val resolver = context.contentResolver
            val photos = resolver.delete(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ? AND ${MediaStore.Images.Media.DATE_ADDED} < ?",
                arrayOf("$PHOTO_PREFIX%", (cutoff / 1000).toString())
            )
            var dropped = 0
            synchronized(CSV_LOCK) {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) findCsv(context) else null
                val text = when {
                    uri != null -> resolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> legacyCsv().takeIf { it.exists() }?.readText()
                    else -> null
                } ?: return@synchronized
                val rows = text.removePrefix(BOM).lines().drop(1).filter { it.isNotBlank() }
                val kept = keepRecent(rows, cutoff)
                dropped = rows.size - kept.size
                if (dropped == 0) return@synchronized
                val out = BOM + HEADER + kept.joinToString("") { "$it\n" }
                if (uri != null) resolver.openOutputStream(uri, "wt")?.use { it.write(out.toByteArray()) }
                else legacyCsv().writeText(out)
            }
            Log.d("TrafficAI", "PLATEPRUNE photos=$photos lines=$dropped")
        }

        /** CSV rows whose time (first column) is at or after [cutoff]; unreadable rows are dropped. */
        internal fun keepRecent(rows: List<String>, cutoff: Long): List<String> {
            val fmt = SimpleDateFormat(TIME_FMT, Locale.US)
            return rows.filter { r -> runCatching { fmt.parse(r.substringBefore(';'))!!.time >= cutoff }.getOrDefault(false) }
        }
    }
}
