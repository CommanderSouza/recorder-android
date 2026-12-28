package local.recorder.android

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import local.recorder.core.Adts
import local.recorder.core.M4a
import local.recorder.core.Quality
import local.recorder.core.Room
import local.recorder.core.Wave
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException

/** A recording that is not among the finished ones yet: a folder of its own in the app, until it was saved. */
class Take(val folder: File, val name: String, val quality: Quality, val rate: Int, val channels: Int, val started: Long, val uri: Uri?) {
    /** Compressed sound; samples go straight to where they stay. */
    val sound get() = File(folder, "sound.aac")
}

sealed interface Outcome {
    data class Saved(val uri: Uri) : Outcome

    /** There was no sound in it. */
    data object Empty : Outcome

    /** It could not be saved now. It is still here, and can be tried again. */
    data class Kept(val full: Boolean) : Outcome
}

/** The disk is not full yet, but would be. */
class NoRoom : IOException("No space left")

/**
 * Recordings on their way to the folder that every app sees. What a take needs to be saved is on the disk from its first
 * second, so one that ended with the app, or with the battery, is saved when the app runs again.
 */
class Takes(private val context: Context, private val folder: File = File(context.filesDir, "takes"), val free: () -> Long = { StatFs(context.filesDir.path).availableBytes }) {
    private val resolver get() = context.contentResolver

    /** Makes the place for a new recording, and what writes there. */
    fun begin(name: String, quality: Quality, rate: Int, channels: Int): Pair<Take, Sink> {
        if (Room.left(quality, free(), 0, quality.perSecond(rate, channels)) <= Capture.LOOK) throw NoRoom()
        val now = System.currentTimeMillis()
        val home = generateSequence(now) { it + 1 }.map { File(folder, it.toString()) }.first { !it.exists() }
        if (!home.mkdirs()) throw IOException("No folder for the recording")
        val uri = if (quality == Quality.Lossless) insert(name, quality, now) else null
        val take = Take(home, name, quality, rate, channels, now, uri)
        write(take)
        val sink = if (uri != null) WaveSink(open(uri).also { it.write(Wave.header(rate, channels, 0)) }) else AacSink(FileOutputStream(take.sound), rate, channels)
        return take to sink
    }

    /** By way of a second file, so there is a whole one at every moment. */
    private fun write(take: Take) {
        val json = JSONObject().put("name", take.name).put("quality", take.quality.name).put("rate", take.rate).put("channels", take.channels)
            .put("started", take.started).put("uri", take.uri?.toString())
        val new = File(take.folder, "$INFO.new")
        FileOutputStream(new).use {
            it.write(json.toString().toByteArray())
            it.fd.sync()
        }
        if (!new.renameTo(File(take.folder, INFO))) throw IOException("The recording's details are not kept")
    }

    fun rename(take: Take, name: String) = Take(take.folder, name, take.quality, take.rate, take.channels, take.started, take.uri).also {
        // The name is not worth the recording
        try {
            write(it)
        } catch (e: IOException) {
            Log.w(TAG, "The new name is not kept", e)
        }
    }

    /** Every take on the disk, the one that is being recorded too. */
    fun all(): List<Take> = folder.listFiles().orEmpty().sorted().mapNotNull(::read)

    private fun read(home: File): Take? = try {
        val json = JSONObject(File(home, INFO).readText())
        Take(
            home, json.getString("name"), Quality.valueOf(json.getString("quality")), json.getInt("rate"), json.getInt("channels"), json.getLong("started"),
            json.optString("uri").takeIf { it.isNotEmpty() }?.let(Uri::parse),
        )
    } catch (e: Exception) {
        if (e !is IOException && e !is JSONException && e !is IllegalArgumentException) throw e
        Log.w(TAG, "${home.name} is no recording", e)
        // It ended before it began. Never throw sound away, though
        if (File(home, "sound.aac").length() == 0L) home.deleteRecursively()
        null
    }

