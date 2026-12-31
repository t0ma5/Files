// The locked folder. It lies in the normal storage and holds only .age files, so removing the app or losing the phone's own key loses nothing:
//
// Files locked/key.age            the key of all others, locked with the password
// Files locked/<number>.age       a file
// Files locked/<number>.name.age  its name, size and date
//
// The fingerprint is only a shortcut: it opens a copy of the key that Android guards.
package files.app.data

import java.util.concurrent.CopyOnWriteArraySet
import java.io.InputStream
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import files.app.R
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kage.Age
import kage.crypto.stream.RandomAccessSource
import kage.crypto.stream.SeekableDecrypt
import kage.crypto.x25519.X25519Identity
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONException
import org.json.JSONObject

const val LOCKED_FOLDER = "Files locked"
private const val KEY_FILE = "key.age"
private const val NAME_ENDING = ".name.age"
private const val ALIAS = "locked folder"

// folder: where it was below what was locked away, "Travel/Day 1". Empty: at the top
class LockedFile(val id: String, val name: String, val size: Long, val changed: Long, val folder: String = "")

class Locked(context: Context, private val phone: PhonePlace, private val storage: () -> String) {
    private val store = context.getSharedPreferences("locked", Context.MODE_PRIVATE)

    // The key and what is shown change together
    private val gate = Any()

    @Volatile
    private var identity: X25519Identity? = null

    // Not kept when Android ends the app
    var isOpen by mutableStateOf(false)
        private set
    var files by mutableStateOf<List<LockedFile>>(emptyList())
        private set

    // There is a copy of the key for the fingerprint
    var isFingerprintOn by mutableStateOf(store.contains("key"))
        private set

    // Other apps are reading: a film must not stop after a minute
    val reading = AtomicInteger()

    // A text is being saved: the folder waits for it before it closes
    val busy = AtomicInteger()

    // Files are going in or out, or wait for their turn. The folder closes meanwhile, and only this work still has the key.
    private var moving = 0
    fun beginMoving() = synchronized(gate) { moving++ }
    fun endMoving() = synchronized(gate) {
        if (--moving == 0 && !isOpen) identity = null
    }

    val folder get() = phone.child(storage(), LOCKED_FOLDER)
    private fun at(name: String) = phone.child(folder, name)
    fun exists() = try {
        phone.item(at(KEY_FILE)) != null
    } catch (_: IOException) {
        false
    }

    // Locking it away, or a folder around it, would lock the key in with its own files
    fun holds(item: Item) = item.place === phone && (phone.isInside(item.path, folder) || phone.isInside(folder, item.path))

    // Pages that show something out of it. They are told at once: while the app is in the background, nothing on the screen changes.
    private val watching = CopyOnWriteArraySet<() -> Unit>()

    // Gives back what ends it
    fun whenClosed(action: () -> Unit): () -> Unit {
        watching += action
        return { watching -= action }
    }

    fun close() {
        synchronized(gate) {
            if (moving == 0) identity = null
            isOpen = false
            files = emptyList()
        }
        watching.forEach { it() }
    }

    private fun writeWhole(name: String, write: (OutputStream) -> Unit) {
        val between = at(partName())
        try {
            phone.write(between, sync = true).use(write)
            phone.rename(between, at(name))
        } catch (e: Exception) {
            quietly { phone.remove(between) }
            throw e
        }
    }

    // The first time
    fun make(password: String) {
        if (exists()) throw Trouble(R.string.name_taken)
        if (phone.item(folder) == null) phone.makeFolder(folder)
        val quiet = at(".nomedia")
        if (phone.item(quiet) == null) phone.write(quiet).close()
        val new = X25519Identity.new()
        writeWhole(KEY_FILE) { keep(new, password, it) }
        // Nothing may go in before it is sure that the password opens it again
        open(password)
    }

    private fun keep(key: X25519Identity, password: String, to: OutputStream) = plainly {
        Age.encryptStream(passwordRecipient(password), ByteArrayInputStream((key.encodeToString() + "\n").toByteArray()), to)
    }

