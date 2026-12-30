// Work that goes on when its page is left: copying, archives, encrypting
package files.app

import files.app.data.Trouble
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import files.app.data.Answer
import files.app.data.Clash
import files.app.data.Clashing
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class Running(first: String) {
    var text by mutableStateOf(first)
        private set
    var part by mutableFloatStateOf(0f)
        private set
    var question by mutableStateOf<Clashing?>(null)
        private set
    private var answer: CompletableDeferred<Answer>? = null

    // An archive in the middle of several needs a password
    class Password(val name: String, val isWrong: Boolean) {
        internal val answer = CompletableDeferred<String?>()

        // null: leave this one out
        fun give(password: String?) {
            answer.complete(password)
        }
    }

    var password by mutableStateOf<Password?>(null)
        private set
    val isWaiting get() = question != null || password != null
    internal var job: Job? = null
    private var told = 0L

    // Comes from another thread, many times in a second
    fun tell(part: Float, text: String) {
        val now = System.nanoTime()
        if (now - told < 100_000_000) return
        told = now
        this.part = part
        this.text = text
    }

    suspend fun ask(clashing: Clashing): Answer {
        val waiting = CompletableDeferred<Answer>()
        answer = waiting
        question = clashing
        try {
            return waiting.await()
        } finally {
            question = null
        }
    }

    suspend fun askPassword(name: String, isWrong: Boolean): String? {
        val asked = Password(name, isWrong)
        password = asked
        try {
            return asked.answer.await()
        } finally {
            password = null
        }
    }

    // to: a second tap must not answer the next question
    fun answer(to: Clashing, clash: Clash, forAll: Boolean) {
        if (question === to) answer?.complete(Answer(clash, forAll))
    }

    fun cancel() {
        job?.cancel()
    }
}

class Jobs(private val app: FilesApp, private val scope: CoroutineScope) {
    val running = mutableStateListOf<Running>()

    // One long job after the other: two at once are slower than one
    private val turn = Mutex()

    // onEnd: null when all went well. It runs also after "Cancel", on the main thread.
    // isShort: doesn't wait for the others. Nobody wants to wait for a copy of 40 GB to see a photo.
    fun start(@StringRes name: Int, work: suspend (Running) -> Unit, isShort: Boolean = false, onEnd: (Exception?) -> Unit): Running {
        val running = Running(app.getString(name))
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var error: Exception? = null
            try {
                this@Jobs.running += running
                val myTurn = if (isShort) Mutex() else turn
                myTurn.withLock {
                    val shown = launch {
                        // Most things are done before anybody could read a notification
                        delay(700)
                        WorkService.start(app)
                        delay(2_300)
                        app.askAboutNotification()
                    }
                    try {
                        withContext(Dispatchers.IO) { work(running) }
                    } finally {
                        shown.cancel()
                    }
                }
            } catch (e: CancellationException) {
                error = e
            } catch (e: Exception) {
                error = e
            } catch (e: OutOfMemoryError) {
                // Whoever waits for the end must hear of it
                error = Trouble(R.string.no_memory, e)
            } finally {
                this@Jobs.running -= running
                app.changed()
            }
            onEnd(error)
        }
        running.job = job
        job.start()
        return running
    }

    fun cancelAll() = running.toList().forEach { it.cancel() }
}

private const val CHANNEL = "work"
private const val NUMBER = 1

// Only there so that Android lets the work go on when the app is left
class WorkService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main)
    private val app get() = application as FilesApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) {
            app.jobs.cancelAll()
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.long_work), NotificationManager.IMPORTANCE_LOW))
        try {
            startForeground(NUMBER, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: IllegalStateException) {
            // The app was left just before. The work goes on as long as Android lets it.
            isOn.set(false)
            stopSelf()
            return START_NOT_STICKY
        }
        showing?.cancel()
        showing = scope.launch {
            while (app.jobs.running.isNotEmpty()) {
                manager.notify(NUMBER, notification())
                delay(500)
            }
            end()
        }
        return START_NOT_STICKY
    }

    private var showing: Job? = null

    private fun end() {
        showing?.cancel()
        isOn.set(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(): Notification {
        val first = app.jobs.running.firstOrNull()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(this, 1, Intent(this, WorkService::class.java).setAction(CANCEL), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(first?.text ?: getString(R.string.long_work))
            .setContentText(if (first?.isWaiting == true) getString(R.string.waits_for_answer) else null)
            .setProgress(1000, ((first?.part ?: 0f) * 1000).toInt(), false)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.cancel), cancel).build())
            .build()
    }

    // Android 15 and up: after six hours in a day. Stopped in order is better than being killed in the middle.
    override fun onTimeout(startId: Int, fgsType: Int) {
        app.jobs.cancelAll()
        app.tell(getString(R.string.work_too_long))
        end()
    }

    override fun onDestroy() {
        showing?.cancel()
        isOn.set(false)
        super.onDestroy()
    }

    companion object {
        private const val CANCEL = "cancel"
        private val isOn = AtomicBoolean()

        fun start(app: FilesApp) {
            if (!isOn.compareAndSet(false, true)) return
            try {
                app.startForegroundService(Intent(app, WorkService::class.java))
            } catch (e: IllegalStateException) {
                // Not allowed once the app was left
                isOn.set(false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e !is ForegroundServiceStartNotAllowedException) throw e
            }
        }
    }
}
