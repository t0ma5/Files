// A copy of a photo that doesn't say where it was taken. The original is only read.
//
// A location hides in many places: in the Exif data, in the notes of the maker, in XMP, in a film behind the photo. So nothing is searched and
// taken out. Only what is needed to draw the picture is copied, and then a few harmless details are written anew.
package files.app.data

import androidx.exifinterface.media.ExifInterface
import files.app.R
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile

// No time zone: it says a little about the place
private val harmless = listOf(
    ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_DATETIME, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
    ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH,
)

// Trouble with location_stays: not a kind of picture that this can do. What is in "to" by then must be thrown away.
fun copyWithoutLocation(item: Item, to: File) {
    val kept = try {
        item.place.read(item.path).use { input -> ExifInterface(BufferedInputStream(input)).let { exif -> harmless.mapNotNull { tag -> exif.getAttribute(tag)?.let { tag to it } } } }
    } catch (_: IOException) {
        emptyList()
    } catch (_: RuntimeException) {
        emptyList()
    } catch (_: OutOfMemoryError) {
        emptyList()
    }
    try {
        DataInputStream(BufferedInputStream(item.place.read(item.path))).use { input -> DataOutputStream(to.outputStream().buffered()).use { output -> onlyPicture(input, output) } }
        shorten(to)
    } catch (e: EOFException) {
        throw Trouble(R.string.cant_show, e)
    }
    try {
        val exif = ExifInterface(to)
        // 0 and 1: as it is
        val written = kept.filter { (tag, value) -> tag != ExifInterface.TAG_ORIENTATION || value != "0" && value != "1" }
        if (written.isNotEmpty()) {
            for ((tag, value) in written) exif.setAttribute(tag, value)
            exif.saveAttributes()
        }
        val now = ExifInterface(to)
        if (now.latLong != null || now.getAttribute(ExifInterface.TAG_GPS_LATITUDE) != null || now.getAttribute(ExifInterface.TAG_XMP) != null) throw Trouble(R.string.location_stays)
    } catch (e: RuntimeException) {
        throw Trouble(R.string.location_stays, e)
    } catch (e: OutOfMemoryError) {
        throw Trouble(R.string.location_stays, e)
    }
}

private fun onlyPicture(input: DataInputStream, output: DataOutputStream) {
    val start = ByteArray(2)
    input.readFully(start)
    when (start[0].toInt() and 0xFF to (start[1].toInt() and 0xFF)) {
        0xFF to 0xD8 -> jpeg(input, output)
        0x89 to 'P'.code -> png(input, output)
        'R'.code to 'I'.code -> webp(input, output)
        else -> throw Trouble(R.string.location_stays)
    }
}

private fun ByteArray.begins(word: String) = size >= word.length && word.indices.all { this[it].toInt() == word[it].code }

private const val JPEG_END = 0xD9

private fun jpeg(input: DataInputStream, output: DataOutputStream) {
    output.writeShort(0xFFD8)
    var marker = nextMarker(input)
    while (marker != JPEG_END) {
        if (marker == 0x01 || marker in 0xD0..0xD7) {
            output.writeShort(0xFF00 or marker)
            marker = nextMarker(input)
            continue
        }
        val length = input.readUnsignedShort()
        if (length < 2) throw Trouble(R.string.cant_show)
        val body = ByteArray(length - 2)
        input.readFully(body)
        val isKept = when (marker) {
            0xE0 -> body.begins("JFIF")
            // The colors
            0xE2 -> body.begins("ICC_PROFILE")
            0xEE -> body.begins("Adobe")
            in 0xE1..0xEF, 0xFE -> false
            else -> true
        }
        if (isKept) {
            output.writeShort(0xFF00 or marker)
            output.writeShort(length)
            output.write(body)
        }
        marker = if (marker == 0xDA) scan(input, output) else nextMarker(input)
    }
    // What comes after the end is not copied: a film, or a second picture with details of its own
    output.writeShort(0xFF00 or JPEG_END)
}

