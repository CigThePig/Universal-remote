package dev.ross.remote

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

// Display text for model values. The English names in the model remain the vocabulary of
// the session history and the exported diagnostics report.

@get:StringRes
val Key.res: Int?
    get() =
        when (this) {
            Key.POWER -> R.string.key_power
            Key.UP -> R.string.key_up
            Key.DOWN -> R.string.key_down
            Key.LEFT -> R.string.key_left
            Key.RIGHT -> R.string.key_right
            Key.ENTER -> R.string.key_enter
            Key.RETURN -> R.string.key_return
            Key.HOME -> R.string.key_home
            Key.SOURCE -> R.string.key_source
            Key.MENU -> R.string.key_menu
            Key.EXIT -> R.string.key_exit
            Key.VOLUP -> R.string.key_volup
            Key.VOLDOWN -> R.string.key_voldown
            Key.MUTE -> R.string.key_mute
            Key.CHUP -> R.string.key_chup
            Key.CHDOWN -> R.string.key_chdown
            Key.PLAY -> R.string.key_play
            Key.PAUSE -> R.string.key_pause
            Key.STOP -> R.string.key_stop
            Key.FF -> R.string.key_ff
            Key.REWIND -> R.string.key_rewind
            Key.PREVIOUS -> R.string.key_previous
            Key.NEXT -> R.string.key_next
            Key.INFO -> R.string.key_info
            Key.GUIDE -> R.string.key_guide
            Key.TOOLS -> R.string.key_tools
            Key.CH_LIST -> R.string.key_ch_list
            Key.RED -> R.string.key_red
            Key.GREEN -> R.string.key_green
            Key.YELLOW -> R.string.key_yellow
            Key.BLUE -> R.string.key_blue
            Key.HDMI -> R.string.key_hdmi
            Key.HDMI1 -> R.string.key_hdmi1
            Key.HDMI2 -> R.string.key_hdmi2
            Key.HDMI3 -> R.string.key_hdmi3
            Key.HDMI4 -> R.string.key_hdmi4
            Key.TV -> R.string.key_tv
            Key.POWERON -> R.string.key_poweron
            else -> null
        }

// Digits are the same in every language and have no resource.
@Composable fun Key.text(): String = res?.let { stringResource(it) } ?: label

@get:StringRes
val Status.res: Int
    get() =
        when (this) {
            Status.IDLE -> R.string.status_idle
            Status.CONNECTING -> R.string.status_connecting
            Status.PAIR -> R.string.status_pair
            Status.LIVE -> R.string.status_live
            Status.UNREACHABLE -> R.string.status_unreachable
            Status.AUTH -> R.string.status_auth
            Status.STANDBY -> R.string.status_standby
            Status.UNSUPPORTED -> R.string.status_unsupported
            Status.CHANGED -> R.string.status_changed
            Status.WAKE -> R.string.status_wake
            Status.STARTING -> R.string.status_starting
        }

@get:StringRes
val AppStatus.res: Int
    get() =
        when (this) {
            AppStatus.VISIBLE -> R.string.app_status_visible
            AppStatus.RUNNING -> R.string.app_status_running
            AppStatus.STOPPED -> R.string.app_status_stopped
            AppStatus.PRESENT -> R.string.app_status_present
            AppStatus.MISSING -> R.string.app_status_missing
            AppStatus.UNSUPPORTED -> R.string.app_status_unsupported
            AppStatus.DENIED -> R.string.app_status_denied
            AppStatus.UNKNOWN -> R.string.app_status_unknown
        }

@get:StringRes
val Lifetime.res: Int
    get() =
        when (this) {
            Lifetime.Short -> R.string.lifetime_short
            Lifetime.Evening -> R.string.lifetime_evening
            Lifetime.Extended -> R.string.lifetime_extended
        }

