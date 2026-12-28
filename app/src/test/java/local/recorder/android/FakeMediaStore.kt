package local.recorder.android

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException

/** As much of Android's media store as Recorder uses: rows in the memory, files in a folder. */
class FakeMediaStore : ContentProvider() {
    class Row(val id: Long, val values: ContentValues, val file: File) {
        fun on(key: String) = values.getAsInteger(key) == 1
        val name: String get() = values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
    }

    val rows = sortedMapOf<Long, Row>()

    /** Refuses new files, as when the storage is not there. */
    var refuses = false

    /** Rows that another app made. */
    val foreign = mutableSetOf<Long>()
    private lateinit var folder: File

    val visible get() = rows.values.filter { !it.on(MediaStore.MediaColumns.IS_PENDING) && !it.on(MediaStore.MediaColumns.IS_TRASHED) }

    override fun onCreate(): Boolean {
        folder = File(context!!.cacheDir, "media${System.nanoTime()}").apply { mkdirs() }
        return true
    }

    private fun id(uri: Uri) = uri.lastPathSegment!!.toLongOrNull()

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        if (refuses) return null
        val id = (rows.keys.maxOrNull() ?: 0) + 1
        rows[id] = Row(id, ContentValues(values), File(folder, "$id").apply { createNewFile() })
        return ContentUris.withAppendedId(uri, id)
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
        val row = rows[id(uri)] ?: return 0
        if (row.id in foreign) throw SecurityException("Not yours")
        val name = values!!.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
        if (name != null && rows.values.any { it !== row && it.name == name }) throw IllegalStateException("$name is taken")
        row.values.putAll(values)
        return 1
    }

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int {
        if (id(uri) in foreign) throw SecurityException("Not yours")
        return if (rows.remove(id(uri))?.also { it.file.delete() } == null) 0 else 1
    }

    override fun query(uri: Uri, columns: Array<out String>?, how: Bundle?, signal: android.os.CancellationSignal?): Cursor {
        val trash = how?.getInt(MediaStore.QUERY_ARG_MATCH_TRASHED) == MediaStore.MATCH_ONLY
        val found = id(uri)?.let { listOfNotNull(rows[it]) }
            ?: rows.values.filter { !it.on(MediaStore.MediaColumns.IS_PENDING) && it.on(MediaStore.MediaColumns.IS_TRASHED) == trash }.sortedByDescending { it.values.getAsLong(MediaStore.MediaColumns.DATE_ADDED) }
        val limit = how?.getInt(android.content.ContentResolver.QUERY_ARG_LIMIT, 1000) ?: 1000
        return MatrixCursor(columns).apply {
            for (row in found.take(limit)) addRow(columns!!.map { if (it == MediaStore.MediaColumns._ID) row.id else if (it == MediaStore.MediaColumns.SIZE) row.file.length() else row.values.get(it) })
        }
    }

    override fun query(uri: Uri, columns: Array<out String>?, selection: String?, args: Array<out String>?, order: String?) = query(uri, columns, null, null)
    override fun getType(uri: Uri) = "audio/*"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val row = rows[id(uri)] ?: throw FileNotFoundException("No item at $uri")
        return ParcelFileDescriptor.open(row.file, ParcelFileDescriptor.parseMode(mode))
    }

    companion object {
        fun install(): FakeMediaStore = Robolectric.buildContentProvider(FakeMediaStore::class.java).create(ProviderInfo().apply { authority = MediaStore.AUTHORITY; grantUriPermissions = true }).get()
    }
}
