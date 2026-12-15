package dev.ross.remote

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

@Composable
internal fun QuickPreferences(s: State, remote: RemoteController) {
    val c = LocalContext.current
    val p = s.prefs
    var blocked by remember { mutableStateOf(!QuickAccess.enabled(c)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        blocked = !ok || !QuickAccess.enabled(c)
        remote.options(remote.state.value.prefs.copy(notification = !blocked))
    }
    val ready = s.saved && s.tv?.quickEligible() == true
    if (!ready) {
        Copy("Connect to a TV with secure pairing before setting up shortcuts.")
        if (p.locked || p.notification) Primary("Disable all quick access") {
            remote.options(p.copy(locked=false, lockedPower=false, notification=false))
        }
        return
    }
    Eyebrow("On this phone")
    Option("Allow while locked", p.locked) {
        remote.options(p.copy(locked=it, lockedPower=false))
    }
    Copy("Use the notification or tile to open the remote. Anyone holding your locked phone can use the TV buttons you allow.")
    if (p.locked) Option("Include power", p.lockedPower) { remote.options(p.copy(lockedPower=it)) }
    HorizontalDivider()
    Option("Remote notification", p.notification) { on ->
        if (on && Build.VERSION.SDK_INT >= 33 &&
            c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            permission.launch("android.permission.POST_NOTIFICATIONS")
        else {
            blocked = !QuickAccess.enabled(c)
            remote.options(p.copy(notification=on && !blocked))
        }
    }
    Copy("After connecting, keep volume and mute handy for two hours. Tap the notification for the compact remote. Requires secure pairing.")
    if (blocked) TextButton(onClick={
        c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,c.packageName))
    }) { Text("Phone notification settings") }
    Primary("Open compact remote") { c.startActivity(QuickAccess.compact(c,"preview")) }
    Eyebrow("More shortcuts")
    if (Build.VERSION.SDK_INT >= 33) {
        var hint by remember { mutableStateOf("") }
        OutlinedButton(onClick = {
            c.getSystemService(StatusBarManager::class.java)?.requestAddTileService(
                ComponentName(c, RemoteTile::class.java), "TV remote", Icon.createWithResource(c,R.drawable.ic_quick),
                c.mainExecutor) { result ->
                    hint = if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                        result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)
                        "Look for TV remote in Quick Settings." else "Use Edit in Quick Settings to add TV remote."
                }
        }) { Text("Add Quick Settings tile") }
        if(hint.isNotEmpty()) Copy(hint)
    } else Copy("Edit Quick Settings to add TV remote.")
    Copy("For a home screen widget, hold an empty space, choose Widgets and look for TV remote. Shortcuts use the last paired TV. Android may ask you to unlock first.")
}
