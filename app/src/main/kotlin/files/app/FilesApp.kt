package files.app

import files.app.data.Binned
import files.app.data.SEALED_ENDING
import files.app.data.Seals
import files.app.data.Item
import java.io.IOException
import kotlinx.coroutines.withContext
import files.app.data.Where
import files.app.data.BackupPair
import files.app.data.Changes
import files.app.data.Checkup
import files.app.data.SpaceBook
import files.app.data.SumBook
import java.io.File
import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.os.storage.StorageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import files.app.closed.Closed
import files.app.data.Bin
import files.app.data.Locked
import files.app.data.PhonePlace
import files.app.data.SafPlace
import files.app.data.Settings
import files.app.data.Thumbs
import files.app.data.quietly
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import files.app.ui.NotDone

// name: null for the storage of the phone itself
class Storage(val path: String, val name: String?)

// A message at the bottom, also when the page that began the work is gone
class News(val text: String, val undo: (() -> Unit)?)

open class FilesApp : Application() {
    // Work that goes on when a page is left
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, _ -> tell(getString(R.string.went_wrong)) })
    lateinit var settings: Settings
        private set
    lateinit var phone: PhonePlace
        private set
    lateinit var bin: Bin
        private set
    lateinit var jobs: Jobs
        private set
    lateinit var closed: Closed
        private set
    lateinit var locked: Locked
        private set
    lateinit var thumbs: Thumbs
        private set
    lateinit var changes: Changes
        private set
    lateinit var space: SpaceBook
        private set

    // What was found when backups were checked, by the key of each. Until the app ends.
    var checkups by mutableStateOf<Map<String, Checkup>>(emptyMap())
    private val books get() = File(filesDir, "sums")
    lateinit var seals: Seals
        private set
    fun bookOf(pair: BackupPair) = SumBook(File(books, pair.book))

    // The first one is the phone, the others are SD cards
    var storages by mutableStateOf<List<Storage>>(emptyList())
        private set
    var hasAccess by mutableStateOf(false)
        private set

    // Goes up when files may have changed, so the pages look again
    var version by mutableIntStateOf(0)
        private set
    val news = Channel<News>(4, BufferOverflow.DROP_OLDEST)

    // A file or a folder was locked away: its name must not stay in any of the lists that this app keeps
    suspend fun forgetNames(path: String) {
        changes.forget(Where(phone.id, path))
        space.forget(path)
        for (pair in settings.backups) {
            if (pair.book.isEmpty() || pair.to.place != phone.id || !path.startsWith(pair.to.path + "/")) continue
            val own = path.removePrefix(pair.to.path + "/")
            val book = File(books, pair.book)
            val known = SumBook(book).read()
            // An encrypted backup has another name for a file than the storage
            val inside = if (pair.seal.isEmpty()) own else own.removeSuffix(SEALED_ENDING)
            val left = known.filterKeys { it != own && it != inside && !it.startsWith("$own/") }
            if (left.size < known.size) try {
                SumBook(book).write(left)
            } catch (_: IOException) {
                // Better to begin anew than to keep the name
                book.delete()
            }
        }
        fun isIt(item: Item?) = item != null && item.place === phone && (item.path == path || item.path.startsWith("$path/"))
        withContext(Dispatchers.Main) {
            checkups = checkups.mapValues { (_, one) -> Checkup(one.time, one.good, one.new, one.changed, one.harmed.filterNot { isIt(it.copy) || isIt(it.original) }) }
            // If some of it couldn't be locked away, the folder is still there and stays what it was
            if (!File(path).exists()) {
                settings.forget(path)
                quietly { forgetFolderIcons(this@FilesApp, path) }
            }
        }
    }

    val main get() = storages.first().path
    private var safPlaces = emptyMap<String, SafPlace>()

    // Only what was done here. Coming back to the app is no reason to compare a whole drive again.
    var edits by mutableIntStateOf(0)
        private set

    fun changed() {
        version++
        edits++
    }

    fun tell(text: String, undo: (() -> Unit)? = null) {
        news.trySend(News(text, undo))
    }

    // What could not be copied, until somebody has seen it. The window it was started in may be gone by then.
    var notDone by mutableStateOf<List<NotDone>>(emptyList())

    // Copying goes on when the app is left, but nobody sees how far it is
    var asksForNotification by mutableStateOf(false)

    // Once, at the first work that takes long. Later it is in the settings.
    fun askAboutNotification() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || settings.askedNotification) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) asksForNotification = true
    }

    // Android's question before it installs an app. Nothing may open while another app is in front, so it waits.
    private var question: Intent? = null

    fun askToInstall(asked: Intent) {
        if (!isShown) {
            question = asked
            return
        }
        try {
            startActivity(asked.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: RuntimeException) {
            tell(getString(R.string.no_app))
        }
    }

    var isShown = false
        private set

    // Tests have no such access
    protected open fun mayAll() = Environment.isExternalStorageManager()

    private fun findStorages(): List<Storage> {
        val first = Environment.getExternalStorageDirectory().path
        val cards = getSystemService(StorageManager::class.java).storageVolumes
            .filter { !it.isPrimary && (it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY) }
            .mapNotNull { volume -> volume.directory?.takeIf { it.canRead() }?.path?.let { Storage(it, volume.getDescription(this)) } }
        return listOf(Storage(first, null)) + cards.filter { it.path != first }
    }

    // Folders of other apps that Android still lets this app into
    fun places(): List<SafPlace> {
        val allowed = contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri.toString() }.toSet()
        safPlaces = settings.places.filter { it in allowed }.sorted().associateWith { safPlaces[it] ?: SafPlace(contentResolver, it.toUri(), nameOf(it)) }
        return safPlaces.values.toList()
    }

    private fun nameOf(tree: String): String {
        val uri = tree.toUri()
        val document = android.provider.DocumentsContract.buildDocumentUriUsingTree(uri, android.provider.DocumentsContract.getTreeDocumentId(uri))
        val name = try {
            contentResolver.query(document, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: RuntimeException) {
            null
        }
        return name?.takeIf { it.isNotBlank() } ?: uri.authority.orEmpty()
    }

    // After coming back: an SD card may be gone, access may have been given
    fun lookAgain() {
        storages = findStorages()
        hasAccess = mayAll()
        version++
    }

    override fun onCreate() {
        super.onCreate()
        files.app.data.favorites = { settings.stars }
        // The process that only draws has no right to any of this
        if (android.os.Process.isIsolated()) return
        settings = Settings(this)
        storages = findStorages()
        val paths = { storages.map { it.path } }
        phone = PhonePlace(paths)
        bin = Bin(phone, paths)
        jobs = Jobs(this, scope)
        closed = Closed(this, paths)
        locked = Locked(this, phone) { main }
        thumbs = Thumbs(this)
        changes = Changes(File(filesDir, "changes.json"), scope)
        space = SpaceBook(File(filesDir, "space.json"))
        seals = Seals(File(filesDir, "seals"))
        hasAccess = mayAll()
        registerActivityLifecycleCallbacks(Leaving())
        scope.launch(Dispatchers.IO) { quietly { offerShortcuts(this@FilesApp) } }
        // Lists of backups that were forgotten. Not at once, as that can be undone.
        val wanted = settings.backups.mapTo(HashSet()) { it.book }
        scope.launch(Dispatchers.IO) { books.listFiles()?.forEach { if (it.name !in wanted && it.lastModified() < System.currentTimeMillis() - 24 * 3600_000L) it.delete() } }
        // Copies of files from archives that were opened with another app
        scope.launch(Dispatchers.IO) {
            externalCacheDir?.resolve("opened")?.deleteRecursively()
            cacheDir.resolve("archives").deleteRecursively()
            // Only what an ended app left behind: a page may be opening right now
            cacheDir.resolve("drawn").listFiles()?.forEach { if (it.lastModified() < System.currentTimeMillis() - 60_000) it.delete() }
        }
        if (hasAccess) scope.launch(Dispatchers.IO) { quietly { forgetFavorites(bin.removeOld()) } }
    }

    // They can't come back out of the bin. Unless there is something new in their place.
    suspend fun forgetFavorites(gone: List<Binned>) {
        val paths = gone.map { it.from }
        val dead = settings.stars.filterTo(HashSet()) { star -> paths.any { star == it || star.startsWith("$it/") } && !File(star).exists() }
        withContext(Dispatchers.Main) { settings.dropFavorites(dead) }
    }

    fun lock() {
        lentAt = 0
        locked.close()
        OpenFiles.forgetLocked()
    }

    // When something out of the locked folder was offered to another app. 0: nothing is out there.
    @Volatile
    var lentAt = 0L

    // The locked folder closes as soon as the app is left. There are three reasons to wait: a text is being saved, the screen
    // is only turned, or another app was given a file and must have the time to read it.
    private inner class Leaving : ActivityLifecycleCallbacks {
        private var shown = 0
        private var leftAt = 0L
        private var isTurning = false
        private val away get() = SystemClock.elapsedRealtime() - leftAt
        private val isLent get() = lentAt > 0

        private val close = object : Runnable {
            override fun run() {
                if (shown > 0 || !locked.isOpen) return
                // Some apps never let go of a film, so not forever
                val isRead = isLent && (away < LOCK_AFTER || locked.reading.get() > 0 && away < LONGEST_FILM)
                if (locked.busy.get() > 0 || isRead || isTurning && away < LOCK_AFTER) handler.postDelayed(this, 1_000) else lock()
            }
        }
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())

        override fun onActivityStarted(activity: Activity) {
            isShown = true
            question?.let {
                question = null
                askToInstall(it)
            }
            // Handlers stand still while the phone sleeps, so it is looked at here too
            if (shown++ == 0 && leftAt > 0 && !isTurning && locked.isOpen && locked.busy.get() == 0 && (!isLent || away > LOCK_AFTER)) lock()
            handler.removeCallbacks(close)
        }

        override fun onActivityStopped(activity: Activity) {
            if (--shown == 0) {
                isShown = false
                leftAt = SystemClock.elapsedRealtime()
                isTurning = activity.isChangingConfigurations
                handler.removeCallbacks(close)
                // Not right here: a page may be about to save its text
                handler.post(close)
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        // Back again, or nobody took it
        override fun onActivityResumed(activity: Activity) {
            lentAt = 0
        }

        // The other app, or the list of apps to choose from, comes right after the offer. An old offer has nothing to do with it.
        override fun onActivityPaused(activity: Activity) {
            if (SystemClock.elapsedRealtime() - lentAt > OFFERED) lentAt = 0
        }

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    private companion object {
        const val LOCK_AFTER = 60_000L
        const val OFFERED = 5_000L
        const val LONGEST_FILM = 3 * 3600_000L
    }
}
