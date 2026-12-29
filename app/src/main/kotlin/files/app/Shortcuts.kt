// What shows up when the icon of the app is held
package files.app

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import files.app.data.Item
import files.app.data.Move
import files.app.data.Where
import files.app.data.placeOf

const val EXTRA_PAGE = "page"
const val PAGE_SEARCH = "search"
const val PAGE_RECENT = "recent"
const val PAGE_LOCKED = "locked"

private fun folderOf(icon: ShortcutInfo) = icon.intent?.getStringExtra(EXTRA_FOLDER)

private fun folderIcon(app: FilesApp, id: String, folder: String, label: CharSequence) =
    ShortcutInfo.Builder(app, id).setShortLabel(label).setIcon(Icon.createWithResource(app, R.mipmap.ic_folder))
        .setIntent(Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(EXTRA_FOLDER, folder)).build()

// false: this home screen has no such icons
fun addFolderIcon(app: FilesApp, folder: Item): Boolean {
    val manager = app.getSystemService(ShortcutManager::class.java)
    if (!manager.isRequestPinShortcutSupported) return false
    val there = manager.pinnedShortcuts
    // An icon keeps its number when its folder is renamed, so another folder with the old name needs a new one
    val id = there.find { folderOf(it) == folder.path }?.id ?: folder.path.takeIf { path -> there.none { it.id == path } } ?: (folder.path + "#" + System.currentTimeMillis())
    return manager.requestPinShortcut(folderIcon(app, id, folder.path, folder.name), null)
}

// The folders have new names or places. A name that somebody gave to the icon stays.
fun moveFolderIcons(app: FilesApp, moves: List<Move>) {
    val manager = app.getSystemService(ShortcutManager::class.java) ?: return
    val changed = manager.pinnedShortcuts.mapNotNull { icon ->
        val old = folderOf(icon) ?: return@mapNotNull null
        val now = moves.placeOf(Where(app.phone.id, old))
        if (now.place != app.phone.id || now.path == old) return@mapNotNull null
        val label = icon.shortLabel ?: ""
        folderIcon(app, icon.id, now.path, if (label.isEmpty() || label.toString() == old.substringAfterLast('/')) now.path.substringAfterLast('/') else label)
    }
    if (changed.isNotEmpty()) manager.updateShortcuts(changed)
}

// It was locked away. Only the user can take an icon off the home screen, but its name goes.
fun forgetFolderIcons(app: FilesApp, path: String) {
    val manager = app.getSystemService(ShortcutManager::class.java) ?: return
    val all = manager.pinnedShortcuts.filter { icon -> folderOf(icon).let { it == path || it?.startsWith("$path/") == true } }
    if (all.isEmpty()) return
    manager.updateShortcuts(all.map { folderIcon(app, it.id, app.main, app.getString(R.string.app_name)) })
    manager.disableShortcuts(all.map { it.id })
}

fun offerShortcuts(app: FilesApp) {
    val manager = app.getSystemService(ShortcutManager::class.java) ?: return
    val all = listOf(
        Triple(PAGE_SEARCH, R.string.search, R.mipmap.ic_short_search),
        Triple(PAGE_RECENT, R.string.recent, R.mipmap.ic_short_recent),
        Triple(PAGE_LOCKED, R.string.locked_folder, R.mipmap.ic_short_locked),
    )
    manager.dynamicShortcuts = all.mapIndexed { i, (page, name, icon) ->
        val open = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(EXTRA_PAGE, page)
        ShortcutInfo.Builder(app, "page:$page").setShortLabel(app.getString(name)).setIcon(Icon.createWithResource(app, icon)).setIntent(open).setRank(i).build()
    }
}
