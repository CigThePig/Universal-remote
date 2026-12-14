package dev.ross.remote

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri

private const val LOCAL = "android.permission.ACCESS_LOCAL_NETWORK"

class MainActivity : ComponentActivity() {
    private val remote get() = session.remote
    private var visible = false
    private var asked = false
    private var lastVolume = 0L
    private val permission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            asked = true
            refresh()
            if (allowed && remote.state.value.setup) remote.scan()
        }

    private fun allowed() =
        Build.VERSION.SDK_INT < 37 ||
            checkSelfPermission(LOCAL) == PackageManager.PERMISSION_GRANTED

    private fun refresh() { if (visible) session.refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RemoteApp(
                remote,
                requestAccess = {
                    when {
                        allowed() -> {
                            refresh()
                            remote.scan()
                        }
                        asked && !shouldShowRequestPermissionRationale(LOCAL) ->
                            startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    "package:$packageName".toUri(),
                                )
                            )
                        else -> permission.launch(LOCAL)
                    }
                },
            )
        }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        session.acquire(this)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onStop() {
        visible = false
        session.release(this)
        super.onStop()
    }

    private fun useVolume(keyCode: Int): Boolean {
        val s = remote.state.value
        return visible &&
            hasWindowFocus() && !lockedNow &&
            s.live &&
            s.prefs.volumeKeys &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!useVolume(keyCode)) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0 || event.eventTime - lastVolume >= 140) {
            lastVolume = event.eventTime
            remote.send(
                Command.Button(
                    if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) Key.VOLUP else Key.VOLDOWN
                )
            )
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        useVolume(keyCode) || super.onKeyUp(keyCode, event)
}
