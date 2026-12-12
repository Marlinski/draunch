package org.marlinski.draunch

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.CalendarContract.Instances
import android.text.format.DateFormat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class Media(val title: String, val artist: String, val playing: Boolean, val art: ImageBitmap?, val controller: MediaController)

/** What the home shows besides the time: next event and the media player. */
class Status(private val ctx: Context, private val scope: CoroutineScope) {
    var nextEvent by mutableStateOf<String?>(null)
        private set
    var media by mutableStateOf<Media?>(null)
        private set

    private var loop: Job? = null
    private val sessions = ctx.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(ctx, NotificationService::class.java)
    private var controller: MediaController? = null

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = refreshMedia()
        override fun onPlaybackStateChanged(state: PlaybackState?) = refreshMedia()
        override fun onSessionDestroyed() = pickSession()
    }
    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { pickSession() }
    private var watchingSessions = false

    fun start() {
        loop?.cancel()
        loop = scope.launch {
            while (isActive) {
                nextEvent = withContext(Dispatchers.IO) { queryNextEvent() }
                delay(30_000)
            }
        }
        watchSessions()
    }

    fun stop() {
        loop?.cancel()
    }

    private fun queryNextEvent(): String? {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
        val now = System.currentTimeMillis()
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, now)
            ContentUris.appendId(it, now + 36 * 3600_000L)
        }.build()
        val cols = arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY)
        ctx.contentResolver.query(uri, cols, "${Instances.VISIBLE}=1", null, "${Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(3) == 1 || c.getLong(2) < now) continue
                val title = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                val begin = Instant.ofEpochMilli(c.getLong(1)).atZone(ZoneId.systemDefault())
                val time = begin.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm a"))
                return when {
                    c.getLong(1) <= now -> tr("$title, now", "$title, en cours")
                    begin.toLocalDate() == LocalDate.now() -> tr("$title at $time", "$title à $time")
                    else -> tr("Tomorrow: $title at $time", "Demain : $title à $time")
                }
            }
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private fun watchSessions() {
        if (watchingSessions) return pickSession()
        try {
            sessions.addOnActiveSessionsChangedListener(sessionsListener, listener)
            watchingSessions = true
            pickSession()
        } catch (_: SecurityException) {
            // notification access not granted yet: no player on the home
        }
    }

    private fun pickSession() {
        val list = try { sessions.getActiveSessions(listener) } catch (_: SecurityException) { emptyList() }
        val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull { it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) != null }
        if (best?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(controllerCallback)
            controller = best
            best?.registerCallback(controllerCallback)
        }
        refreshMedia()
    }

    private var dismissed = false
    private var wasPlaying = false
    private var lastTitle: String? = null

    /** Swiped away: the card stays hidden, even paused in the background, until a song plays again. */
    fun dismissMedia() {
        dismissed = true
        refreshMedia()
    }

    private fun refreshMedia() {
        val c = controller
        val md = c?.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val playing = c?.playbackState?.state == PlaybackState.STATE_PLAYING
        // back when playback starts again, or a new song starts playing
        if (playing && (!wasPlaying || title != lastTitle)) dismissed = false
        wasPlaying = playing
        lastTitle = title
        media = if (c == null || title == null || dismissed) null else {
            val art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            Media(
                title = title,
                artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "",
                playing = playing,
                art = art?.asImageBitmap(),
                controller = c,
            )
        }
    }
}
