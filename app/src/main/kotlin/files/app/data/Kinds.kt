// What a file is, by its ending. Android's own table is asked for what is missing here.
package files.app.data

import android.webkit.MimeTypeMap
import androidx.annotation.StringRes
import files.app.R

enum class Kind(@param:StringRes val text: Int) {
    PICTURE(R.string.pictures), VIDEO(R.string.videos), MUSIC(R.string.music), DOCUMENT(R.string.documents), ARCHIVE(R.string.archives), APP(R.string.apps), OTHER(R.string.others)
}

private val endings = mapOf(
    Kind.PICTURE to "jpg jpeg png gif webp heic heif avif jxl bmp svg dng raw cr2 nef arw tif tiff",
    Kind.VIDEO to "mp4 mkv webm mov avi 3gp m4v mpg mpeg ts wmv flv",
    Kind.MUSIC to "mp3 m4a aac flac ogg opus wav wma amr mid midi",
    Kind.DOCUMENT to "pdf doc docx odt rtf xls xlsx ods csv ppt pptx odp epub mobi txt md",
    Kind.ARCHIVE to "zip 7z rar tar gz tgz bz2 tbz2 xz txz zst tzst cab iso cpio lha lzh xar",
    Kind.APP to "apk apks apkm xapk",
).flatMap { (kind, all) -> all.split(' ').map { it to kind } }.toMap()

fun kindOf(name: String) = endings[endingOf(name)] ?: Kind.OTHER

// Endings that open in the text page
private val texts = ("txt md markdown log csv tsv json xml html htm css js ts kt kts java py sh bat ps1 c h cpp hpp cs go rs rb php sql ini cfg conf properties gradle toml yaml yml " +
    "srt vtt gitignore env tex bib nfo m3u m3u8 pem pub asc").split(' ').toSet()

fun isText(name: String) = endingOf(name) in texts && kindOf(name) != Kind.VIDEO || name.startsWith(".") && '.' !in name.drop(1)

fun isPdf(name: String) = endingOf(name) == "pdf"
fun isMarkdown(name: String) = endingOf(name) in setOf("md", "markdown")

// Pictures that Android can read by itself
fun canDraw(name: String) = endingOf(name) in setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif", "bmp")

// What libarchive can look into. A single file in .gz without .tar is not an archive.
fun isArchive(name: String): Boolean {
    val ending = splitName(name).second.lowercase()
    return ending in setOf(".zip", ".7z", ".rar", ".tar", ".tgz", ".tbz2", ".txz", ".tzst", ".cab", ".iso", ".cpio", ".lha", ".lzh", ".xar") || ending.startsWith(".tar.")
}

// These are ZIP files inside, although they open with another app
fun hidesArchive(name: String) = endingOf(name) in setOf("apk", "apks", "apkm", "xapk", "jar", "docx", "xlsx", "pptx", "odt", "ods", "odp", "epub", "cbz", "cbr")

fun mimeOf(name: String): String {
    val ending = endingOf(name)
    return when (ending) {
        "apk" -> "application/vnd.android.package-archive"
        "md", "markdown", "log", "ini", "conf", "cfg", "properties", "kt", "yml", "yaml", "toml" -> "text/plain"
        "" -> "application/octet-stream"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ending) ?: "application/octet-stream"
    }
}

fun mimeOf(names: List<String>): String {
    val all = names.map(::mimeOf).distinct()
    if (all.size == 1) return all[0]
    val groups = all.map { it.substringBefore('/') }.distinct()
    return if (groups.size == 1) groups[0] + "/*" else "*/*"
}