    fun open(password: String) {
        val out = ByteArrayOutputStream()
        phone.read(at(KEY_FILE)).use { plainly { Age.decryptStream(passwordIdentity(password), it, out) } }
        openWith(out.toByteArray().decodeToString())
    }

    private fun openWith(key: String) {
        val found = identitiesIn(key)?.firstOrNull() as? X25519Identity ?: throw Trouble(R.string.sealed_broken)
        val all = listWith(found)
        synchronized(gate) {
            identity = found
            files = all
            isOpen = true
        }
    }

    // The old password doesn't open the new key file. Old copies of the folder still open with it.
    fun changePassword(password: String) {
        val key = identity ?: throw Trouble(R.string.locked_shut)
        val between = at(partName())
        try {
            phone.write(between, sync = true).use { keep(key, password, it) }
            val out = ByteArrayOutputStream()
            phone.read(between).use { plainly { Age.decryptStream(passwordIdentity(password), it, out) } }
            if (out.toByteArray().decodeToString().trim() != key.encodeToString()) throw Trouble(R.string.sealed_broken)
            phone.replace(between, at(KEY_FILE))
        } catch (e: Exception) {
            quietly { phone.remove(between) }
            throw e
        }
    }

    fun refresh() {
        val key = identity ?: return
        if (!isOpen) return
        val all = listWith(key)
        // Closed meanwhile: then no name may come back
        synchronized(gate) { if (isOpen && identity === key) files = all }
    }

    private fun listWith(key: X25519Identity): List<LockedFile> {
        val all = phone.list(folder).filter { !it.isFolder && it.name.endsWith(SEALED_ENDING) && it.name != KEY_FILE }
        val names = all.filter { it.name.endsWith(NAME_ENDING) }.associateBy { it.name.removeSuffix(NAME_ENDING) }
        return all.filter { !it.name.endsWith(NAME_ENDING) }.map { item ->
            val id = item.name.removeSuffix(SEALED_ENDING)
            val about = names[id]?.let { about(key, it.path) }
            // A lost name is no reason to hide a file
            LockedFile(id, about?.optString("name")?.takeIf { problemWith(it) == null } ?: id, about?.optLong("size", -1) ?: -1, about?.optLong("changed", -1) ?: -1, about?.optString("folder")?.let(::safePath).orEmpty())
        }.sortedWith { a, b -> compareNames(simple(a.name), simple(b.name)) }
    }

    private fun about(key: X25519Identity, path: String): JSONObject? = try {
        val out = ByteArrayOutputStream()
        phone.read(path).use { plainly { Age.decryptStream(listOf(key), it, out) } }
        JSONObject(out.toByteArray().decodeToString())
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }

    // Encrypts, reads it back and compares. Only then may the normal file go.
    suspend fun add(item: Item, folder: String = "") {
        if (holds(item)) throw Trouble(R.string.locked_itself)
        val key = identity ?: throw Trouble(R.string.locked_shut)
        val context = coroutineContext
        val id = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val between = at(partName())
        var isWhole = false
        try {
            val before = MessageDigest.getInstance("SHA-256")
            var count = 0L
            plainly {
                Age.encryptStream(listOf(key.recipient()), phone.write(between, sync = true)).use { output ->
                    item.place.read(item.path).use { input ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            context.ensureActive()
                            val length = input.read(buffer)
                            if (length < 0) break
                            before.update(buffer, 0, length)
                            count += length
                            output.write(buffer, 0, length)
                        }
                    }
                }
            }
            val after = MessageDigest.getInstance("SHA-256")
            plainly {
                phone.read(between).use { input ->
                    Age.decryptStream(listOf(key), input, object : OutputStream() {
                        override fun write(b: Int) = after.update(b.toByte())
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            context.ensureActive()
                            after.update(b, off, len)
                        }
                    })
                }
            }
            if (!before.digest().contentEquals(after.digest())) throw Trouble(R.string.not_whole)
            val about = JSONObject().put("name", item.name).put("size", if (item.size >= 0) item.size else count).put("changed", item.changed).put("folder", folder).toString()
            writeWhole(id + NAME_ENDING) { plainly { Age.encryptStream(listOf(key.recipient()), ByteArrayInputStream(about.toByteArray()), it) } }
            phone.rename(between, at(id + SEALED_ENDING))
            isWhole = true
        } finally {
            if (!isWhole) {
                quietly { phone.remove(between) }
                quietly { phone.remove(at(id + NAME_ENDING)) }
            }
        }
    }

    // A text that was written here, so it is never anywhere unlocked. id: null for a new one.
    // The old one stays until the new one was read again. Gives back the id.
    @Synchronized
    fun write(id: String?, name: String, bytes: ByteArray, folder: String = ""): String {
        val key = identity ?: throw Trouble(R.string.locked_shut)
        val known = if (id == null) null else files.find { it.id == id } ?: throw Trouble(R.string.file_gone)
        val own = id ?: ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val file = at(own + SEALED_ENDING)
        val between = at(partName())
        var isWhole = false
        try {
            plainly { Age.encryptStream(listOf(key.recipient()), phone.write(between, sync = true)).use { it.write(bytes) } }
            val again = ByteArrayOutputStream()
            phone.read(between).use { plainly { Age.decryptStream(listOf(key), it, again) } }
            if (!again.toByteArray().contentEquals(bytes)) throw Trouble(R.string.not_whole)
            val about = JSONObject().put("name", known?.name ?: name).put("size", bytes.size.toLong()).put("changed", System.currentTimeMillis()).put("folder", known?.folder ?: folder).toString()
            fun writeAbout(to: OutputStream) = plainly { Age.encryptStream(listOf(key.recipient()), ByteArrayInputStream(about.toByteArray()), to) }
            if (id == null) {
                writeWhole(own + NAME_ENDING, ::writeAbout)
                phone.rename(between, file)
            } else {
                if (phone.item(file) == null) throw Trouble(R.string.file_gone)
                phone.replace(between, file)
            }
            isWhole = true
            // Only its size and date are old if this fails
            if (id != null) quietly {
                val next = at(partName())
                try {
                    phone.write(next, sync = true).use(::writeAbout)
                    phone.replace(next, at(own + NAME_ENDING))
                } catch (e: IOException) {
                    quietly { phone.remove(next) }
                }
            }
            phone.settle(this.folder)
            return own
        } finally {
            if (!isWhole) {
                quietly { phone.remove(between) }
                if (id == null) quietly { phone.remove(at(own + NAME_ENDING)) }
            }
        }
    }

    // Back to a normal file, which is whole before the locked one goes
    suspend fun takeOut(file: LockedFile, to: String): String {
        val key = identity ?: throw Trouble(R.string.locked_shut)
        val context = coroutineContext
        val between = phone.child(to, partName())
        var isWhole = false
        try {
            plainly {
                phone.read(at(file.id + SEALED_ENDING)).use { input ->
                    val output = phone.write(between, sync = true)
                    Age.decryptStream(listOf(key), input, object : OutputStream() {
                        override fun write(b: Int) = output.write(b)
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            context.ensureActive()
                            output.write(b, off, len)
                        }

                        override fun close() = output.close()
                    })
                }
            }
            if (file.changed > 0) quietly { phone.setTime(between, file.changed) }
            val path = phone.child(to, phone.freeName(to, file.name, false))
            phone.rename(between, path)
            isWhole = true
            remove(file)
            return path
        } finally {
            if (!isWhole) quietly { phone.remove(between) }
        }
    }

    fun remove(file: LockedFile) {
        phone.remove(at(file.id + SEALED_ENDING))
        quietly { phone.remove(at(file.id + NAME_ENDING)) }
    }

    // For other apps: any part of the file, without writing a readable copy anywhere
    class Opened(private val file: RandomAccessFile, private val open: SeekableDecrypt) {
        val size get() = open.plaintextSize

        // The last piece that was decrypted is still in memory, and would be given out
        private var isShut = false

        @Synchronized
        fun read(at: Long, length: Int, to: ByteArray): Int {
            if (isShut) throw IOException("Locked")
            val part = ByteArray(minOf(length.toLong(), (size - at).coerceAtLeast(0)).toInt())
            if (part.isEmpty()) return 0
            val count = plainly { open.readAt(part, at) }
            part.copyInto(to, 0, 0, count)
            return count
        }

        @Synchronized
        fun close() {
            isShut = true
            file.close()
        }
    }

    fun openToRead(id: String): Opened {
        if (!isOpen) throw Trouble(R.string.locked_shut)
        val key = identity ?: throw Trouble(R.string.locked_shut)
        val file = RandomAccessFile(at(id + SEALED_ENDING), "r")
        try {
            return Opened(file, plainly { Age.decryptSeekable(listOf(key), RandomAccessSource.of(file.channel), file.length()) })
        } catch (e: IOException) {
            file.close()
            throw e
        }
    }

    // The fingerprint. Android asks for it before each use of its key.
    private fun guard() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ALIAS, null) as SecretKey?

    fun cipherToKeep(): Cipher {
        val made = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                    .build(),
            )
        }.generateKey()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, made) }
    }

    fun keepFor(cipher: Cipher) {
        val key = identity ?: throw Trouble(R.string.locked_shut)
        val sealed = cipher.doFinal(key.encodeToString().toByteArray())
        store.edit {
            putString("key", Base64.encodeToString(sealed, Base64.NO_WRAP))
            putString("start", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
        }
        isFingerprintOn = true
    }

    // null: Android threw its key away, for example because of a new finger. The password still works.
    fun cipherToOpen(): Cipher? = try {
        val start = Base64.decode(store.getString("start", null).orEmpty(), Base64.NO_WRAP)
        guard()?.let { key -> Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, start)) } }.also { if (it == null) forget() }
    } catch (_: KeyPermanentlyInvalidatedException) {
        forget()
        null
    } catch (_: GeneralSecurityException) {
        null
    }

    fun openWith(cipher: Cipher) {
        val sealed = Base64.decode(store.getString("key", null).orEmpty(), Base64.NO_WRAP)
        val key = try {
            cipher.doFinal(sealed).decodeToString()
        } catch (e: GeneralSecurityException) {
            forget()
            throw Trouble(R.string.fingerprint_gone, e)
        }
        openWith(key)
    }

    fun forget() {
        store.edit { clear() }
        quietly { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
        isFingerprintOn = false
    }
}

// What is in the locked folder, to look at inside this app. Paths are the names it has on the storage.
class LockedPlace(private val locked: Locked) : Place {
    override val id = "locked"
    fun itemOf(file: LockedFile) = Item(this, file.id, file.name, false, file.size, file.changed)

    override fun canChange(path: String) = false
    override fun list(path: String): List<Item> = locked.files.map(::itemOf)
    override fun item(path: String): Item? = locked.files.find { it.id == path }?.let(::itemOf)
    override fun read(path: String): InputStream {
        val opened = locked.openToRead(path)
        return object : InputStream() {
            private var at = 0L
            override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                val part = ByteArray(minOf(len, 256 * 1024))
                val count = opened.read(at, part.size, part)
                if (count <= 0) return -1
                part.copyInto(b, off, 0, count)
                at += count
                return count
            }

            override fun close() = opened.close()
        }
    }

    private fun never(): Nothing = throw Trouble(R.string.read_only)
    override fun write(path: String, sync: Boolean): OutputStream = never()
    override fun makeFolder(path: String): Unit = never()
    override fun rename(from: String, to: String): Unit = never()
    override fun remove(path: String): Unit = never()
    override fun setTime(path: String, time: Long): Unit = never()
}
