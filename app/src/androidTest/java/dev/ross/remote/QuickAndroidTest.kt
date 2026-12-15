package dev.ross.remote

import android.app.*
import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.view.View
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test

class QuickAndroidTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext.applicationContext as RemoteAppHost
    private val sent = CopyOnWriteArrayList<Command>()
    private val tv = Tv("192.168.1.45","demo","Room fixture",pin="test-pin")
    private val memory = object : Store {
        override var profiles = Profiles(listOf(tv),Preferences(locked=true,notification=true))
        override suspend fun token(tv: Tv) = "fixture-token"
        override suspend fun saveToken(tv: Tv, token: String?) {}
    }
    private val fixture = object : Provider {
        override fun scan() = emptyFlow<Tv>()
        override suspend fun identify(ip: String) = tv
        override suspend fun wake(mac: String): WakeReceipt = error("unexpected power")
        override fun session(tv: Tv,token: String?,commands: Flow<Command>) = flow {
            check(token == "fixture-token")
            emit(Signal.Connected(tv.pin,token))
            commands.collect { sent.add(it) }
        }
    }

    private fun shell(cmd: String) {
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }
        Thread.sleep(1100)
    }

    private fun shot(name: String) {
        Thread.sleep(1400)
        val image = checkNotNull(inst.uiAutomation.takeScreenshot())
        val dir = File(app.getExternalFilesDir(null),"screens")
        dir.mkdirs()
        File(dir,"$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
        image.recycle()
    }

    private fun until(message: String, test: () -> Boolean) {
        repeat(100) { if(test()) return; Thread.sleep(100) }
        assertTrue(message,test())
    }

    @Test fun secureShortcuts() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("secureEmulator")=="yes")
        val km=app.getSystemService(KeyguardManager::class.java)!!
        assertTrue(km.isDeviceSecure)
        val manager=app.getSystemService(NotificationManager::class.java)!!
        val scope = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        val remote = RemoteController(scope,memory,fixture)
        inst.runOnMainSync { app.session = Session(app,remote) }
        val full=inst.startActivitySync(Intent(app,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        until("Notification was not published") { manager.activeNotifications.isNotEmpty() }
        val card = manager.activeNotifications.first().notification
        assertEquals(3,card.actions.size)
        assertFalse(card.extras.toString().contains(tv.name))
        shell("cmd statusbar expand-notifications")
        shot("14-notification")
        shell("cmd statusbar collapse")
        // Render the actual RemoteViews at a launcher-like size. This isn't a launcher screenshot.
        val density = full.resources.displayMetrics.density
        lateinit var widget: Bitmap
        inst.runOnMainSync {
            val view=RemoteWidget.views(app).apply(full,FrameLayout(full))
            fun exact(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp*density).toInt(),View.MeasureSpec.EXACTLY)
            view.measure(exact(316),exact(64))
            view.layout(0,0,view.measuredWidth,view.measuredHeight)
            widget = Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(widget))
            view.findViewById<View>(R.id.up).performClick()
        }
        File(app.getExternalFilesDir(null),"screens/widget.png").outputStream().use {
            widget.compress(Bitmap.CompressFormat.PNG,100,it)
        }
        widget.recycle()
        until("widget volume") { sent.contains(Command.Button(Key.VOLUP)) }
        // Put the real tile on the first page of the disposable emulator's system panel.
        shell("settings put secure sysui_qs_tiles 'custom(dev.ross.remote/.RemoteTile),internet,bt,flashlight'")
        shell("cmd statusbar expand-settings")
        shot("14-settings-tile")
        val monitor = inst.addMonitor(CompactActivity::class.java.name, null, false)
        shell("cmd statusbar click-tile dev.ross.remote/.RemoteTile")
        val viaTile = inst.waitForMonitorWithTimeout(monitor, 4500)
        inst.removeMonitor(monitor)
        shell("cmd statusbar collapse")
        File(app.getExternalFilesDir(null),"screens/tile.txt").writeText(
            if (viaTile != null) "Compact remote opened by system tile" else "Tile launch unverified"
        )
        val compact = viaTile ?: inst.startActivitySync(QuickAccess.compact(app,"notification"))
        until("compact remote not ready") { remote.state.value.live && compact.hasWindowFocus() }
        shot("15-compact")
        shell("input keyevent 223")
        until("secure keyguard did not lock") { km.isDeviceLocked }
        shell("input keyevent 224")
        until("compact not above keyguard") { compact.hasWindowFocus() && remote.state.value.live }
        shot("16-locked")
        assertTrue(km.isDeviceLocked)
        card.actions[1].actionIntent.send()
        until("locked mute") { sent.contains(Command.Button(Key.MUTE)) }
        inst.runOnMainSync { compact.finish() }
        Thread.sleep(1300)
        assertTrue(km.isDeviceLocked)
        until("socket still held") { !remote.state.value.live }
        card.actions[0].actionIntent.send()
        until("cold shortcut") { sent.contains(Command.Button(Key.VOLDOWN)) }
        until("receiver did not release") { !remote.state.value.live }
        inst.runOnMainSync { remote.options(memory.profiles.prefs.copy(locked=false)) }
        val count=sent.size
        card.actions[1].actionIntent.send()
        Thread.sleep(1200)
        assertEquals(count,sent.size)
        assertTrue(km.isDeviceLocked)
        inst.runOnMainSync {
            remote.options(memory.profiles.prefs.copy(notification=false))
            full.finish()
        }
        until("notification not removed") { manager.activeNotifications.isEmpty() }
        scope.cancel()
    }
}
