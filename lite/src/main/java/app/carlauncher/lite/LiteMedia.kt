package app.carlauncher.lite

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import androidx.core.app.NotificationManagerCompat

/** Notification listener for media sessions and Google Maps / Waze turn-by-turn guidance. */
class LiteMediaAccess : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        syncNav()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName !in LITE_NAV_PACKAGES) return
        val info = extractLiteNavInfo(this, sbn)
        if (info != null) LiteNavState.update(info) else syncNav()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName !in LITE_NAV_PACKAGES) return
        syncNav()
    }

    private fun syncNav() {
        val active = runCatching { activeNotifications }.getOrNull().orEmpty()
        val found = active.firstNotNullOfOrNull { extractLiteNavInfo(this, it) }
        LiteNavState.update(found)
    }
}

data class LiteNowPlaying(val title: String?, val artist: String, val art: Bitmap?, val playing: Boolean)

private fun firstTitle(vararg titles: String?): String? = titles.firstOrNull { !it.isNullOrBlank() }

private fun choosePlayer(players: List<Pair<Boolean, String?>>, current: Int = -1): Int {
    val playing = players.indexOfFirst { it.first }
    return if (playing >= 0) playing else if (current in players.indices) current else players.indexOfFirst { it.second != null }
}

/**
 * Low-RAM media session monitor.
 * Downscales album art to 96x96 RGB_565 (~18 KB instead of 4 MB full-res artwork!).
 */
class LiteMedia(
    private val context: Context,
    private val onChanged: () -> Unit,
) {
    private val component = ComponentName(context, LiteMediaAccess::class.java)
    private val sessions: MediaSessionManager? = runCatching { context.getSystemService(MediaSessionManager::class.java) }.getOrNull()
    private var controller: MediaController? = null
    private var watched = emptyList<MediaController>()
    private var started = false

    var hasAccess: Boolean = false
        private set
    var now: LiteNowPlaying? = null
        private set

    private val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { watch(it.orEmpty()) }
    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onSessionDestroyed() = refresh()
    }

    private fun checkListenerAccess(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            context.getSystemService(NotificationManager::class.java)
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
            onChanged()
            return
        }
        val mgr = sessions ?: return
        if (started) return
        try {
            mgr.addOnActiveSessionsChangedListener(onSessions, component)
            started = true
            watch(mgr.getActiveSessions(component))
        } catch (_: Throwable) {
            hasAccess = false
            onChanged()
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
        watched.forEach { runCatching { it.unregisterCallback(callback) } }
        watched = list
        list.forEach { runCatching { it.registerCallback(callback) } }
        refresh()
    }

    private fun refresh() {
        val current = watched.indexOfFirst { it.sessionToken == controller?.sessionToken }
        val metadata = watched.map { runCatching { it.metadata }.getOrNull() }
        val chosen = choosePlayer(watched.mapIndexed { i, p -> p.isPlaying to metadata[i]?.songTitle }, current)
        val c = watched.getOrNull(chosen)
        controller = c
        val m = metadata.getOrNull(chosen)
        now = if (c == null) null else LiteNowPlaying(
            title = m?.songTitle ?: appName(c.packageName),
            artist = (m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty(),
            art = (m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON))
                ?.let { downscaleToRgb565(it, 96) },
            playing = c.isPlaying,
        )
        onChanged()
    }

    private fun downscaleToRgb565(src: Bitmap, sizePx: Int): Bitmap? = runCatching {
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
        val canvas = Canvas(out)
        val dst = android.graphics.Rect(0, 0, sizePx, sizePx)
        canvas.drawBitmap(src, null, dst, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        out
    }.getOrNull()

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

    fun openPlayer(): Boolean = try {
        controller?.sessionActivity?.send() != null
    } catch (_: PendingIntent.CanceledException) {
        false
    }

    private fun key(code: Int) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}
