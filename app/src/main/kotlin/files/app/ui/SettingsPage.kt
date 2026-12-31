// What is set once and then left alone
package files.app.ui

import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import files.app.R
import files.app.closed.Closed
import files.app.data.PhonePlace
import files.app.data.readText
import java.io.IOException
import java.time.LocalDate

private const val REPOSITORY = "https://github.com/t0ma5/Files"

@Composable
fun SettingsPage(shell: Shell) {
    val app = shell.app
    val settings = app.settings
    var showsLicences by remember { mutableStateOf(false) }
    // Android asks where, so the file can go anywhere
    val save = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
        if (uri != null) shell.quickly {
            val text = settings.export()
            (app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Can't write")).use { it.write(text.toByteArray()) };
            { app.tell(shell.text(R.string.saved)) }
        }
    }
    val load = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) shell.quickly {
            // A settings file is small. Anything else is not read to its end.
            val text = (app.contentResolver.openInputStream(uri) ?: throw IOException("Can't read")).use { readText(it).text };
            { app.tell(shell.text(if (settings.import(text)) R.string.loaded else R.string.not_settings)) }
        }
    }
    fun mayNotify() = NotificationManagerCompat.from(app).areNotificationsEnabled()
    var isNotified by remember { mutableStateOf(mayNotify()) }
    val notify = rememberLauncherForActivityResult(RequestPermission()) { isNotified = mayNotify() }
    // Back from Android's page
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isNotified = mayNotify() }
    fun choose(ask: () -> Unit) = try {
        ask()
    } catch (_: ActivityNotFoundException) {
        app.tell(shell.text(R.string.no_app))
    }
    ToolScreen(stringResource(R.string.settings), shell::closePage) {
        Column(Modifier.page().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            Group(R.string.looks)
            Setting(R.string.light_theme, null, settings.light) { settings.light = it }
            Setting(R.string.two_columns, R.string.two_columns_note, settings.twoColumns) { settings.twoColumns = it }
            Setting(R.string.long_names, null, settings.longNames) { settings.longNames = it }
            Setting(R.string.small_pictures, R.string.small_pictures_note, settings.pictures) { settings.pictures = it }

            Group(R.string.folders)
            val start = settings.startFolder.takeIf { it.isNotEmpty() && it != app.main }?.removePrefix(app.main)?.trim('/')
            Press(stringResource(R.string.start_folder), start ?: stringResource(R.string.start_note)) {
                shell.show(Page.Choose(R.string.start_folder, R.string.start_here, Spot(app.phone, app.main)) {
                    shell.closePage()
                    if (it.place is PhonePlace) settings.startFolder = if (it.path == app.main) "" else it.path else app.tell(shell.text(R.string.only_phone))
                })
            }
            Setting(R.string.reopen, R.string.reopen_note, settings.reopen) { settings.reopen = it }
            Setting(R.string.folders_first, null, settings.foldersFirst) { settings.foldersFirst = it }
            Setting(R.string.hidden_files, R.string.hidden_note, settings.hidden) { settings.hidden = it }

            Group(R.string.copying)
            Setting(R.string.check_copies, R.string.check_note, settings.check) { settings.check = it }
            Press(stringResource(R.string.notifications), stringResource(if (isNotified) R.string.notifications_on else R.string.notifications_off)) {
                // Android asks only once or twice. After that, and to turn them off, there is its own page.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isNotified && !settings.askedNotification) {
                    settings.askedNotification = true
                    notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    shell.start(Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, app.packageName))
                }
            }

            Group(R.string.privacy)
            Press(stringResource(R.string.locked_folder), stringResource(R.string.locked_setting_note)) { shell.show(Page.Locked) }
            Setting(R.string.last_changes, R.string.write_down_note, settings.writesDown) { settings.writesDown = it }

            Group(R.string.backups)
            Setting(R.string.reminds, R.string.reminds_note, settings.reminds) { settings.reminds = it }
            Press(stringResource(R.string.save_settings), stringResource(R.string.save_settings_note)) { choose { save.launch("Files settings ${LocalDate.now()}.json") } }
            // Other apps give these files all kinds of types
            Press(stringResource(R.string.load_settings), stringResource(R.string.load_settings_note)) { choose { load.launch(arrayOf("*/*")) } }

            Group(R.string.closed_folders)
            val way = app.closed.way
            when {
                app.closed.isOpen -> Press(stringResource(if (way == Closed.Way.ROOT) R.string.root_on else R.string.shizuku_on), stringResource(R.string.closed_end)) { app.closed.close() }
                else -> {
                    Press(stringResource(R.string.use_shizuku), app.closed.problem?.let { stringResource(it) } ?: stringResource(R.string.shizuku_note)) { app.closed.openWithShizuku() }
                    Press(stringResource(R.string.use_root), stringResource(R.string.root_note)) { app.closed.openWithRoot() }
                }
            }
            Setting(R.string.system_folders, R.string.system_note, settings.system) { settings.system = it }

            Group(R.string.about)
            // The browser opens both: this app can't go online, so it can't look by itself either
            val version = remember { app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty() }
            Press(stringResource(R.string.updates), stringResource(R.string.updates_note, version)) { shell.start(Intent(Intent.ACTION_VIEW, "$REPOSITORY/releases/latest".toUri())) }
            Press(stringResource(R.string.source), REPOSITORY.removePrefix("https://"), R.drawable.ic_github) { shell.start(Intent(Intent.ACTION_VIEW, REPOSITORY.toUri())) }
            Press(stringResource(R.string.licences), stringResource(R.string.licences_note)) { showsLicences = true }
        }
    }
    if (showsLicences) ActionBox(stringResource(R.string.licences), stringResource(R.string.licences_text), { showsLicences = false }, listOf(Action(stringResource(R.string.close), strong = true) { showsLicences = false }))
}
