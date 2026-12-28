// Files in the format of age (age-encryption.org), by kage. The same files open with Sage, page, wsage and age itself.
package files.app.data

import files.app.R
import java.io.BufferedReader
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader
import kage.Age
import kage.Identity
import kage.Recipient
import kage.crypto.scrypt.ScryptIdentity
import kage.crypto.scrypt.ScryptRecipient
import kage.errors.StreamException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

const val SEALED_ENDING = ".age"

// Guessing one password needs 64 MB and a moment. The usual 18 needs 256 MB, which some phones don't give to one app.
private const val WORK = 16
private const val MOST_WORK = 18

// How a file is locked
enum class Lock { PASSWORD, KEY, NONE }

// Looks only at the beginning of the file
fun lockOf(input: InputStream): Lock {
    val head = ByteArray(200)
    var length = 0
    while (length < head.size) {
        val count = input.read(head, length, head.size - length)
        if (count < 0) break
        length += count
    }
    val text = String(head, 0, length, Charsets.ISO_8859_1)
    return when {
        text.startsWith("age-encryption.org/v1") -> if ("-> scrypt " in text) Lock.PASSWORD else Lock.KEY
        // As text: what is inside can't be seen without reading more, so both are possible
        text.trimStart().startsWith("-----BEGIN AGE ENCRYPTED FILE-----") -> {
            val code = text.substringAfter("-----BEGIN AGE ENCRYPTED FILE-----").filterNot { it.isWhitespace() }
            val start = runCatching { java.util.Base64.getDecoder().decode(code.take(code.length / 4 * 4)).decodeToString() }.getOrDefault("")
            if ("-> scrypt " in start) Lock.PASSWORD else Lock.KEY
        }
        else -> Lock.NONE
    }
}

fun passwordRecipient(password: String): List<Recipient> = listOf(ScryptRecipient(password.toByteArray(), WORK))
fun passwordIdentity(password: String): List<Identity> = listOf(ScryptIdentity(password.toByteArray(), MOST_WORK))

// "age1...", one in each line. null: there is something else in it
fun recipientsIn(text: String): List<Recipient>? = try {
    Age.parseRecipients(BufferedReader(StringReader(text.trim())))
} catch (_: Exception) {
    null
}

// "AGE-SECRET-KEY-1...", also with the comments of a key file
fun identitiesIn(text: String): List<Identity>? = try {
    Age.parseIdentities(BufferedReader(StringReader(text.trim())))
} catch (_: Exception) {
    null
}

// Stops reading when the job was cancelled
private class Checked(input: InputStream, private val check: () -> Unit) : FilterInputStream(input) {
    override fun read(): Int {
        check()
        return super.read()
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        check()
        return super.read(b, off, len)
    }
}

// kage has errors of its own for everything
inline fun <T> plainly(block: () -> T): T = try {
    block()
} catch (e: IOException) {
    throw e
} catch (e: CancellationException) {
    throw e
} catch (e: StreamException) {
    throw Trouble(R.string.sealed_broken, e)
} catch (e: OutOfMemoryError) {
    throw Trouble(R.string.no_memory, e)
} catch (e: Exception) {
    throw Trouble(R.string.wrong_key, e)
}

// Writes a file beside the other, under a temporary name until it is whole
private suspend fun beside(item: Item, folder: String, name: String, make: suspend (Place, (Boolean) -> OutputStream) -> Unit): String {
    val place = item.place
    val first = if (place.usesParts) partName() else place.freeName(folder, name, false)
    val between = place.child(folder, first)
    var isMade = false
    var isWhole = false
    try {
        make(place) { sync -> place.write(between, sync).also { isMade = true } }
        coroutineContext.ensureActive()
        if (!place.usesParts) {
            isWhole = true
            return between
        }
        val to = place.child(folder, place.freeName(folder, name, false))
        place.rename(between, to)
        isWhole = true
        return to
    } finally {
        // If it was never made, what is there belongs to somebody else
        if (isMade && !isWhole) quietly { place.remove(between) }
    }
}

suspend fun seal(item: Item, recipients: List<Recipient>): String {
    val context = coroutineContext
    return beside(item, item.place.parent(item.path)!!, item.name + SEALED_ENDING) { place, write ->
        plainly {
            place.read(item.path).use { input -> Age.encryptStream(recipients, Checked(input) { context.ensureActive() }, write(true)) }
        }
    }
}

suspend fun unseal(item: Item, identities: List<Identity>): String {
    val context = coroutineContext
    val name = if (item.name.endsWith(SEALED_ENDING, ignoreCase = true) && item.name.length > SEALED_ENDING.length) item.name.dropLast(SEALED_ENDING.length) else item.name + ".open"
    return beside(item, item.place.parent(item.path)!!, name) { place, write ->
        plainly {
            place.read(item.path).use { input -> Age.decryptStream(identities, Checked(input) { context.ensureActive() }, write(false)) }
        }
    }
}
