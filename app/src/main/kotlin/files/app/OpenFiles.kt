// Gives other apps files that are not simply on the phone: locked ones, and those in closed folders. Only for as long as this app runs.
package files.app

import android.os.SystemClock
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import files.app.data.Locked
import files.app.data.mimeOf
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class OpenFiles : ContentProvider() {
    sealed class Source(val name: String, val size: Long)
    class LockedSource(val id: String, name: String, size: Long) : Source(name, size)
    class ClosedSource(val path: String, name: String, size: Long) : Source(name, size)

    override fun onCreate() = true
    private val app get() = context!!.applicationContext as FilesApp
    private fun find(uri: Uri) = uri.pathSegments.firstOrNull()?.let { sources[it] }

    override fun getType(uri: Uri): String? = find(uri)?.let { mimeOf(it.name) }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? {
        val source = find(uri) ?: return null
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(columns.map { if (it == OpenableColumns.DISPLAY_NAME) source.name else if (it == OpenableColumns.SIZE && source.size >= 0) source.size else null })
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val source = find(uri) ?: throw FileNotFoundException("Not open any more")
        if (mode != "r") throw FileNotFoundException("Can only be read")
        return try {
            when (source) {
                is ClosedSource -> app.closed.place.open(source.path)
                is LockedSource -> openLocked(app, source.id, isOurs = false)
            }
        } catch (e: IOException) {
            throw FileNotFoundException(e.message)
        }
    }

    private class Reading(private val opened: Locked.Opened, private val onEnd: () -> Unit) : ProxyFileDescriptorCallback() {
        // From now on nothing can be read
        fun end() = opened.close()

        override fun onGetSize() = opened.size

        override fun onRead(offset: Long, size: Int, data: ByteArray): Int = try {
            opened.read(offset, size, data)
        } catch (_: IOException) {
            throw ErrnoException("read", OsConstants.EIO)
        }

        override fun onRelease() {
            opened.close()
            onEnd()
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0

    companion object {
        private val sources = ConcurrentHashMap<String, Source>()
        private val handler by lazy { Handler(HandlerThread("locked files").apply { start() }.looper) }

        // isOurs: a page of this app reads it. That is no reason to keep the locked folder open.
        fun openLocked(app: FilesApp, id: String, isOurs: Boolean): ParcelFileDescriptor {
            val opened = app.locked.openToRead(id)
            var reading: Reading? = null
            reading = Reading(opened) { if (isOurs) ours -= reading!! else app.locked.reading.decrementAndGet() }
            val storage = app.getSystemService(StorageManager::class.java)
            val file = try {
                storage.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, reading, handler)
            } catch (e: Exception) {
                opened.close()
                throw e
            }
            if (isOurs) {
                ours += reading
                // Locked in this very moment, so nobody else ends it
                if (!app.locked.isOpen) reading.end()
            } else {
                app.locked.reading.incrementAndGet()
            }
            return file
        }

        fun offer(context: Context, source: Source): Uri {
            val key = UUID.randomUUID().toString()
            sources[key] = source
            if (source is LockedSource) (context.applicationContext as FilesApp).lentAt = SystemClock.elapsedRealtime()
            return Uri.Builder().scheme("content").authority(context.packageName + ".open").appendPath(key).appendPath(source.name).build()
        }

        // What pages of this app read right now
        private val ours = ConcurrentHashMap.newKeySet<Reading>()

        // What another app has open can be read to its end
        fun forgetLocked() {
            ours.forEach { it.end() }
            sources.values.removeAll { it is LockedSource }
        }
    }
}
