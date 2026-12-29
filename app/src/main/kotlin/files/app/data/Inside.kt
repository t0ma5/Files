// What is known about a file from inside it: when a photo was taken, who sings, what an app may do
package files.app.data

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.annotation.StringRes
import androidx.exifinterface.media.ExifInterface
import files.app.R
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

class Known(@param:StringRes val name: Int, val value: String, val isCode: Boolean = false)

// Only for files on the phone. What can't be read is left out.
fun insideOf(context: Context, item: Item): List<Known> {
    val file = File(item.path)
    val found = ArrayList<Known>()
    fun attempt(block: () -> Unit) {
        try {
            block()
        } catch (_: IOException) {
        } catch (_: RuntimeException) {
            // A broken file has no details
        } catch (_: OutOfMemoryError) {
        }
    }
    when (kindOf(item.name)) {
        Kind.PICTURE -> {
            attempt { measures(file)?.let { found += Known(R.string.measures, it) } }
            attempt { found += aboutPhoto(context, ExifInterface(file)) }
        }
        Kind.VIDEO, Kind.MUSIC -> attempt { found += aboutMedia(file) }
        Kind.APP -> if (endingOf(item.name) == "apk") attempt { found += aboutApp(context, file) }
        else -> Unit
    }
    return found
}

private fun measures(file: File): String? {
    // Stops as soon as the size is known, nothing is drawn
    class Enough : RuntimeException()
    var size: String? = null
    try {
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { _, info, _ ->
            size = "${info.size.width} × ${info.size.height}"
            throw Enough()
        }
    } catch (_: Enough) {
    }
    return size
}

// Photos

private val exifTime = Regex("([0-9]{4}):([0-9]{2}):([0-9]{2}) ([0-9]{2}):([0-9]{2}):([0-9]{2}).*")

// "2026:07:14 15:30:12", the clock of the place where it was taken. Some cameras write zeros.
fun exifTimeOf(text: String?): LocalDateTime? {
    val (year, month, day, hour, minute, second) = exifTime.matchEntire(text.orEmpty().trim())?.destructured ?: return null
    return try {
        LocalDateTime.of(year.toInt(), month.toInt(), day.toInt(), hour.toInt(), minute.toInt(), second.toInt()).takeIf { it.year > 1900 }
    } catch (_: DateTimeException) {
        null
    }
}

// Not the date of the last change, which some programs write next to it
private fun takenAt(exif: ExifInterface) = exifTimeOf(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)) ?: exifTimeOf(exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED))

private fun aboutPhoto(context: Context, exif: ExifInterface): List<Known> = listOfNotNull(
    takenAt(exif)?.let { Known(R.string.taken, exactTime(it)) },
    // "Canon" and "Canon EOS R6"
    exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() }?.let { model ->
        val make = exif.getAttribute(ExifInterface.TAG_MAKE).orEmpty().trim()
        Known(R.string.camera, if (make.isEmpty() || model.startsWith(make, ignoreCase = true)) model else "$make $model")
    },
    Known(R.string.location, exif.latLong?.let { String.format(Locale.ROOT, "%.5f, %.5f", it[0], it[1]) } ?: context.getString(R.string.no_location)),
)

// Films and songs

private val filmTime = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT)

// "20260714T123012.000Z", in the time of London. Files without a date say 1904 or 1970.
fun filmTimeOf(text: String?, zone: ZoneId = ZoneId.systemDefault()): LocalDateTime? = try {
    text?.trim()?.takeIf { it.length >= 15 }?.let { LocalDateTime.parse(it.take(15), filmTime).atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime() }?.takeIf { it.year > 1980 }
} catch (_: DateTimeException) {
    null
}

private fun MediaMetadataRetriever.get(key: Int) = extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }

private fun aboutMedia(file: File): List<Known> = MediaMetadataRetriever().use { media ->
    media.setDataSource(file.path)
    val width = media.get(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
    val height = media.get(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
    listOfNotNull(
        if (width != null && height != null) Known(R.string.measures, "$width × $height") else null,
        media.get(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { Known(R.string.length, lengthText(it)) },
        if (width != null) filmTimeOf(media.get(MediaMetadataRetriever.METADATA_KEY_DATE))?.let { Known(R.string.taken, exactTime(it)) } else null,
        media.get(MediaMetadataRetriever.METADATA_KEY_TITLE)?.let { Known(R.string.song, it) },
        media.get(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.let { Known(R.string.artist, it) },
        media.get(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.let { Known(R.string.album, it) },
    )
}

// Names

private val nameTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss", Locale.ROOT)

// "2026-07-14 15.30.12" or "Artist - Title", without the ending. null: nothing is known.
fun nameInside(item: Item): String? = try {
    when (kindOf(item.name)) {
        Kind.PICTURE -> takenAt(ExifInterface(File(item.path)))?.let(nameTime::format)
        Kind.VIDEO -> MediaMetadataRetriever().use { media ->
            media.setDataSource(item.path)
            filmTimeOf(media.get(MediaMetadataRetriever.METADATA_KEY_DATE))?.let(nameTime::format)
        }
        Kind.MUSIC -> MediaMetadataRetriever().use { media ->
            media.setDataSource(item.path)
            media.get(MediaMetadataRetriever.METADATA_KEY_TITLE)?.let { title -> listOfNotNull(media.get(MediaMetadataRetriever.METADATA_KEY_ARTIST), title).joinToString(" - ") }
        }
        else -> null
    }
} catch (_: IOException) {
    null
} catch (_: RuntimeException) {
    null
} catch (_: OutOfMemoryError) {
    null
}

fun hasNameInside(item: Item) = item.place is PhonePlace && !item.isFolder && kindOf(item.name) in setOf(Kind.PICTURE, Kind.VIDEO, Kind.MUSIC)

// Apps

private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

// The newest certificates of those who signed it
private fun signersOf(info: PackageInfo): List<ByteArray> {
    val signing = info.signingInfo ?: return emptyList()
    val all = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory?.takeLast(1)?.toTypedArray()
    return all.orEmpty().map { it.toByteArray() }
}

private fun aboutApp(context: Context, file: File): List<Known> {
    val manager = context.packageManager
    val info = manager.getPackageArchiveInfo(file.path, PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES) ?: return emptyList()
    val found = ArrayList<Known>()
    info.applicationInfo?.let { app ->
        // Without them Android looks for the name in this app
        app.sourceDir = file.path
        app.publicSourceDir = file.path
        found += Known(R.string.app, app.loadLabel(manager).toString().trim().take(200))
        if (app.minSdkVersion > Build.VERSION.SDK_INT) found += Known(R.string.works_here, context.getString(R.string.needs_newer))
    }
    found += Known(R.string.app_id, info.packageName, isCode = true)
    found += Known(R.string.version, listOfNotNull(info.versionName, "(${info.longVersionCode})").joinToString(" "))
    val there = try {
        manager.getPackageInfo(info.packageName, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
    found += Known(
        R.string.installed,
        when {
            there == null -> context.getString(R.string.installed_not)
            there.longVersionCode == info.longVersionCode -> context.getString(R.string.installed_same)
            else -> context.getString(if (there.longVersionCode < info.longVersionCode) R.string.installed_older else R.string.installed_newer, there.versionName ?: there.longVersionCode.toString())
        },
    )
    val signers = signersOf(info)
    if (there != null && signers.isNotEmpty()) {
        // Knows also makers that changed their key
        val isSame = signers.all { manager.hasSigningCertificate(info.packageName, sha256(it), PackageManager.CERT_INPUT_SHA256) }
        found += Known(R.string.maker, context.getString(if (isSame) R.string.maker_same else R.string.maker_other))
    }
    for (one in signers) found += Known(R.string.fingerprint_of_app, sha256(one).joinToString(":") { "%02X".format(it) }, isCode = true)
    found += permissionsOf(context, info)
    return found
}

private fun permissionsOf(context: Context, info: PackageInfo): List<Known> {
    val manager = context.packageManager
    val asked = ArrayList<String>()
    val others = ArrayList<String>()
    for (name in info.requestedPermissions.orEmpty().distinct()) {
        val about = try {
            manager.getPermissionInfo(name, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        val label = about?.loadLabel(manager)?.toString()?.takeIf { it.isNotBlank() && it != name }?.replaceFirstChar { it.uppercase() } ?: name.substringAfterLast('.')
        // What Android asks the user about, in a box or on a page of its settings
        val isAsked = about != null && (about.protection == PermissionInfo.PROTECTION_DANGEROUS || about.protectionFlags and PermissionInfo.PROTECTION_FLAG_APPOP != 0)
        (if (isAsked) asked else others) += label
    }
    fun text(all: List<String>) = all.distinct().sorted().joinToString("\n").ifEmpty { context.getString(R.string.nothing) }
    return listOf(Known(R.string.may_ask_for, text(asked)), Known(R.string.other_permissions, text(others)))
}
