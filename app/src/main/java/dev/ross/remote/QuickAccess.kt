package dev.ross.remote

import android.app.*
import android.appwidget.*
import android.content.*
import android.os.Build
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import androidx.core.content.edit
import java.util.UUID
import kotlinx.coroutines.*

internal object QuickAccess {
    private const val CHANNEL = "tv_shortcuts"
    private const val ID = 31
    private const val WINDOW = 2 * 60 * 60 * 1000L
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    val keys = listOf(Key.VOLDOWN, Key.MUTE, Key.VOLUP)

    private fun prefs(c: Context) = c.getSharedPreferences("access", Context.MODE_PRIVATE)

    fun valid(c: Context, id: String, ticket: String?): Boolean {
        val data = prefs(c)
        return ticket != null && ticket == data.getString("ticket", null) &&
            data.getString("tv", null) == id &&
            SystemClock.elapsedRealtime() - data.getLong("start", -WINDOW) in 0 until WINDOW
    }

    fun compact(c: Context, source: String) = Intent(c, CompactActivity::class.java)
        .setAction(source).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun open(c: Context, source: String) =
        PendingIntent.getActivity(c, 0, compact(c, source), FLAGS)

    fun command(c: Context, key: Key, ticket: String? = null): PendingIntent {
        val intent = Intent(c, QuickReceiver::class.java)
            .setAction(if (ticket == null) "widget" else "notification")
            .putExtra("key", key.name).putExtra("ticket", ticket)
        return PendingIntent.getBroadcast(c, key.ordinal, intent,
            if (ticket == null) FLAGS else PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun enabled(c: Context): Boolean {
        val manager = c.getSystemService(NotificationManager::class.java)!!
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    @Suppress("MissingPermission")
    fun post(c: Context, tv: String): Boolean {
        val manager = c.getSystemService(NotificationManager::class.java)!!
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "TV shortcuts",
            NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            })
        if (!enabled(c)) return false
        val ticket = UUID.randomUUID().toString()
        prefs(c).edit {
            putString("ticket", ticket)
            putString("tv", tv)
            putLong("start", SystemClock.elapsedRealtime())
        }
        val b = Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_quick)
            .setContentTitle("TV remote").setContentText("Tap for controls  ·  Available for 2 hours")
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOnlyAlertOnce(true)
            .setShowWhen(false).setTimeoutAfter(WINDOW).setContentIntent(open(c, "notification"))
            .setCategory(Notification.CATEGORY_SERVICE).setColor(0xff006852.toInt())
        keys.zip(listOf("Vol −", "Mute", "Vol +")).forEach { (key, label) ->
            b.addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_quick),
                label, command(c, key, ticket)).apply {
                    if (Build.VERSION.SDK_INT >= 31) setAuthenticationRequired(!c.session.remote.state.value.prefs.locked)
                }.build())
        }
        return try { manager.notify(ID,b.build()); true }
        catch (_: SecurityException) { remove(c); false }
    }

    fun remove(c: Context) {
        if (prefs(c).contains("ticket")) {
            c.getSystemService(NotificationManager::class.java)!!.cancel(ID)
            prefs(c).edit { clear() }
        }
    }
}

class QuickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = QuickAccess.keys.find { it.name == intent.getStringExtra("key") } ?: return
        val widget = intent.action == "widget"
        if (!widget && intent.action != "notification") return
        val pending = goAsync()
        val session = context.session
        session.scope.launch {
            try { session.quick(key, intent.getStringExtra("ticket"), widget) }
            finally { pending.finish() }
        }
    }
}

class RemoteTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = android.service.quicksettings.Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked && !session.remote.state.value.prefs.locked) unlockAndRun { openRemote() }
        else openRemote()
    }

    // The PendingIntent overload was added in API 34. The old call only runs on 26–33.
    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openRemote() {
        val s = session.remote.state.value
        val intent = if (!s.setup && s.saved && s.tv?.quickEligible() == true && localAllowed())
            QuickAccess.compact(this, "tile")
        else Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34)
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        else startActivityAndCollapse(intent)
    }
}

class RemoteWidget : AppWidgetProvider() {
    companion object {
        fun views(c: Context) = RemoteViews(c.packageName, R.layout.quick_widget).apply {
            setOnClickPendingIntent(R.id.open, QuickAccess.open(c,"widget"))
            listOf(R.id.down, R.id.mute, R.id.up).zip(QuickAccess.keys).forEach { (id,key) ->
                setOnClickPendingIntent(id, QuickAccess.command(c,key))
            }
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context))
    }
}
