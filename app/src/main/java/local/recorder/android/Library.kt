package local.recorder.android

import android.app.PendingIntent
import android.content.ClipData
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

data class Recording(
    val uri: Uri, val name: String, val extension: String, val mime: String,
    /** In ms; 0 when Android has not looked yet. */
    val length: Long,
    val size: Long, val added: Long,
    /** When Android deletes it for good, for one that is in the trash. */
    val expires: Long = 0,
) {
    val id get() = ContentUris.parseId(uri)
}

/**
 * The finished recordings, which are files that every app may see: Android's media store knows them. Without another
 * permission it gives only those that this app made; with it, all that are in the phone's Recordings folder.
 */
object Library {
    private val TABLE: Uri = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    private val COLUMNS = arrayOf(
        MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DATE_EXPIRES,
    )

    /** Newest first; emits again whenever a file changes. */
    fun follow(context: Context, trash: Boolean = false): Flow<List<Recording>> = callbackFlow {
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        context.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
        trySend(Unit)
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }.conflate().map { list(context, trash) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun list(context: Context, trash: Boolean = false, limit: Int? = null): List<Recording> {
        val how = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Audio.Media.IS_RECORDING} != 0 OR ${MediaStore.Audio.Media.OWNER_PACKAGE_NAME} = ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(context.packageName))
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.Audio.Media.DATE_ADDED} DESC, ${MediaStore.Audio.Media._ID} DESC")
            if (limit != null) putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
            if (trash) putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        return try {
            context.contentResolver.query(TABLE, COLUMNS, how, null)?.use { rows -> buildList { while (rows.moveToNext()) add(read(rows)) } }.orEmpty()
        } catch (e: RuntimeException) {
            // The storage is not there yet, as after a restart
            Log.w("Recorder", "The recordings cannot be listed", e)
            emptyList()
        }
    }

    private fun read(row: Cursor): Recording {
        val file = row.getString(1).orEmpty()
        return Recording(
            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, row.getLong(0)), file.substringBeforeLast('.'), file.substringAfterLast('.', ""),
            row.getString(2) ?: "audio/*", row.getLong(3), row.getLong(4), row.getLong(5) * 1000, row.getLong(6) * 1000,
        )
    }

    /** Gives it another name. A file of another app has to be asked for first: see [askToWrite]. */
    enum class Renamed { Done, Ask, Taken }

    fun rename(context: Context, recording: Recording, name: String): Renamed = try {
        val values = ContentValues().apply { put(MediaStore.Audio.Media.DISPLAY_NAME, if (recording.extension.isEmpty()) name else "$name.${recording.extension}") }
        if (context.contentResolver.update(recording.uri, values, null, null) > 0) Renamed.Done.also { ShareWithEscale.changed(context) } else Renamed.Taken
    } catch (_: SecurityException) {
        Renamed.Ask
    } catch (e: RuntimeException) {
        Log.w("Recorder", "Not renamed", e)
        Renamed.Taken
    }

    /** Puts [uris] in the trash, or takes them out. Gives back those of other apps, for which the user has to be asked. */
    fun trash(context: Context, uris: List<Uri>, on: Boolean = true): List<Uri> = uris.filterNot { uri ->
        allowed { context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_TRASHED, if (on) 1 else 0) }, null, null) }
    }.also { ShareWithEscale.changed(context) }

    /** Deletes for good; gives back the same as [trash]. */
    fun delete(context: Context, uris: List<Uri>): List<Uri> = uris.filterNot { uri -> allowed { context.contentResolver.delete(uri, null, null) } }

    private fun allowed(change: () -> Unit): Boolean = try {
        change()
        true
    } catch (_: SecurityException) {
        false
    } catch (e: RuntimeException) {
        Log.w("Recorder", "The media store refuses", e)
        true
    }

    fun askToWrite(context: Context, uris: List<Uri>): PendingIntent = MediaStore.createWriteRequest(context.contentResolver, uris)
    fun askToTrash(context: Context, uris: List<Uri>, on: Boolean): PendingIntent = MediaStore.createTrashRequest(context.contentResolver, uris, on)
    fun askToDelete(context: Context, uris: List<Uri>): PendingIntent = MediaStore.createDeleteRequest(context.contentResolver, uris)

    fun share(uris: List<Uri>, mime: String = "audio/*"): Intent {
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.setType(mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        return Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun openWith(recording: Recording): Intent = Intent.createChooser(
        Intent(Intent.ACTION_VIEW).setDataAndType(recording.uri, recording.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null,
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
