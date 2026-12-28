// Reading and saving texts without changing what the user didn't touch: letters, line ends and the mark at the beginning stay
package files.app.data

import files.app.R
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

// Larger ones can only be read: a text field for them is too slow on a phone
const val MOST_TO_EDIT = 500_000
private const val MOST_TO_READ = 5_000_000

// text: with "\n" only. isWhole: false when only the beginning was read.
class TextFile(val text: String, val charset: Charset, val hasMark: Boolean, val lineEnd: String, val isWhole: Boolean, val canEdit: Boolean)

private val marks = listOf(
    StandardCharsets.UTF_8 to byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()),
    StandardCharsets.UTF_16LE to byteArrayOf(0xFF.toByte(), 0xFE.toByte()),
    StandardCharsets.UTF_16BE to byteArrayOf(0xFE.toByte(), 0xFF.toByte()),
)

private fun markOf(charset: Charset) = marks.first { it.first == charset }.second

fun readText(input: InputStream): TextFile {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var isWhole = true
    while (true) {
        val length = input.read(buffer)
        if (length < 0) break
        if (out.size() + length > MOST_TO_READ) {
            out.write(buffer, 0, MOST_TO_READ - out.size())
            isWhole = false
            break
        }
        out.write(buffer, 0, length)
    }
    return textOf(out.toByteArray(), isWhole)
}

fun textOf(bytes: ByteArray, isWhole: Boolean = true): TextFile {
    val marked = marks.find { (_, mark) -> bytes.size >= mark.size && mark.indices.all { bytes[it] == mark[it] } }
    val start = marked?.second?.size ?: 0
    var charset = marked?.first ?: StandardCharsets.UTF_8
    // Cut off in the middle of a letter, the end can't be read. Then a few bytes less.
    val end = if (isWhole) bytes.size else lastWhole(bytes, charset)
    val raw = try {
        charset.newDecoder().decode(ByteBuffer.wrap(bytes, start, end - start)).toString()
    } catch (_: CharacterCodingException) {
        // Each byte is a letter there, so nothing is lost when it is saved again
        charset = StandardCharsets.ISO_8859_1
        String(bytes, 0, end, charset)
    }
    val hasMark = marked != null && charset == marked.first
    val windows = Regex("\r\n").findAll(raw).count()
    val all = raw.count { it == '\n' }
    val alone = raw.count { it == '\r' } - windows
    val lineEnd = if (windows > 0) "\r\n" else "\n"
    // A mixture would be made even by saving. Zeros are not text at all.
    val isEven = alone == 0 && (windows == 0 || windows == all)
    val canEdit = isWhole && bytes.size <= MOST_TO_EDIT && isEven && '\u0000' !in raw
    return TextFile(raw.replace("\r\n", "\n"), charset, hasMark, lineEnd, isWhole, canEdit)
}

private fun lastWhole(bytes: ByteArray, charset: Charset): Int {
    if (charset != StandardCharsets.UTF_8) return bytes.size / 2 * 2
    var end = bytes.size
    // Back to the first byte of the last letter
    while (end > 0 && bytes.size - end < 4 && bytes[end - 1].toInt() and 0xC0 == 0x80) end--
    return if (end > 0 && bytes[end - 1].toInt() and 0x80 != 0) end - 1 else end
}

// The bytes to save. An old kind of writing doesn't know all letters. Changing it would break the others, if it was guessed wrong.
fun bytesOf(text: String, like: TextFile): ByteArray {
    val whole = if (like.lineEnd == "\n") text else text.replace("\n", like.lineEnd)
    if (!like.charset.newEncoder().canEncode(whole)) throw Trouble(R.string.letter_unknown)
    val bytes = whole.toByteArray(like.charset)
    return if (like.hasMark) markOf(like.charset) + bytes else bytes
}

// The new one takes the place of the old one in one step, so there is never half a file
fun saveText(item: Item, bytes: ByteArray) {
    val place = item.place
    if (place !is PhonePlace) throw Trouble(R.string.read_only)
    val between = place.child(place.parent(item.path)!!, partName())
    try {
        place.write(between, sync = true).use { it.write(bytes) }
        place.replace(between, item.path)
    } catch (e: java.io.IOException) {
        quietly { place.remove(between) }
        throw e
    }
}