private fun nextMarker(input: DataInputStream): Int {
    if (input.readUnsignedByte() != 0xFF) throw Trouble(R.string.cant_show)
    var marker = 0xFF
    while (marker == 0xFF) marker = input.readUnsignedByte()
    return marker
}

// The dots themselves, up to the next marker. One that was cut off ends where it ends.
private fun scan(input: DataInputStream, output: DataOutputStream): Int {
    while (true) {
        val byte = input.read()
        if (byte < 0) return JPEG_END
        if (byte != 0xFF) {
            output.write(byte)
            continue
        }
        var marker = 0xFF
        while (marker == 0xFF) marker = input.read()
        when (marker) {
            -1 -> return JPEG_END
            0x00, in 0xD0..0xD7 -> output.writeShort(0xFF00 or marker)
            else -> return marker
        }
    }
}

private val pngParts = setOf("tRNS", "gAMA", "cHRM", "sRGB", "iCCP", "cICP", "mDCV", "cLLI", "sBIT", "pHYs", "bKGD", "hIST", "acTL", "fcTL", "fdAT")

private fun png(input: DataInputStream, output: DataOutputStream) {
    val rest = ByteArray(6)
    input.readFully(rest)
    if (!rest.begins("NG")) throw Trouble(R.string.location_stays)
    output.writeByte(0x89)
    output.writeByte('P'.code)
    output.write(rest)
    while (true) {
        val length = input.readInt()
        if (length < 0) throw Trouble(R.string.cant_show)
        val name = ByteArray(4)
        input.readFully(name)
        val word = String(name, Charsets.ISO_8859_1)
        // Large first letter: nobody can draw it without
        val isKept = word[0] in 'A'..'Z' || word in pngParts
        if (isKept) {
            output.writeInt(length)
            output.write(name)
        }
        // With its checksum
        copy(input, output.takeIf { isKept }, length + 4L)
        if (word == "IEND") return
    }
}

private val webpParts = setOf("VP8 ", "VP8L", "VP8X", "ALPH", "ANIM", "ANMF", "ICCP")

private fun webp(input: DataInputStream, output: DataOutputStream) {
    val rest = ByteArray(10)
    input.readFully(rest)
    if (!rest.begins("FF") || String(rest, 6, 4, Charsets.ISO_8859_1) != "WEBP") throw Trouble(R.string.location_stays)
    output.write("RI".toByteArray())
    output.write(rest)
    var left = Integer.reverseBytes(DataInputStream(rest.inputStream(2, 4)).readInt()).toLong().and(0xFFFFFFFFL) - 4
    while (left >= 8) {
        val name = ByteArray(4)
        input.readFully(name)
        val length = Integer.reverseBytes(input.readInt()).toLong() and 0xFFFFFFFFL
        val whole = length + length % 2
        left -= 8 + whole
        val word = String(name, Charsets.ISO_8859_1)
        val isKept = word in webpParts
        if (isKept) {
            output.write(name)
            output.writeInt(Integer.reverseBytes(length.toInt()))
        }
        if (word == "VP8X" && whole >= 1) {
            // It says that there are details: 8 Exif, 4 XMP
            output.writeByte(input.readUnsignedByte() and 0x0C.inv())
            copy(input, output, whole - 1)
        } else {
            copy(input, output.takeIf { isKept }, whole)
        }
    }
}

// A WebP file says at its beginning how long it is
private fun shorten(file: File) = RandomAccessFile(file, "rw").use {
    val start = ByteArray(4)
    if (it.length() < 12) return@use
    it.readFully(start)
    if (start.begins("RIFF")) it.writeInt(Integer.reverseBytes((it.length() - 8).toInt()))
}

private fun copy(input: DataInputStream, output: OutputStream?, length: Long) {
    val buffer = ByteArray(64 * 1024)
    var left = length
    while (left > 0) {
        val count = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
        if (count < 0) throw EOFException()
        output?.write(buffer, 0, count)
        left -= count
    }
}
