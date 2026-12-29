// A folder that another app offers to Android (Nextcloud, DAVx5, Termux), or a USB drive. The user chose it on Android's own page.
//
// These have numbers instead of paths. Here they get paths made of names, and the numbers are remembered.
package files.app.data

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import files.app.R
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

class SafPlace(private val resolver: ContentResolver, val tree: Uri, val title: String) : Place {
    override val id = "saf:$tree"

    // Giving a new name is not possible everywhere
    override val usesParts get() = false
    private val ids = ConcurrentHashMap<String, String>()

    override fun canChange(path: String) = true

    // Cards and USB drives: "1A2B-3C4D:Backup"
    override fun largest(path: String) = if (tree.authority == "com.android.externalstorage.documents") largestOn(DocumentsContract.getTreeDocumentId(tree).substringBefore(':')) else Long.MAX_VALUE

    private inline fun <T> safely(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw e
    } catch (e: SecurityException) {
        throw e
    } catch (e: RuntimeException) {
        // Each app has its own way to fail
        throw IOException(e)
    }

    private fun find(path: String): String? {
        if (path.isEmpty()) return DocumentsContract.getTreeDocumentId(tree)
        ids[path]?.let { return it }
        val above = find(parent(path)!!) ?: return null
        children(parent(path)!!, above)
        return ids[path]
    }

    private fun idOf(path: String) = find(path) ?: throw FileNotFoundException(path)
    fun uriOf(path: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, idOf(path))

    private val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)

    private fun hashOf(document: String) = document.hashCode().toUInt().toString(16)
    private fun nameIn(cursor: Cursor) = cursor.getString(1).orEmpty().replace('/', '_').ifEmpty { hashOf(cursor.getString(0)) }
    private fun itemIn(cursor: Cursor, path: String) =
        Item(this, path, path.substringAfterLast('/'), cursor.getString(2) == Document.MIME_TYPE_DIR, if (cursor.isNull(3)) -1 else cursor.getLong(3), if (cursor.isNull(4)) -1 else cursor.getLong(4))

    // The folder that was looked through last. Asking for each of 5,000 files whether its name is free would take hours.
    private class Seen(val folder: String, val time: Long)

    @Volatile
    private var seen: Seen? = null

    private fun children(path: String, folderId: String): List<Item> {
        val found = ArrayList<Item>()
        val cursor = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId), columns, null, null, null) ?: throw IOException("No answer")
        cursor.use {
            val names = HashMap<String, Int>()
            while (it.moveToNext()) if (it.getString(0) != null) names.merge(nameIn(it), 1, Int::plus)
            it.moveToPosition(-1)
            while (it.moveToNext()) {
                val document = it.getString(0) ?: continue
                val name = nameIn(it)
                // Some allow two files with one name. Mixing them up would delete the wrong one, so all of them get a mark.
                val full = child(path, if (names.getValue(name) > 1) "$name [${hashOf(document)}]" else name)
                ids[full] = document
                found += itemIn(it, full)
            }
        }
        seen = Seen(path, SystemClock.elapsedRealtime())
        return found
    }

    // Only this one, if its number is known and it still has its name
    private fun one(path: String): Item? {
        val document = ids[path] ?: return null
        return try {
            resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, document), columns, null, null, null)?.use {
                if (!it.moveToFirst() || it.getString(0) == null) return null
                val name = path.substringAfterLast('/')
                if (nameIn(it) == name || "${nameIn(it)} [${hashOf(document)}]" == name) itemIn(it, path) else null
            }
        } catch (_: RuntimeException) {
            null
        } catch (_: FileNotFoundException) {
            null
        }
    }

    override fun list(path: String): List<Item> = safely { children(path, idOf(path)) }

    override fun item(path: String): Item? {
        if (path.isEmpty()) return Item(this, "", title, true, -1, -1)
        val above = parent(path)!!
        if (ids.containsKey(path)) {
            one(path)?.let { return it }
        } else {
            // Another app may have put something there since. Then it gives the new one another name, and that is noticed.
            seen?.let { if (it.folder == above && SystemClock.elapsedRealtime() - it.time < 5_000) return null }
        }
        ids.remove(path)
        val folder = safely { find(above) } ?: return null
        return safely { children(above, folder) }.find { it.path == path }
    }

    override fun read(path: String): InputStream = safely { resolver.openInputStream(uriOf(path)) } ?: throw FileNotFoundException(path)

    // The other app decides about the name. If it takes another one, nobody would find the file again.
    private fun make(path: String, type: String): Uri {
        if (item(path) != null) throw Trouble(R.string.name_taken)
        val name = path.substringAfterLast('/')
        val made = DocumentsContract.createDocument(resolver, uriOf(parent(path)!!), type, name) ?: throw IOException("Not made")
        val real = resolver.query(made, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        if (real != null && real != name) {
            quietly { DocumentsContract.deleteDocument(resolver, made) }
            throw Trouble(R.string.name_refused)
        }
        ids[path] = DocumentsContract.getDocumentId(made)
        return made
    }

    override fun write(path: String, sync: Boolean): OutputStream = safely {
        // Android adds an ending of its own when the kind and the ending don't fit: "notes.md.txt"
        val ending = endingOf(path.substringAfterLast('/'))
        val type = mimeOf(path.substringAfterLast('/')).takeIf { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) == ending } ?: "application/octet-stream"
        val made = make(path, type)
        val file = try {
            resolver.openFileDescriptor(made, "w") ?: throw IOException("Can't write")
        } catch (e: Exception) {
            // Nothing half done stays
            quietly { DocumentsContract.deleteDocument(resolver, made) }
            ids.remove(path)
            throw e
        }
        object : ParcelFileDescriptor.AutoCloseOutputStream(file) {
            private var isClosed = false

            override fun close() {
                if (isClosed) return
                isClosed = true
                // Some give a pipe, which can't do this
                if (sync) quietly { fd.sync() }
                super.close()
            }
        }
    }

    override fun makeFolder(path: String) = safely {
        make(path, Document.MIME_TYPE_DIR)
        Unit
    }

    override fun rename(from: String, to: String) = safely {
        if (parent(from) != parent(to)) throw OtherStorage()
        if (item(to) != null) throw Trouble(R.string.name_taken)
        val made = DocumentsContract.renameDocument(resolver, uriOf(from), to.substringAfterLast('/'))
        val old = ids.remove(from)
        ids.keys.removeAll { it.startsWith("$from/") }
        (made?.let(DocumentsContract::getDocumentId) ?: old)?.let { ids[to] = it }
        Unit
    }

    override fun remove(path: String) = safely {
        // These apps delete a folder with everything in it, so look first
        val item = item(path) ?: return@safely
        if (item.isFolder && list(path).isNotEmpty()) throw IOException("Not empty")
        if (!DocumentsContract.deleteDocument(resolver, uriOf(path))) throw IOException("Not deleted")
        ids.remove(path)
        Unit
    }

    // They set it themselves
    override fun setTime(path: String, time: Long) = Unit
}
