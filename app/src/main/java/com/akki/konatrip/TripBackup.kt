package com.akki.konatrip

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** All trip files zipped into Downloads, and back. */
object TripBackup {
    /** Returns the file name written to Downloads. */
    fun save(c: Context): String {
        val name = "${Cars.now.short.lowercase()}-trips-" + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date()) + ".zip"
        val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, "application/zip")
        })!!
        ZipOutputStream(c.contentResolver.openOutputStream(uri)!!).use { z ->
            TripStore.dir(c).listFiles().orEmpty().filter { it.isFile }.forEach { f ->
                z.putNextEntry(ZipEntry("trips/${f.name}")); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
            }
            File(Cars.dir(c), "charges.csv").takeIf { it.exists() }?.let { f ->
                z.putNextEntry(ZipEntry("charges.csv")); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
            }
            Logbook.file(c).takeIf { it.exists() }?.let { f ->
                z.putNextEntry(ZipEntry("logbook.json")); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
            }
            ChargeLog.readingsDir(c).listFiles().orEmpty().filter { it.isFile }.forEach { f ->
                z.putNextEntry(ZipEntry("charge-readings/${f.name}")); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
            }
        }
        return name
    }

    /** Restores trips that aren't on this phone yet; returns how many trips were added. */
    fun restore(c: Context, uri: Uri): Int {
        val dir = TripStore.dir(c)
        var added = 0
        ZipInputStream(c.contentResolver.openInputStream(uri)!!).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val name = File(e.name).name // flat names only, so nothing escapes the trips folder
                if (e.name == "charges.csv") { File(Cars.dir(c), "charges.csv").takeIf { !it.exists() || it.length() == 0L }?.outputStream()?.use { z.copyTo(it) }; continue }
                if (e.name == "logbook.json") { Logbook.merge(c, z.readBytes().decodeToString()); continue }
                if (e.name.startsWith("charge-readings/") && name.isNotEmpty()) {
                    File(ChargeLog.readingsDir(c).apply { mkdirs() }, name).takeIf { !it.exists() }?.outputStream()?.use { z.copyTo(it) }; continue
                }
                if (e.isDirectory || !e.name.startsWith("trips/") || name.isEmpty()) continue
                val out = File(dir, name)
                if (out.exists()) continue
                out.outputStream().use { z.copyTo(it) }
                if (name.endsWith(".sum")) added++
            }
        }
        return added
    }
}
