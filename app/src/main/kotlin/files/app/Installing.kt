// Apps that come in several parts: XAPK, APKS and APKM are ZIP files with one APK for the app and more for languages and
// kinds of phones. Android's own installer only takes them all at once. It checks them, and asks the user.
package files.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import files.app.data.Trouble
import files.app.data.endingOf
import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

private val kinds = setOf("arm64_v8a", "armeabi_v7a", "armeabi", "x86", "x86_64")

// hasData: large files of a game, which only the app itself can put in their place
class AppParts(val names: List<String>, val hasData: Boolean)

fun comesInParts(name: String) = endingOf(name) in setOf("xapk", "apks", "apkm")

// The processor a part is for: "config.arm64_v8a.apk", "split_config.x86.apk". null: for all
private fun processorOf(name: String): String? {
    val words = name.lowercase().removeSuffix(".apk").replace('-', '_')
    return kinds.sortedByDescending { it.length }.find { words.endsWith(".$it") || words.endsWith("_$it") }
}

fun partsIn(file: File): AppParts = try {
    ZipFile(file).use { zip ->
        val all = zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
        // For developers: holds the same app many times, and a program has to choose
        if ("toc.pb" in all) throw Trouble(R.string.parts_for_developers)
        val mine = Build.SUPPORTED_ABIS.map { it.replace('-', '_') }
        val parts = all.filter { endingOf(it) == "apk" }.filter { name -> processorOf(name).let { it == null || it in mine } }
        if (parts.isEmpty() || parts.size > 500) throw Trouble(R.string.parts_broken)
        AppParts(parts, all.any { endingOf(it) == "obb" })
    }
} catch (e: ZipException) {
    throw Trouble(R.string.parts_broken, e)
}

// Gives the parts to Android. What happens then comes to InstallReceiver.
suspend fun install(app: FilesApp, file: File, parts: AppParts, onPart: (Float) -> Unit) {
    val installer = app.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    val id = installer.createSession(params)
    var isGiven = false
    try {
        installer.openSession(id).use { session ->
            ZipFile(file).use { zip ->
                val buffer = ByteArray(256 * 1024)
                val all = parts.names.sumOf { zip.getEntry(it).size.coerceAtLeast(0) }.coerceAtLeast(1)
                var done = 0L
                parts.names.forEachIndexed { i, name ->
                    // Names in the ZIP file are never used as names of files
                    session.openWrite("$i.apk", 0, -1).use { output ->
                        zip.getInputStream(zip.getEntry(name)).use { input ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val length = input.read(buffer)
                                if (length < 0) break
                                output.write(buffer, 0, length)
                                done += length
                                onPart(done.toFloat() / all)
                            }
                        }
                        session.fsync(output)
                    }
                }
            }
            // Android writes the result into it, so it must be allowed to change it. It can only go to this app.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(app, id, Intent(app, InstallReceiver::class.java), flags).intentSender)
            isGiven = true
        }
    } catch (e: IllegalStateException) {
        throw IOException(e)
    } finally {
        if (!isGiven) {
            try {
                installer.abandonSession(id)
            } catch (_: SecurityException) {
                // It is gone already
            }
        }
    }
}

// Not exported: only Android sends something here, through the PendingIntent above
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as FilesApp
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                try {
                    app.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: RuntimeException) {
                    app.tell(app.getString(R.string.no_app))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> app.tell(app.getString(R.string.app_installed))
            // The user said no
            PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> app.tell(
                app.getString(
                    when (status) {
                        PackageInstaller.STATUS_FAILURE_CONFLICT -> R.string.install_conflict
                        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> R.string.install_unfit
                        PackageInstaller.STATUS_FAILURE_STORAGE -> R.string.no_space
                        PackageInstaller.STATUS_FAILURE_INVALID -> R.string.parts_broken
                        PackageInstaller.STATUS_FAILURE_BLOCKED -> R.string.not_allowed
                        else -> R.string.install_failed
                    },
                ),
            )
        }
    }
}
