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
import androidx.compose.runtime.saveable.rememberSaveable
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
            remote.options(p.copy(locked=false, lockedPower=false, lockedVolumeKeys=false, notification=false))
        }
        return
    }
    Eyebrow("Lock screen")
    Option("Allow while locked", p.locked) {
        remote.options(p.copy(locked=it, lockedPower=false, lockedVolumeKeys=false))
    }
    Copy("Anyone holding your locked phone can use these TV controls. Your phone stays locked.")
    if (p.locked) {
        Option("Power in compact remote", p.lockedPower) { remote.options(p.copy(lockedPower=it)) }
        Option("Phone volume keys in compact remote", p.lockedVolumeKeys) {
            remote.options(p.copy(lockedVolumeKeys=it))
        }
        Copy("While locked, volume keys change the TV only with the compact remote open.")
    }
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
    Copy("Connect once, then expand TV remote on your lock screen. Use the buttons directly if tapping the card asks you to unlock.")
    if (p.notification) {
        Option("Arrows and playback", p.navigation) { remote.options(p.copy(navigation = it)) }
        Eyebrow("Keep notification")
        Choices(Lifetime.entries.map { it.label }, p.lifetime.label) { label ->
            remote.options(p.copy(lifetime = Lifetime.entries.first { it.label == label }))
        }
        Copy("Swipe to dismiss. Reopen the full remote and connect to show it again. Android may clear it after a restart.")
    }
    if (blocked || p.notification) TextButton(onClick={
        c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,c.packageName))
    }) { Text("Phone notification settings") }
    Primary("Open compact remote") { c.startActivity(QuickAccess.compact(c,"preview")) }
    Eyebrow("More shortcuts")
    if (Build.VERSION.SDK_INT >= 33) {
        var hint by rememberSaveable { mutableStateOf("") }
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
    Eyebrow("Widgets")
    Copy("Choose TV remote for volume or TV navigation for a larger pad. Hold an empty home screen area and choose Widgets.")
    Copy("If your lock screen has a widget picker, look for the same controls there. Some phones only offer selected widgets. Use the notification if yours is missing.")
}
