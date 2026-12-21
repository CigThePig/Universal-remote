package dev.ross.remote

import android.app.*
import android.service.controls.Control
import android.service.controls.actions.CommandAction
import android.service.controls.actions.ControlAction
import java.util.concurrent.Flow.Subscriber
import java.util.concurrent.Flow.Subscription
import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.view.View
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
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
        override var profiles = Profiles(listOf(tv),Preferences(appearance=Appearance.Dark,locked=true,lockedVolumeKeys=true,shortcutIcon=true,deviceControls=true,notification=true,lifetime=Lifetime.Extended))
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

    private fun shell(cmd: String, settleMs: Long = 1100) {
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }
        Thread.sleep(settleMs)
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

    private fun systemLabel(text: String) =
        inst.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(text)?.firstOrNull {
            it.isVisibleToUser && it.packageName in setOf("com.android.systemui", "dev.ross.remote") && it.text?.toString() == text
        }

    private fun tapLabel(text: String): Boolean {
        val node = systemLabel(text) ?: return false
        val bounds = android.graphics.Rect()
        node.getBoundsInScreen(bounds)
        shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
        return true
    }

    private fun tapControl(label: String, x: Int, y: Int) {
        val node = inst.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)
            ?.firstOrNull { it.isVisibleToUser && it.contentDescription?.toString() == label }
        val bounds = android.graphics.Rect()
        node?.getBoundsInScreen(bounds)
        shell(if (bounds.isEmpty) "input tap $x $y" else "input tap ${bounds.centerX()} ${bounds.centerY()}")
    }

    private fun controls(catalog: TvCatalog, ids: List<String>?): List<Control> {
        val values = CopyOnWriteArrayList<Control>()
        val done = CompletableDeferred<Unit>()
        catalog.publisher(ids).subscribe(object : Subscriber<Control> {
            lateinit var subscription: Subscription
            override fun onSubscribe(s: Subscription) {
                subscription = s
                s.request(1)
            }
            override fun onNext(item: Control) {
                values.add(item)
                if (ids != null && values.size == ids.size) {
                    subscription.cancel()
                    done.complete(Unit)
                } else subscription.request(1)
            }
            override fun onError(t: Throwable) { done.completeExceptionally(t) }
            override fun onComplete() { done.complete(Unit) }
        })
        runBlocking { withTimeout(5000) { done.await() } }
        return values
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
        assertEquals(Lifetime.Extended.duration,card.timeoutAfter)
        assertFalse(card.actions.any { it.isAuthenticationRequired })
        assertFalse(QuickAccess.keys.contains(Key.POWER))
        assertFalse(memory.profiles.prefs.lockedPower)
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
        inst.runOnMainSync {
            val view = MuteWidget.views(app).apply(full, FrameLayout(full))
            val side = View.MeasureSpec.makeMeasureSpec((56*density).toInt(),View.MeasureSpec.EXACTLY)
            view.measure(side,side)
            view.layout(0,0,view.measuredWidth,view.measuredHeight)
            widget = Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(widget))
        }
        File(app.getExternalFilesDir(null),"screens/mute.png").outputStream().use {
            widget.compress(Bitmap.CompressFormat.PNG,100,it)
        }
        widget.recycle()
        val service = android.content.ComponentName(app, TvControls::class.java)
        assertEquals("android.permission.BIND_CONTROLS", app.packageManager.getServiceInfo(service,0).permission)
        val catalog = TvCatalog(app, scope)
        val listed = controls(catalog, null)
        assertEquals(5, listed.size)
        assertTrue(listed.none { it.title.contains(tv.name) || it.controlId.contains(tv.ip) })
        val favorites = controls(catalog, listed.map { it.controlId })
        assertTrue(favorites.all { it.status == Control.STATUS_OK && !it.isAuthRequired })
        assertEquals(Control.STATUS_DISABLED, controls(catalog, listOf("expired")).single().status)
        inst.runOnMainSync { catalog.requestMute() }
        shot("14-device-request")
        if (!tapLabel("Add") && !full.hasWindowFocus()) shell("input keyevent 4")
        // Put the real tile on the first page of the disposable emulator's system panel.
        shell("cmd statusbar add-tile dev.ross.remote/.RemoteTile")
        shell("cmd statusbar expand-settings")
        shot("14-settings-tile")
        val monitor = inst.addMonitor(LockedRemoteActivity::class.java.name, null, false)
        shell("cmd statusbar click-tile dev.ross.remote/.RemoteTile")
        val viaTile = inst.waitForMonitorWithTimeout(monitor, 4500)
        inst.removeMonitor(monitor)
        shell("cmd statusbar collapse")
        File(app.getExternalFilesDir(null),"screens/tile.txt").writeText(
            if (viaTile != null) "Compact remote opened by system tile" else "Tile launch unverified"
        )
        viaTile?.let { inst.runOnMainSync { it.finish() } }
        shell("input keyevent 3")
        until("background connection") { !remote.state.value.live }
        shell("input keyevent 223")
        until("secure keyguard did not lock") { km.isDeviceLocked }
        shell("input keyevent 224")
        // The API 37 Pixel 6 image (1080x2400 at 480 dpi) shows a notification
        // shelf under the clock. A swipe from the status bar opens tiles instead.
        shot("15-keyguard")
        shell("input tap 166 645")
        // The panel is already open even when it exposes no accessible text.
        // A second swipe here would replace the notification with Quick Settings.
        shot("15-locked-shade")
        assertTrue(km.isDeviceLocked)
        val evidence = File(app.getExternalFilesDir(null),"screens/interactions.txt")
        // System UI can hide its accessibility tree on secure lock screens.
        // Locate only our mint OK button on the fixed CI display from the
        // actual capture, allowing vertical movement from other notifications.
        val capture = android.graphics.BitmapFactory.decodeFile(
            File(app.getExternalFilesDir(null),"screens/15-locked-shade.png").path)
        val center = if (capture.width == 1080 && capture.height == 2400)
            (700..1940).firstOrNull { y ->
                listOf(550, 690).all { x ->
                    listOf(-40,0,40).all { d ->
                        val color = capture.getPixel(x,y+d)
                        android.graphics.Color.red(color) in 145..185 &&
                            android.graphics.Color.green(color) > 225 &&
                            android.graphics.Color.blue(color) in 190..230
                    }
                }
            }?.plus(12) else null
        capture.recycle()
        val clicked = if (center != null) {
            shell("input tap 623 $center")
            true
        } else tapLabel("OK")
        Thread.sleep(700)
        evidence.writeText("System UI OK tapped=$clicked, dispatched=${sent.contains(Command.Button(Key.ENTER))}\n")
        if (!sent.contains(Command.Button(Key.ENTER))) {
            inst.runOnMainSync {
                val pad = checkNotNull(card.bigContentView).apply(full, FrameLayout(full))
                pad.findViewById<View>(R.id.pad_ok).performClick()
            }
        }
        until("notification pad") { sent.contains(Command.Button(Key.ENTER)) }
        assertTrue(km.isDeviceLocked)
        inst.runOnMainSync {
            checkNotNull(card.contentView).apply(full, FrameLayout(full)).findViewById<View>(R.id.mute).performClick()
        }
        until("locked mute") { sent.contains(Command.Button(Key.MUTE)) }
        until("temporary connection released") { !remote.state.value.live }
        inst.runOnMainSync {
            val view=RemoteWidget.views(app,true).apply(full,FrameLayout(full))
            fun exact(dp:Int) = View.MeasureSpec.makeMeasureSpec((dp*density).toInt(),View.MeasureSpec.EXACTLY)
            view.measure(exact(316),exact(216))
            view.layout(0,0,view.measuredWidth,view.measuredHeight)
            widget = Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(widget))
            view.findViewById<View>(R.id.pad_north).performClick()
            view.findViewById<View>(R.id.pad_back).performClick()
        }
        File(app.getExternalFilesDir(null),"screens/navigation.png").outputStream().use {
            widget.compress(Bitmap.CompressFormat.PNG,100,it)
        }
        widget.recycle()
        until("widget pad") { sent.contains(Command.Button(Key.UP)) && sent.contains(Command.Button(Key.RETURN)) }
        until("widget still held") { !remote.state.value.live }
        assertTrue(km.isDeviceLocked)
        val lockedMonitor = inst.addMonitor(LockedRemoteActivity::class.java.name, null, false)
        // A decorated expanded notification uses the header to collapse.
        // Tap the actual content intent area of its collapsed system template.
        val header = if (center != null) {
            shell("input tap 945 ${center-267}")
            shot("15-collapsed")
            true
        } else systemLabel("OK") != null && tapLabel("Universal Remote")
        val tapped = if (center != null) {
            val previous = sent.size
            shell("input tap 644 ${center-187}")
            val muted = sent.drop(previous).contains(Command.Button(Key.MUTE))
            evidence.appendText("Collapsed System UI Mute dispatched=$muted\n")
            assertTrue(km.isDeviceLocked)
            if (lockedMonitor.hits == 0) shell("input tap 340 ${center-187}")
            true
        } else tapLabel("Tap to open · Expand for controls") || tapLabel("TV remote")
        val fromShade = inst.waitForMonitorWithTimeout(lockedMonitor, 2500)
        inst.removeMonitor(lockedMonitor)
        evidence.appendText("Notification header=$header content=$tapped, opened=${fromShade != null}\n")
        shell("cmd statusbar collapse")
        assertTrue(km.isDeviceLocked)
        // Independently test the real TileService while already PIN locked.
        val tileLocked = if (fromShade == null) {
            shell("input keyevent 223")
            shell("input keyevent 224")
            Thread.sleep(1800)
            shell("input tap 166 645")
            assertTrue(km.isDeviceLocked)
            val watch = inst.addMonitor(LockedRemoteActivity::class.java.name, null, false)
            shot("15-tile")
            // First cell on this disposable profile, verified from the system panel capture.
            shell("input tap 160 236")
            val result = inst.waitForMonitorWithTimeout(watch, 4500)
            inst.removeMonitor(watch)
            shell("cmd statusbar collapse")
            evidence.appendText("Locked tile opened=${result != null}\n")
            result
        } else null
        assertTrue(km.isDeviceLocked)
        val compact = fromShade ?: tileLocked ?: inst.startActivitySync(QuickAccess.compact(app,"notification"))
        evidence.appendText("Launch source=" + when {
            fromShade != null -> "system notification"
            tileLocked != null -> "system tile"
            else -> "instrumentation only"
        } + "\n")
        until("cold activity not above keyguard") { compact.hasWindowFocus() && remote.state.value.live }
        shot("16-locked")
        assertTrue(km.isDeviceLocked)
        val before = sent.size
        tapControl("Mute", 540, 2090)
        until("compact mute") { sent.drop(before).contains(Command.Button(Key.MUTE)) }
        assertTrue(km.isDeviceLocked)
        shell("input keyevent 223")
        until("screen off retained socket") { !remote.state.value.live }
        val start = android.os.SystemClock.elapsedRealtime()
        shell("input keyevent 224", 0)
        until("return to remote") { compact.hasWindowFocus() && remote.state.value.live }
        val elapsed = android.os.SystemClock.elapsedRealtime() - start
        assertTrue(km.isDeviceLocked)
        // Wait for a visible window before injecting the first physical key.
        inst.waitForIdleSync()
        val afterWake = sent.size
        shell("input keyevent 24", 0)
        until("volume after wake") { sent.drop(afterWake).contains(Command.Button(Key.VOLUP)) }
        val first = android.os.SystemClock.elapsedRealtime() - start
        shot("16-wake")
        shell("input keyevent --longpress 25")
        until("volume down") { sent.drop(afterWake).contains(Command.Button(Key.VOLDOWN)) }
        evidence.appendText("Wake to ready ${elapsed}ms, through volume at simulated TV ${first}ms including input injection and polling. Locked. Keys: ${sent.drop(afterWake)}\n")
        tapControl("Hide navigation", 219, 1830)
        inst.runOnMainSync { remote.options(memory.profiles.prefs.copy(appearance=Appearance.Light)) }
        shot("16-essentials")
        val afterToggle = sent.size
        tapControl("Pause", 867, 1830)
        until("pause") { sent.drop(afterToggle).contains(Command.Button(Key.PAUSE)) }
        shell("input keyevent 4")
        until("Back did not close") { compact.isFinishing || compact.isDestroyed }
        evidence.appendText("Compact Mute, sleep, wake, volume, Pause, Back dispatched with PIN still locked.\n")
        Thread.sleep(1300)
        assertTrue(km.isDeviceLocked)
        until("socket still held") { !remote.state.value.live }
        shot("17-closed")
        val launcher = Intent.makeMainActivity(android.content.ComponentName(app, TvShortcut::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val shortcut = inst.startActivitySync(launcher)
        until("shortcut above lock") { shortcut.hasWindowFocus() && remote.state.value.live }
        shot("18-shortcut")
        assertTrue(km.isDeviceLocked)
        inst.runOnMainSync { shortcut.finish() }
        until("shortcut released") { !remote.state.value.live }
        val pauseId = remote.state.value.controlIds().entries.single { it.value == Key.PAUSE }.key
        val controlCount = sent.size
        fun action(templateId: String): Int {
            val result = CompletableDeferred<Int>()
            catalog.perform(pauseId, CommandAction(templateId)) { result.complete(it) }
            return runBlocking { withTimeout(6000) { result.await() } }
        }
        assertEquals(ControlAction.RESPONSE_FAIL, action("invalid"))
        assertEquals(ControlAction.RESPONSE_OK, action(pauseId))
        assertEquals(listOf(Command.Button(Key.PAUSE)), sent.drop(controlCount))
        evidence.appendText("Provider catalog and subscribed controls, bad action rejected, Pause delivered via command callback.\n")
        until("controls released") { !remote.state.value.live }
        assertTrue(km.isDeviceLocked)
        // Recreate in-memory ownership with only the saved profile, credential and ticket.
        val restored = RemoteController(scope, memory, fixture)
        inst.runOnMainSync {
            app.session!!.scope.cancel()
            app.session = Session(app, restored)
        }
        val cold = sent.size
        card.actions[0].actionIntent.send()
        until("cold shortcut") { sent.drop(cold).contains(Command.Button(Key.VOLDOWN)) }
        until("receiver did not release") { !restored.state.value.live }
        checkNotNull(card.deleteIntent).send()
        Thread.sleep(400)
        val count = sent.size
        card.actions[1].actionIntent.send()
        Thread.sleep(1100)
        assertEquals(count, sent.size)
        inst.runOnMainSync {
            restored.options(memory.profiles.prefs.copy(locked=false))
            QuickAccess.command(app,Key.HOME).send()
        }
        assertEquals(ControlAction.RESPONSE_FAIL, action(pauseId))
        Thread.sleep(1200)
        assertEquals(count,sent.size)
        assertTrue(km.isDeviceLocked)
        assertTrue(sent.none { it == Command.Button(Key.POWER) })
        inst.runOnMainSync {
            restored.options(memory.profiles.prefs.copy(navigation=false, lifetime=Lifetime.Short))
        }
        inst.waitForIdleSync()
        inst.runOnMainSync {
            assertTrue(QuickAccess.post(app, tv.id))
        }
        until("volume-only card") { manager.activeNotifications.firstOrNull()?.notification?.timeoutAfter == Lifetime.Short.duration }
        val simple = manager.activeNotifications.first().notification
        assertTrue(simple.actions.all { it.isAuthenticationRequired })
        assertEquals(Notification.VISIBILITY_SECRET, simple.visibility)
        inst.runOnMainSync {
            restored.options(memory.profiles.prefs.copy(notification=false))
            full.finish()
        }
        until("notification not removed") { manager.activeNotifications.isEmpty() }
        // Seed a synthetic encrypted profile for the second, fresh CI process.
        val store = Vault(app)
        store.profiles = Profiles(listOf(tv), Preferences(locked=true, shortcutIcon=true))
        runBlocking { store.saveToken(tv, "fixture-token") }
        assertTrue(store.profiles.prefs.shortcutIcon)
        assertEquals("fixture-token", runBlocking { store.token(tv) })
        File(app.getExternalFilesDir(null),"screens/pid.txt").writeText(android.os.Process.myPid().toString())
        scope.cancel()
    }

    @Test fun freshProcess() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("coldEmulator")=="yes")
        val km = app.getSystemService(KeyguardManager::class.java)!!
        assertTrue(km.isDeviceSecure && km.isDeviceLocked)
        val dir = File(app.getExternalFilesDir(null), "screens")
        assertNotEquals(File(dir,"pid.txt").readText(), android.os.Process.myPid().toString())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val remote = RemoteController(scope, Vault(app), fixture)
        inst.runOnMainSync { app.session = Session(app, remote) }
        assertTrue("saved launcher opt-in", remote.state.value.prefs.shortcutIcon)
        assertEquals("fixture-token", runBlocking { Vault(app).token(tv) })
        val compact = inst.startActivitySync(Intent.makeMainActivity(android.content.ComponentName(app, TvShortcut::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        until("cold launch") { compact.hasWindowFocus() && remote.state.value.live }
        inst.runOnMainSync { compact.recreate() }
        var replacement: TvShortcut? = null
        until("recreated activity") {
            inst.runOnMainSync {
                replacement = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED).filterIsInstance<TvShortcut>()
                    .firstOrNull { it !== compact && it.hasWindowFocus() }
            }
            replacement != null && remote.state.value.live
        }
        val recreated = checkNotNull(replacement)
        tapControl("Mute", 540, 2090)
        until("cold mute") { sent.contains(Command.Button(Key.MUTE)) }
        assertTrue(km.isDeviceLocked)
        inst.runOnMainSync { recreated.finish() }
        until("cold close") { !remote.state.value.live }
        assertTrue(km.isDeviceLocked)
        File(dir,"interactions.txt").appendText("Fresh process, encrypted credential, activity recreation, mute, close, PIN still locked.\n")
        scope.cancel()
    }
}