    /** Puts a take that is over among the recordings. */
    fun save(take: Take): Outcome = try {
        val uri = when (take.quality) {
            Quality.Lossless -> saveWave(take)
            Quality.Compressed -> saveCompressed(take)
        }
        take.folder.deleteRecursively()
        if (uri == null) Outcome.Empty else Outcome.Saved(uri)
    } catch (e: IOException) {
        Log.e(TAG, "${take.name} is not saved yet", e)
        Outcome.Kept(Capture.isFull(e))
    } catch (e: RuntimeException) {
        // From the media store
        Log.e(TAG, "${take.name} is not saved yet", e)
        Outcome.Kept(false)
    }

    /** Only the header is missing: the sound is there already. */
    private fun saveWave(take: Take): Uri? {
        val uri = take.uri ?: return null
        val length = try {
            resolver.openFileDescriptor(uri, "rw")?.use { it.statSize } ?: return null
        } catch (e: FileNotFoundException) {
            if (exists(uri)) throw e
            return null // Deleted from outside
        }
        val step = take.channels * 2
        val sound = (length - Wave.HEADER).coerceAtLeast(0).let { it - it % step }
        if (sound == 0L) {
            resolver.delete(uri, null, null)
            return null
        }
        open(uri).use { out ->
            out.channel.position(0)
            out.write(Wave.header(take.rate, take.channels, sound))
            out.fd.sync()
        }
        publish(uri, take)
        return uri
    }

    private fun exists(uri: Uri): Boolean {
        val all = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) }
        return resolver.query(uri, arrayOf(MediaStore.Audio.Media._ID), all, null)?.use { it.count > 0 } ?: true
    }

    private fun saveCompressed(take: Take): Uri? {
        val sizes = if (take.sound.exists()) take.sound.inputStream().use { file -> Adts.frames(file).map { it.size }.toList().toIntArray() } else IntArray(0)
        if (sizes.isEmpty()) return null
        if (free() < take.sound.length() + Room.MARGIN / 4) throw NoRoom()
        val uri = insert(take.name, take.quality, take.started)
        try {
            open(uri).use { file ->
                val out = BufferedOutputStream(file, 1 shl 16)
                take.sound.inputStream().use { M4a.write(out, take.rate, take.channels, sizes, take.started, Adts.frames(it)) }
                out.flush()
                file.fd.sync()
            }
            publish(uri, take)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    fun discard(take: Take) {
        take.uri?.let { resolver.delete(it, null, null) }
        take.folder.deleteRecursively()
    }

    /** A file that other apps do not see until it is [publish]ed. */
    private fun insert(name: String, quality: Quality, started: Long): Uri {
        val file = fileName(name, quality)
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, file)
            // As Android itself calls the ending, or it would add another one
            put(MediaStore.Audio.Media.MIME_TYPE, MimeTypeMap.getSingleton().getMimeTypeFromExtension(quality.extension) ?: quality.mime)
            put(MediaStore.Audio.Media.RELATIVE_PATH, FOLDER)
            put(MediaStore.Audio.Media.DATE_ADDED, started / 1000)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        return resolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: throw IOException("Android keeps no file for $file")
    }

    private fun publish(uri: Uri, take: Take) {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName(take.name, take.quality)) // It may have another name since it began
            put(MediaStore.Audio.Media.IS_PENDING, 0)
        }
        if (resolver.update(uri, values, null, null) == 0) throw IOException("$uri was not published")
    }

    private fun fileName(name: String, quality: Quality) = "$name.${quality.extension}"

    private fun open(uri: Uri): FileOutputStream {
        val file = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("No file at $uri")
        return ParcelFileDescriptor.AutoCloseOutputStream(file)
    }

    companion object {
        private const val TAG = "Recorder"
        private const val INFO = "take.json"

        /** Beside the folders of other recorders. */
        const val FOLDER = "Recordings/Recorder"

        fun idOf(uri: Uri) = ContentUris.parseId(uri)
    }
}