@get:StringRes
val Method.res: Int
    get() =
        when (this) {
            Method.NATIVE -> R.string.method_native
            Method.DEEP -> R.string.method_deep
            Method.SECURE -> R.string.method_secure
            Method.LOCAL -> R.string.method_local
            Method.DIAL -> R.string.method_dial
        }

@get:StringRes
val Feature.res: Int
    get() =
        when (this) {
            Feature.LIST -> R.string.feature_list
            Feature.REMOTE -> R.string.feature_remote
            Feature.KEYBOARD -> R.string.feature_keyboard
            Feature.REST -> R.string.feature_rest
            Feature.DIAL -> R.string.feature_dial
            Feature.AUDIO -> R.string.feature_audio
        }

@get:StringRes
val Appearance.res: Int
    get() =
        when (this) {
            Appearance.System -> R.string.appearance_system
            Appearance.Dark -> R.string.appearance_dark
            Appearance.Light -> R.string.appearance_light
        }

@get:StringRes
val Sensitivity.res: Int
    get() =
        when (this) {
            Sensitivity.Fine -> R.string.sensitivity_fine
            Sensitivity.Normal -> R.string.sensitivity_normal
            Sensitivity.Fast -> R.string.sensitivity_fast
        }

// Owner checklist names, in the order of [checks].
private val checkNames =
    intArrayOf(
        R.string.check_0,
        R.string.check_1,
        R.string.check_2,
        R.string.check_3,
        R.string.check_4,
        R.string.check_5,
        R.string.check_6,
        R.string.check_7,
        R.string.check_8,
        R.string.check_9,
        R.string.check_10,
        R.string.check_11,
        R.string.check_12,
        R.string.check_13,
    )

@StringRes fun checkRes(check: String): Int = checkNames[checks.indexOf(check)]

// Short names on the remote's panel buttons.
@get:StringRes
val Panel.res: Int
    get() =
        when (this) {
            Panel.KEYPAD -> R.string.panel_keypad
            Panel.MEDIA -> R.string.panel_media
            Panel.APPS -> R.string.panel_apps
            Panel.TEXT -> R.string.panel_text
            else -> title
        }

// Sheet titles.
@get:StringRes
val Panel.title: Int
    get() =
        when (this) {
            Panel.MORE -> R.string.sheet_more
            Panel.QUICK -> R.string.sheet_quick
            Panel.HELP -> R.string.ui_connection_help
            Panel.ADVANCED -> R.string.sheet_advanced
            Panel.PREFERENCES -> R.string.sheet_preferences
            Panel.CHECKS -> R.string.sheet_checks
            Panel.LEGACY -> R.string.sheet_legacy
            Panel.TEXT -> R.string.sheet_text
            Panel.REPAIR -> R.string.sheet_repair
            Panel.FORGET -> R.string.sheet_forget
            Panel.KEYPAD -> R.string.panel_keypad
            Panel.MEDIA -> R.string.panel_media
            Panel.APPS -> R.string.panel_apps
            Panel.SETTINGS -> R.string.ui_settings
            Panel.DIAGNOSTICS -> R.string.sheet_diagnostics
            Panel.POWER -> R.string.key_power
        }

// Mirrors State.auth, which stays English for the diagnostics report.
@get:StringRes
val State.authRes: Int
    get() =
        when {
            status == Status.AUTH -> R.string.auth_needs_approval
            hasToken -> R.string.auth_saved_token
            live -> R.string.auth_approved_session
            else -> R.string.auth_no_session
        }

// What to try for each owner check, in the order of [checks].
val checkSteps =
    intArrayOf(
        R.string.check_step_0,
        R.string.check_step_1,
        R.string.check_step_2,
        R.string.check_step_3,
        R.string.check_step_4,
        R.string.check_step_5,
        R.string.check_step_6,
        R.string.check_step_7,
        R.string.check_step_8,
        R.string.check_step_9,
        R.string.check_step_10,
        R.string.check_step_11,
        R.string.check_step_12,
        R.string.check_step_13,
    )
