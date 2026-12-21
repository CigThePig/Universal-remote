package dev.ross.remote

import androidx.compose.ui.res.stringResource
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
        Copy(stringResource(R.string.quick_connect_first))
        if (p.locked || p.notification) Primary(stringResource(R.string.quick_disable_all)) {
            remote.options(p.copy(locked=false, lockedPower=false, lockedShows=false, lockedVolumeKeys=false, shortcutIcon=false, deviceControls=false, notification=false))
        }
        return
    }
    Eyebrow(stringResource(R.string.quick_lock_screen))
    Option(stringResource(R.string.quick_allow_locked), p.locked) {
        remote.options(p.copy(locked=it, lockedPower=false, lockedShows=false, lockedVolumeKeys=false, shortcutIcon=false, deviceControls=false))
    }
    Copy(stringResource(R.string.quick_locked_warning))
    if (p.locked) {
        Primary(stringResource(R.string.watch_now)) { c.startActivity(QuickAccess.compact(c,"preview")) }
        Copy(stringResource(R.string.watch_hint))
        Option(stringResource(R.string.quick_locked_power), p.lockedPower) { remote.options(p.copy(lockedPower=it)) }
        Option(stringResource(R.string.quick_locked_volume), p.lockedVolumeKeys) {
            remote.options(p.copy(lockedVolumeKeys=it))
        }
        Copy(stringResource(R.string.quick_locked_volume_help))
        Option(stringResource(R.string.locked_shows), p.lockedShows) { remote.options(p.copy(lockedShows=it)) }
        Copy(stringResource(R.string.locked_shows_help))
        Eyebrow(stringResource(R.string.experiments))
        Option(stringResource(R.string.shortcut_option), p.shortcutIcon) {
            remote.options(p.copy(shortcutIcon=it))
        }
        Copy(stringResource(R.string.shortcut_help))
        if (Build.VERSION.SDK_INT >= 30) {
            Option(stringResource(R.string.controls_option), p.deviceControls) {
                remote.options(p.copy(deviceControls=it))
            }
            if (p.deviceControls) {
                val scope = rememberCoroutineScope()
                var unavailable by remember { mutableStateOf(false) }
                OutlinedButton(onClick = {
                    unavailable = runCatching { TvCatalog(c, scope).requestMute() }.isFailure
                }) { Text(stringResource(R.string.request_mute)) }
                Copy(stringResource(if (unavailable) R.string.manual_controls else R.string.controls_help))
            }
        }
    }
    HorizontalDivider()
    Option(stringResource(R.string.quick_notification), p.notification) { on ->
        if (on && Build.VERSION.SDK_INT >= 33 &&
            c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            permission.launch("android.permission.POST_NOTIFICATIONS")
        else {
            blocked = !QuickAccess.enabled(c)
            remote.options(p.copy(notification=on && !blocked))
        }
    }
    Copy(stringResource(R.string.quick_notification_help))
    if (p.notification) {
        Option(stringResource(R.string.quick_navigation), p.navigation) { remote.options(p.copy(navigation = it)) }
        Eyebrow(stringResource(R.string.quick_keep_notification))
        val lifetimes = Lifetime.entries.map { stringResource(it.res) }
        Choices(lifetimes, stringResource(p.lifetime.res)) { label ->
            remote.options(p.copy(lifetime = Lifetime.entries[lifetimes.indexOf(label)]))
        }
        Copy(stringResource(R.string.quick_dismiss_help))
    }
    if (blocked || p.notification) TextButton(onClick={
        c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,c.packageName))
    }) { Text(stringResource(R.string.quick_notification_settings)) }
    if (!p.locked) Primary(stringResource(R.string.quick_open_compact)) { c.startActivity(QuickAccess.compact(c,"preview")) }
    Eyebrow(stringResource(R.string.quick_more_shortcuts))
    if (Build.VERSION.SDK_INT >= 33) {
        var hint by rememberSaveable { mutableIntStateOf(0) }
        val tile = stringResource(R.string.tv_remote)
        OutlinedButton(onClick = {
            c.getSystemService(StatusBarManager::class.java)?.requestAddTileService(
                ComponentName(c, RemoteTile::class.java), tile, Icon.createWithResource(c,R.drawable.ic_quick),
                c.mainExecutor) { result ->
                    hint = if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                        result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)
                        R.string.quick_tile_added else R.string.quick_tile_manual
                }
        }) { Text(stringResource(R.string.quick_add_tile)) }
        if (hint != 0) Copy(stringResource(hint))
    } else Copy(stringResource(R.string.quick_edit_tiles))
    Eyebrow(stringResource(R.string.quick_widgets))
    Copy(stringResource(R.string.quick_widgets_help))
    Copy(stringResource(R.string.quick_lock_widgets_help))
}
