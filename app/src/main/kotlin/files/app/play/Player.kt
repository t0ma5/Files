// Plays films and music of the locked folder, piece by piece out of the encrypted file. Nothing is written anywhere, and no other app gets it.
// Android's own player reads the file in closed-off processes of the system.
package files.app.play

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import files.app.FilesApp
import files.app.R
import files.app.data.Item
import files.app.data.Locked
import files.app.data.Trouble
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Everything is called from the main thread. Times in milliseconds.
abstract class Player {
    var isReady by mutableStateOf(false)
        protected set
    var isPlaying by mutableStateOf(false)
        protected set
    var isEnded by mutableStateOf(false)
        protected set
    var error by mutableStateOf<IOException?>(null)
        protected set

    // Of the film. Zero: only sound
    var size by mutableStateOf(IntSize.Zero)
        protected set
    abstract val length: Int
    abstract val at: Int

    // Is ready some time later, and then waits for play. Throws IOException.
    abstract suspend fun open()
    abstract fun play()
    abstract fun pause()
    abstract fun goTo(time: Int)
    abstract fun showOn(surface: Surface?)

    // From then on it does nothing any more
    abstract fun close()
}

// Tests have nothing that plays
object Players {
    var make: (FilesApp, Item, Boolean) -> Player = { app, item, isFilm -> LockedPlayer(app, item.path, isFilm) }
}

// Any part of a locked file, for the players of Android. After locking, every try to read fails.
class LockedSource(private val opened: Locked.Opened) : MediaDataSource() {
    override fun getSize() = opened.size

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position >= opened.size) return -1
        val part = ByteArray(minOf(size, 1024 * 1024))
        val count = opened.read(position, part.size, part)
        if (count <= 0) return -1
        part.copyInto(buffer, offset, 0, count)
        return count
    }

    override fun close() = opened.close()
}

private class LockedPlayer(private val app: FilesApp, private val id: String, isFilm: Boolean) : Player() {
    private val player = MediaPlayer()
    private var source: LockedSource? = null

    @Volatile
    private var isClosed = false
    private val sound = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(if (isFilm) AudioAttributes.CONTENT_TYPE_MOVIE else AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val audio = app.getSystemService(AudioManager::class.java)

    // A call, or another app that plays
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(sound).setOnAudioFocusChangeListener {
        if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause()
    }.build()

    override val length get() = if (isReady && !isClosed) player.duration.coerceAtLeast(0) else 0
    override val at get() = if (isReady && !isClosed) player.currentPosition.coerceAtLeast(0) else 0

    override suspend fun open() {
        player.setAudioAttributes(sound)
        player.setOnPreparedListener {
            if (!isClosed) isReady = true
        }
        player.setOnVideoSizeChangedListener { _, width, height -> size = IntSize(width, height) }
        player.setOnCompletionListener {
            isPlaying = false
            isEnded = true
        }
        player.setOnErrorListener { _, _, _ ->
            fail()
            true
        }
        withContext(Dispatchers.IO) {
            val opened = LockedSource(app.locked.openToRead(id))
            synchronized(player) {
                // The page was left meanwhile
                if (isClosed) {
                    opened.close()
                    return@withContext
                }
                source = opened
                try {
                    player.setDataSource(opened)
                    player.prepareAsync()
                } catch (e: RuntimeException) {
                    throw Trouble(R.string.cant_play, e)
                }
            }
        }
    }

    override fun play() {
        if (!isReady || isClosed || audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        safely {
            player.start()
            isEnded = false
            isPlaying = true
        }
    }

    // It may have failed a moment ago, and nobody has heard of it yet
    private inline fun safely(block: () -> Unit) {
        try {
            block()
        } catch (_: IllegalStateException) {
            fail()
        }
    }

    private fun fail() {
        isPlaying = false
        isReady = false
        if (!isClosed) error = Trouble(R.string.cant_play)
    }

    override fun pause() {
        if (!isPlaying || isClosed) return
        safely { player.pause() }
        isPlaying = false
    }

    override fun goTo(time: Int) {
        if (!isReady || isClosed) return
        isEnded = false
        safely { player.seekTo(time.toLong(), MediaPlayer.SEEK_CLOSEST_SYNC) }
    }

    override fun showOn(surface: Surface?) {
        if (!isClosed) player.setSurface(surface)
    }

    override fun close() = synchronized(player) {
        if (isClosed) return@synchronized
        isClosed = true
        isPlaying = false
        isReady = false
        // First the file: whatever the player still wants, it gets nothing
        source?.close()
        player.release()
        audio.abandonAudioFocusRequest(focus)
        Unit
    }
}
