// What shows up when the icon of the app is held
package files.app

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon

const val EXTRA_PAGE = "page"
const val PAGE_SEARCH = "search"
const val PAGE_RECENT = "recent"
const val PAGE_LOCKED = "locked"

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
