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
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    // Volume strip buttons, shared by the widgets and the notification actions.
    private val strip = mapOf(R.id.down to Key.VOLDOWN, R.id.mute to Key.MUTE, R.id.up to Key.VOLUP)
    private val volume = strip.values.toList()
    private val pad = mapOf(
        R.id.pad_north to Key.UP, R.id.pad_west to Key.LEFT, R.id.pad_east to Key.RIGHT,
        R.id.pad_south to Key.DOWN, R.id.pad_ok to Key.ENTER, R.id.pad_back to Key.RETURN,
        R.id.pad_home to Key.HOME, R.id.pad_play to Key.PLAY, R.id.pad_pause to Key.PAUSE
    )
    val keys = volume + pad.values
    fun bindPad(c: Context, views: RemoteViews, ticket: String? = null) {
        pad.forEach { (id,key) -> views.setOnClickPendingIntent(id, command(c,key,ticket)) }
    }
    fun bindStrip(c: Context, views: RemoteViews) {
        strip.forEach { (id, key) -> views.setOnClickPendingIntent(id, command(c, key)) }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("access", Context.MODE_PRIVATE)

    fun valid(c: Context, id: String, ticket: String?): Boolean {
        val data = prefs(c)
        return ticket != null && ticket == data.getString("ticket", null) &&
            data.getString("tv", null) == id &&
            enabled(c) && data.contains("start") &&
            c.session.remote.state.value.prefs.lifetime.valid(SystemClock.elapsedRealtime() - data.getLong("start", 0L))
    }

    fun compact(c: Context, source: String) = Intent(c, if (c.session.remote.state.value.prefs.locked)
        LockedRemoteActivity::class.java else CompactActivity::class.java)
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
        manager.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.quick_channel),
            NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            })
        if (!enabled(c)) return false
        val settings = c.session.remote.state.value.prefs
        val life = settings.lifetime
        val ticket = UUID.randomUUID().toString()
        prefs(c).edit {
            putString("ticket", ticket)
            putString("tv", tv)
            putLong("start", SystemClock.elapsedRealtime())
        }
        val dismiss = PendingIntent.getBroadcast(c, 200,
            Intent(c,QuickReceiver::class.java).setAction("dismiss").putExtra("ticket", ticket),
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_quick)
            .setContentTitle(c.getString(R.string.tv_remote)).setContentText(
                c.getString(if (settings.navigation) R.string.quick_notification_open else R.string.quick_notification_volume)
            )
            .setVisibility(if (settings.locked) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_SECRET).setOnlyAlertOnce(true)
            .setDeleteIntent(dismiss).setShowWhen(false).setTimeoutAfter(life.duration).setContentIntent(open(c, "notification"))
            .setCategory(Notification.CATEGORY_STATUS).setColor(0xff006852.toInt())
        // Reuse the action tokens below. Creating a second PendingIntent with
        // FLAG_CANCEL_CURRENT for the same key would silently break the strip.
        val actions = volume.associateWith { command(c, it, ticket) }
        if (settings.locked) {
            val row = RemoteViews(c.packageName, R.layout.instant)
            // Leave the TV label to the system content intent. Nested activity
            // launches can be blocked even when the card itself is actionable.
            strip.forEach { (id, key) -> row.setOnClickPendingIntent(id, actions.getValue(key)) }
            b.setStyle(Notification.DecoratedCustomViewStyle()).setCustomContentView(row)
        }
        if (settings.navigation) {
            val controls = RemoteViews(c.packageName, R.layout.navigation_pad)
            bindPad(c, controls, ticket)
            b.setStyle(Notification.DecoratedCustomViewStyle()).setCustomBigContentView(controls)
        }
        volume.zip(listOf(R.string.quick_vol_down, R.string.widget_silence, R.string.quick_vol_up).map(c::getString)).forEach { (key, label) ->
            b.addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_quick),
                label, actions.getValue(key)).apply {
                    if (Build.VERSION.SDK_INT >= 31) setAuthenticationRequired(!settings.locked)
                }.build())
        }
        return try { manager.notify(ID,b.build()); true }
        catch (_: SecurityException) { remove(c); false }
    }

    fun dismissed(c: Context, ticket: String?) {
        if (ticket != null && ticket == prefs(c).getString("ticket", null))
            prefs(c).edit { clear() }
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
        if (intent.action == "dismiss") {
            QuickAccess.dismissed(context, intent.getStringExtra("ticket"))
            return
        }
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

class MuteWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context))
    }
    companion object {
        fun views(c: Context) = RemoteViews(c.packageName, R.layout.mute_widget).apply {
            setOnClickPendingIntent(R.id.mute, QuickAccess.command(c, Key.MUTE))
        }
    }
}

class NavigationWidget : RemoteWidget()

open class RemoteWidget : AppWidgetProvider() {
    companion object {
        fun views(c: Context, navigation: Boolean = false) = RemoteViews(c.packageName,
            if (navigation) R.layout.navigation_widget else R.layout.quick_widget).apply {
            if (navigation) QuickAccess.bindPad(c, this)
            setOnClickPendingIntent(R.id.open, QuickAccess.open(c,"widget"))
            QuickAccess.bindStrip(c, this)
        }

        fun refresh(c: Context) {
            val manager = AppWidgetManager.getInstance(c) ?: return
            for (provider in listOf(RemoteWidget::class.java, NavigationWidget::class.java)) {
                val ids = manager.getAppWidgetIds(ComponentName(c, provider))
                if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(c, provider == NavigationWidget::class.java))
            }
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context, this is NavigationWidget))
    }
}
