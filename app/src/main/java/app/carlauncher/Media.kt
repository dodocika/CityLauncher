package app.carlauncher

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.app.NotificationManagerCompat

/** Reads active media sessions, Google Maps navigation guidance, and Radarbot alerts. */
class MediaAccess : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        syncNav()
        syncRadarbot()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        when (sbn.packageName) {
            in NAV_PACKAGES -> {
                val info = extractNavInfo(this, sbn)
                if (info != null) NavState.update(info) else syncNav()
            }
            in RADARBOT_PACKAGES -> syncRadarbot()
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        when (sbn.packageName) {
            in NAV_PACKAGES -> syncNav()
            in RADARBOT_PACKAGES -> syncRadarbot()
        }
    }

    private fun syncNav() {
        val active = runCatching { activeNotifications }.getOrNull().orEmpty()
        val found = active.firstNotNullOfOrNull { extractNavInfo(this, it) }
        NavState.update(found)
    }

    private fun syncRadarbot() {
        val active = runCatching { activeNotifications }.getOrNull().orEmpty()
        val rbNotifs = active.filter { it.packageName in RADARBOT_PACKAGES }
        val alert = rbNotifs.firstNotNullOfOrNull { extractRadarbotNotification(this, it) }
        RadarbotState.update(running = rbNotifs.isNotEmpty(), alert = alert)
    }
}

/** [title] is null when a player is running but names neither the song nor itself. */
data class NowPlaying(val title: String?, val artist: String, val art: ImageBitmap?, val playing: Boolean)

/** Players send blank titles too, for example after a restart. */
fun firstTitle(vararg titles: String?): String? = titles.firstOrNull { !it.isNullOrBlank() }

/**
 * Index of the player to show, or -1. Each entry is (is playing, song title).
 * Whatever is making sound comes first even without a title, or the pause button could not stop it.
 * Then [current], the one shown before, so that play resumes what pause just stopped.
 */
fun choosePlayer(players: List<Pair<Boolean, String?>>, current: Int = -1): Int {
    val playing = players.indexOfFirst { it.first }
    return if (playing >= 0) playing else if (current in players.indices) current else players.indexOfFirst { it.second != null }
}

class Media(private val context: Context) {
    private val component = ComponentName(context, MediaAccess::class.java)
    private val sessions: MediaSessionManager? = runCatching { context.getSystemService(MediaSessionManager::class.java) }.getOrNull()
    private var controller: MediaController? = null
    private var watched = emptyList<MediaController>()
    private var started = false

    var hasAccess by mutableStateOf(false)
        private set
    var now by mutableStateOf<NowPlaying?>(null)
        private set

    private val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { watch(it.orEmpty()) }
    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onSessionDestroyed() = refresh()
    }

    private fun checkListenerAccess(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            context.getSystemService(android.app.NotificationManager::class.java)
                ?.isNotificationListenerAccessGranted(component) == true
        } else {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        }
    }.getOrDefault(false)

    fun start() {
        hasAccess = checkListenerAccess()
        if (!hasAccess) {
            stop()
            controller = null
            now = null
        }
        val mgr = sessions ?: return
        if (!hasAccess || started) return
        try {
            mgr.addOnActiveSessionsChangedListener(onSessions, component)
            started = true
            watch(mgr.getActiveSessions(component))
        } catch (_: SecurityException) { // access was withdrawn in between
            hasAccess = false
        } catch (_: Throwable) {
            hasAccess = false
        }
    }

    fun stop() {
        if (!started) return
        runCatching { sessions?.removeOnActiveSessionsChangedListener(onSessions) }
        watched.forEach { runCatching { it.unregisterCallback(callback) } }
        watched = emptyList()
        started = false
    }

    private fun watch(list: List<MediaController>) {
        watched.forEach { it.unregisterCallback(callback) }
        watched = list
        list.forEach { it.registerCallback(callback) }
        refresh()
    }

    private fun refresh() {
        val current = watched.indexOfFirst { it.sessionToken == controller?.sessionToken }
        val metadata = watched.map { it.metadata } // each read copies the cover art from the player, so read once
        val chosen = choosePlayer(watched.mapIndexed { i, p -> p.isPlaying to metadata[i]?.songTitle }, current)
        val c = watched.getOrNull(chosen)
        controller = c
        val m = metadata.getOrNull(chosen)
        now = if (c == null) null else NowPlaying(
            title = m?.songTitle ?: appName(c.packageName),
            artist = (m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty(),
            art = (m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON))?.asImageBitmap(),
            playing = c.isPlaying,
        )
    }

    private val MediaMetadata.songTitle: String?
        get() = firstTitle(getString(MediaMetadata.METADATA_KEY_TITLE), getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))

    private fun appName(pkg: String): String? =
        runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrNull()

    private val MediaController.isPlaying
        get() = playbackState?.state.let { it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING }

    fun toggle() = controller?.transportControls?.let { if (now?.playing == true) it.pause() else it.play() }
        ?: key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)

    fun next() = controller?.transportControls?.skipToNext() ?: key(KeyEvent.KEYCODE_MEDIA_NEXT)
    fun previous() = controller?.transportControls?.skipToPrevious() ?: key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)

    val playerPackage get() = controller?.packageName

    /** Opens the screen the player itself names. False if it names none. */
    fun openPlayer(): Boolean = try {
        controller?.sessionActivity?.send() != null
    } catch (_: PendingIntent.CanceledException) {
        false
    }

    /** Works without media access, for players that listen to hardware buttons. */
    private fun key(code: Int) {
        val audio = context.getSystemService(AudioManager::class.java)
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}
