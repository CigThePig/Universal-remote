package dev.ross.remote

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.net.Inet4Address

private const val LOCAL = "android.permission.ACCESS_LOCAL_NETWORK"

class RemoteModel(app: Application) : AndroidViewModel(app) {
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)!!

    private fun route(): WakeRoute {
        val network = checkNotNull(connectivity.activeNetwork)
        val caps = checkNotNull(connectivity.getNetworkCapabilities(network))
        check(
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        )
        val link =
            checkNotNull(connectivity.getLinkProperties(network)).linkAddresses.first {
                it.address is Inet4Address && localAddress(it.address.hostAddress.orEmpty())
            }
        return WakeRoute(checkNotNull(link.address.hostAddress), link.prefixLength) { socket ->
            check(network == connectivity.activeNetwork)
            network.bindSocket(socket)
        }
    }

    val remote = RemoteController(viewModelScope, Vault(app), SamsungNetwork(wakeRoute = ::route))
}

class MainActivity : ComponentActivity() {
    private val model by viewModels<RemoteModel>()
    private val remote
        get() = model.remote

    private val manager by lazy { getSystemService(ConnectivityManager::class.java)!! }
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

    private val callback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = runOnUiThread { refresh() }

            override fun onLost(network: Network) = runOnUiThread { refresh() }

            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) =
                runOnUiThread {
                    refresh()
                }
        }

    private fun refresh() {
        if (!visible) return
        val n = manager.activeNetwork
        val caps = manager.getNetworkCapabilities(n)
        val name =
            when {
                caps == null -> "Offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "Other network"
            }
        remote.foreground(allowed(), name, n?.networkHandle?.takeUnless { name == "Other network" })
    }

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
        manager.registerDefaultNetworkCallback(callback)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onStop() {
        visible = false
        manager.unregisterNetworkCallback(callback)
        remote.background()
        super.onStop()
    }

    private fun useVolume(keyCode: Int): Boolean {
        val s = remote.state.value
        return visible &&
            hasWindowFocus() &&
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
