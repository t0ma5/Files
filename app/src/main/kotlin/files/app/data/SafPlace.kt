// A folder that another app offers to Android (Nextcloud, DAVx5, Termux), or a USB drive. The user chose it on Android's own page.
//
// These have numbers instead of paths. Here they get paths made of names, and the numbers are remembered.
package files.app.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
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

    private fun children(path: String, folderId: String): List<Item> {
        val found = LinkedHashMap<String, Item>()
        val cursor = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId), columns, null, null, null) ?: throw IOException("No answer")
        cursor.use {
            while (it.moveToNext()) {
                val document = it.getString(0) ?: continue
                var name = it.getString(1).orEmpty().replace('/', '_').ifEmpty { document.hashCode().toUInt().toString(16) }
                // Some allow two files with one name. Mixing them up would delete the wrong one.
                if (child(path, name) in found) name += " [" + document.hashCode().toUInt().toString(16) + "]"
                val full = child(path, name)
                ids[full] = document
                found[full] = Item(this, full, name, it.getString(2) == Document.MIME_TYPE_DIR, if (it.isNull(3)) -1 else it.getLong(3), if (it.isNull(4)) -1 else it.getLong(4))
            }
        }
        return found.values.toList()
    }

    override fun list(path: String): List<Item> = safely { children(path, idOf(path)) }

    override fun item(path: String): Item? {
        if (path.isEmpty()) return Item(this, "", title, true, -1, -1)
        // Asked anew each time: other apps change things too
        val above = parent(path)!!
        val folder = safely { find(above) } ?: return null
        return safely { children(above, folder) }.find { it.path == path }.also { if (it == null) ids.remove(path) }
    }

    override fun read(path: String): InputStream = safely { resolver.openInputStream(uriOf(path)) } ?: throw FileNotFoundException(path)

    override fun write(path: String, sync: Boolean): OutputStream = safely {
        if (item(path) != null) throw Trouble(R.string.name_taken)
        val name = path.substringAfterLast('/')
        val made = DocumentsContract.createDocument(resolver, uriOf(parent(path)!!), mimeOf(name), name) ?: throw IOException("Not made")
        ids[path] = DocumentsContract.getDocumentId(made)
        resolver.openOutputStream(made, "w") ?: throw IOException("Can't write")
    }

    override fun makeFolder(path: String) = safely {
        if (item(path) != null) throw Trouble(R.string.name_taken)
        val made = DocumentsContract.createDocument(resolver, uriOf(parent(path)!!), Document.MIME_TYPE_DIR, path.substringAfterLast('/')) ?: throw IOException("Not made")
        ids[path] = DocumentsContract.getDocumentId(made)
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
