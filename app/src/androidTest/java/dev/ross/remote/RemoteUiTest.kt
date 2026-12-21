package dev.ross.remote

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.lifecycleScope
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.*

class RemoteUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val discover = CompletableDeferred<Unit>()
    private val accept = CompletableDeferred<Unit>()
    private val launches = mutableListOf<Method>()
    private val sent = mutableListOf<Command>()
    private val sample =
        Tv(
            "192.168.1.42",
            "sample",
            "Living Room",
            "UN55NU7100",
            "",
            "20:11:22:33:44:55",
            true,
            networkType = "Wi-Fi",
            wifiMac = "20:11:22:33:44:55",
        )
    private val second = Tv("192.168.1.49", "other", "Bedroom", "UE43")
    private val links = mutableListOf<NetflixRequest>()
    private var hear: ((Hearing) -> Unit)? = null
    private val scripted = object : ShowMic {
        override val supported = true
        override fun listen(emit: (Hearing) -> Unit) {
            hear = emit
            emit(Hearing.Listening("Play Stranger Things", .75f))
        }
        override fun cancel() { hear = null }
    }
    private val fake =
        object : Provider {
            override fun scan() = flow {
                discover.await()
                emit(sample)
                emit(second)
            }

            override suspend fun identify(ip: String) = sample

            override suspend fun wake(mac: String): WakeReceipt {
                error("No automatic power actions")
            }

            override suspend fun app(tv: Tv,id: String,method: Method,launch: Boolean): AppResult {
                launches.add(method)
                return AppResult(200,AppStatus.VISIBLE,true)
            }

            override suspend fun title(tv: Tv, request: NetflixRequest): AppResult {
                links.add(request)
                return AppResult(201, AppStatus.RUNNING, true)
            }

            override fun session(tv: Tv, token: String?, commands: Flow<Command>) = flow {
                if (tv.id == second.id) {
                    emit(Signal.End(Failure.OFFLINE))
                    return@flow
                }
                emit(Signal.Pairing)
                accept.await()
                emit(Signal.Connected("sample-certificate", "test-credential"))
                commands.collect {
                    sent.add(it)
                    if (it == Command.Apps)
                        emit(
                            Signal.Received(
                                Event.Apps(
                                    listOf(
                                            "Apple TV",
                                            "Disney+",
                                            "Netflix",
                                            "Plex",
                                            "Prime Video",
                                            "YouTube",
                                        )
                                        .map { title ->
                                            catalog.find { it.name == title }
                                                ?: AppLink("example", title)
                                        }
                                )
                            )
                        )
                }
            }
        }

    private fun shot(name: String) {
        rule.waitForIdle()
        Thread.sleep(if (name == "04-pair") 1700 else 800)
        rule.waitForIdle()
        val dir = File(inst.targetContext.getExternalFilesDir(null), "screens")
        dir.mkdirs()
        val image = checkNotNull(inst.uiAutomation.takeScreenshot())
        File(dir, "$name.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        image.recycle()
    }

    private fun tap(text: String) {
        rule.onNodeWithText(text).performScrollTo().performClick()
    }

    private fun button(name: String) {
        rule.onNodeWithContentDescription(name).performClick()
    }

    private fun waitText(text: String) {
        rule.waitUntil(10000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun remoteWalkthrough() {
        if (android.os.Build.VERSION.SDK_INT >= 37) {
            val allowed =
                inst.targetContext.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            waitText(if (allowed) "Find TVs" else "Allow access & search")
        }
        shot("01-launch")
        val prefs =
            object : Store {
                override var profiles = Profiles(prefs = Preferences(appearance = Appearance.Dark))

                override suspend fun token(tv: Tv) = null

                override suspend fun saveToken(tv: Tv, token: String?) {}
            }
        lateinit var remote: RemoteController
        rule.runOnUiThread {
            val activity = rule.activity
            remote = RemoteController(activity.lifecycleScope, prefs, fake)
            remote.foreground(true, "Wi-Fi", 1L)
            activity.setContent {
                CompositionLocalProvider(LocalShowMic provides scripted) {
                    RemoteApp(remote) { remote.scan() }
                }
            }
        }
        tap("Find TVs")
        shot("02-search")
        discover.complete(Unit)
        waitText("Living Room")
        shot("03-select")
        tap("Living Room")
        waitText("Check your TV")
        shot("04-pair")
        accept.complete(Unit)
        waitText("Connected")
        shot("05-remote-dark")
        tap("Shows")
        waitText("Play Stranger Things")
        shot("05a-listening")
        rule.runOnIdle {
            Assert.assertTrue(links.isEmpty())
            checkNotNull(hear)(Hearing.Final(listOf("Play Stranger Things on Netflix"), .99f))
        }
        waitText("Play on TV")
        shot("05b-confirm")
        tap("Play on TV")
        waitText("Send again")
        shot("05c-sent")
        button("Close")
        tap("Shows")
        waitText("Play Stranger Things")
        rule.runOnIdle { checkNotNull(hear)(Hearing.Final(listOf("Find The Office"), .95f)) }
        waitText("Series  ·  2001")
        waitText("Series  ·  2005")
        shot("05d-results")
        rule.runOnIdle {
            Assert.assertEquals("80057281", links.single().id)
            Assert.assertEquals(TitleRoute.CATALOG, links.single().route)
            Assert.assertFalse(remote.state.value.report("1", "17", "dev").contains("Stranger Things"))
        }
        button("Close")
        tap("Shows")
        waitText("Play Stranger Things")
        rule.runOnIdle { checkNotNull(hear)(Hearing.Final(listOf("Play Wednesday"), .98f)) }
        waitText("Send again")
        rule.runOnIdle { Assert.assertEquals(listOf("80057281", "81231974"), links.map { it.id }) }
        button("Close")
        tap("Shows")
        waitText("Play Stranger Things")
        val stale = checkNotNull(hear)
        button("Cancel listening")
        rule.runOnIdle { stale(Hearing.Final(listOf("Play Wednesday"), .99f)) }
        waitText("What would you like to watch?")
        button("Close")
        rule.runOnIdle { Assert.assertEquals(2, links.size) }
        button("Up")
        button("Volume up")
        tap("Touchpad")
        shot("06-touchpad")
        rule.onNodeWithContentDescription("Touchpad").performTouchInput { swipeLeft() }
        tap("D-pad")
        button("More")
        shot("07-more")
        button("Close")
        for (name in listOf("Apps", "Text", "Media", "Keypad")) {
            tap(name)
            if (name == "Apps") {
                rule.waitForIdle()
                waitText("YouTube")
            }
            shot("08-" + name.lowercase())
            if (name == "Apps") {
                tap("Netflix")
                rule.waitForIdle()
                rule.runOnIdle { Assert.assertEquals(listOf(Method.SECURE), launches) }
                tap("Manage")
                tap("Netflix")
                waitText("Launch app")
                shot("08-launch-options")
            }
            if (name == "Text") {
                rule.onNode(hasSetTextAction()).performScrollTo().performTextInput("Test phrase")
                tap("Send text")
                rule.waitForIdle()
                rule.runOnIdle {
                    Assert.assertTrue(sent.filterIsInstance<Command.Type>().single().finish)
                    Assert.assertFalse(
                        remote.state.value.report("2", "17", "test").contains("Test phrase")
                    )
                }
            }
            button("Close")
        }
        button("Power")
        waitText("Turn off the TV?")
        shot("08-power")
        rule.runOnIdle { remote.dismissPower() }
        button("Settings")
        shot("09-settings")
        tap("Quick access")
        shot("09-quick")
        rule.runOnIdle { remote.options(prefs.profiles.prefs.copy(locked=true, deviceControls=true)) }
        waitText("Open for this show")
        shot("09-watch")
        rule.onNodeWithText("Add Mute to Device controls").performScrollTo()
        shot("09-pickers")
        button("Close")
        button("Settings")
        tap("Advanced")
        tap("Diagnostics")
        shot("10-diagnostics")
        button("Close")
        rule.runOnIdle {
            Assert.assertTrue(sent.contains(Command.Button(Key.UP)))
            Assert.assertTrue(sent.contains(Command.Button(Key.VOLUP)))
            Assert.assertTrue(sent.contains(Command.Button(Key.LEFT)))
            Assert.assertFalse(sent.contains(Command.Button(Key.POWER)))
            remote.options(prefs.profiles.prefs.copy(appearance = Appearance.Light))
        }
        shot("11-remote-light")
        button("Settings")
        tap("Advanced")
        tap("Compatibility test")
        shot("11-checks")
        button("Close")
        rule.runOnIdle { remote.foreground(true, "Offline", null) }
        shot("12-disconnected")
        button("Settings")
        tap("Advanced")
        tap("Power options")
        shot("12-wake")
        button("Close")
        rule.runOnIdle {
            remote.foreground(true, "Wi-Fi", 2L)
            remote.select(second)
        }
        waitText("Choose TV")
        shot("13-unreachable")
    }

    @Test
    fun encryptedTokenIsBoundToTv() = runBlocking {
        val store = Vault(inst.targetContext)
        val tv = sample.copy(pin = "fixture")
        store.saveToken(tv, "demo-token")
        Assert.assertEquals("demo-token", store.token(tv))
        Assert.assertTrue(runCatching { store.token(tv.copy(pin = "other")) }.isFailure)
        store.saveToken(tv, null)
        Assert.assertNull(store.token(tv))
    }
}
