package dev.ross.remote

import androidx.compose.ui.res.stringResource
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

internal val midnight =
    darkColorScheme(
        background = Color(0xff101418),
        surface = Color(0xff181e23),
        surfaceContainerLow = Color(0xff1a2026),
        surfaceContainerHigh = Color(0xff323c45),
        surfaceVariant = Color(0xff242c34),
        primary = Color(0xffa4f4d4),
        onPrimary = Color(0xff0d352b),
        secondaryContainer = Color(0xff374652),
        onSecondaryContainer = Color(0xffeff9ff),
        onSurface = Color(0xfff1f5f7),
        onBackground = Color(0xfff1f5f7),
        onSurfaceVariant = Color(0xffbdc8d2),
        outline = Color(0xff85939e),
        error = Color(0xffff9f9b),
    )
internal val pearl =
    lightColorScheme(
        background = Color(0xffedf2f5),
        surface = Color.White,
        surfaceContainerLow = Color(0xffe1e9ef),
        surfaceContainerHigh = Color.White,
        surfaceVariant = Color(0xfffdfefe),
        primary = Color(0xff006852),
        onPrimary = Color.White,
        secondaryContainer = Color(0xffccede4),
        onSecondaryContainer = Color(0xff12392e),
        onSurface = Color(0xff17262d),
        onBackground = Color(0xff17262d),
        onSurfaceVariant = Color(0xff425660),
        outline = Color(0xff798a93),
        error = Color(0xffa12c36),
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteApp(remote: RemoteController, requestAccess: () -> Unit) {
    val s by remote.state.collectAsStateWithLifecycle()
    val dark =
        when (s.prefs.appearance) {
            Appearance.Dark -> true
            Appearance.Light -> false
            Appearance.System -> isSystemInDarkTheme()
        }
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.let {
            WindowCompat.getInsetsController(it.window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(colorScheme = if (dark) midnight else pearl) {
        CompositionLocalProvider(
            LocalHaptics provides s.prefs.haptics,
            LocalContentColor provides colors.onSurface,
        ) {
            var panel by rememberSaveable(s.tv?.id, s.setup) { mutableStateOf<Panel?>(null) }
            var voice by remember(s.tv?.id, s.setup) { mutableStateOf<Boolean?>(null) }
            val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
            LaunchedEffect(s.saved) { if (s.saved) OfflineCatalog.load(context) }
            val show: (Panel) -> Unit = { panel = it }
            val close: () -> Unit = { panel = null }
            val c = colors
            Box(
                Modifier.fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(lerp(c.background, c.primary, .045f), c.background, c.background)
                        )
                    )
                    .safeDrawingPadding()
                    .imePadding(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(Modifier.widthIn(max = 480.dp).fillMaxSize().padding(horizontal = 20.dp)) {
                    if (!s.permission || s.setup || s.tv == null) {
                        Setup(s, remote, requestAccess, show)
                    } else {
                        Header(s, remote, show)
                        if (s.live) Deck(s, remote, show) { voice = it }
                        else Connection(s, remote, show) { voice = true }
                    }
                }
                if (s.feedback.isNotBlank() && panel == null) {
                    LaunchedEffect(s.feedback) {
                        delay(2600)
                        remote.clearFeedback()
                    }
                    Snackbar(Modifier.align(Alignment.BottomCenter).padding(18.dp)) {
                        Text(s.feedback)
                    }
                }
            }
            voice?.let { ShowSheet(s, remote, it, false) { voice = null } }
            PowerQuestion(s, remote)
            panel?.let { current ->
                ModalBottomSheet(
                    onDismissRequest = close,
                    // Without PartiallyExpanded, the sheet opens fully, as skipPartiallyExpanded did.
                    sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
                    containerColor = c.surface,
                    contentColor = c.onSurface,
                ) {
                    Sheet(current, s, remote, show, close)
                }
            }
            BackHandler(panel == null && s.setup && s.profiles.TVs.isNotEmpty() && s.permission) {
                remote.select(s.profiles.TVs.first())
            }
        }
    }
}

@Composable
fun Title(text: String) {
    Text(
        text,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-.7).sp,
    )
}

@Composable
fun Copy(text: String) {
    Text(text, fontSize = 15.sp, lineHeight = 22.sp, color = colors.onSurfaceVariant)
}

@Composable
fun Eyebrow(text: String) {
    Text(
        text.uppercase(),
        fontSize = 11.sp,
        letterSpacing = 1.6.sp,
        fontWeight = FontWeight.Bold,
        color = colors.primary,
    )
}

@Composable
fun Primary(label: String, enabled: Boolean = true, action: () -> Unit) {
    Button(
        onClick = action,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
    ) {
        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    }
}

@Composable
private fun Setup(s: State, remote: RemoteController, request: () -> Unit, show: (Panel) -> Unit) {
    var ip by rememberSaveable { mutableStateOf("") }
    var manual by rememberSaveable { mutableStateOf(false) }
    val c = colors
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Eyebrow(stringResource(R.string.ui_app_name_eyebrow))
            Spacer(Modifier.weight(1f))
            Action(stringResource(R.string.ui_settings), icon = Glyph.SETTINGS) { show(Panel.SETTINGS) }
        }
        val fresh = s.profiles.TVs.isEmpty() && s.nearby.isEmpty() && !s.scanning && !manual
        if (fresh) {
            Box(Modifier.fillMaxWidth().height(212.dp), contentAlignment = Alignment.Center) {
                listOf(202, 156, 112).forEach { radius ->
                    Box(Modifier.size(radius.dp).border(1.dp, c.primary.copy(.16f), CircleShape))
                }
                Box(
                    Modifier.size(102.dp).background(c.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    IconLine(Glyph.TV, 50.dp, c.onPrimary)
                }
            }
        }
        Text(
            if (fresh) stringResource(R.string.ui_find_your_tv) else stringResource(R.string.ui_your_tvs),
            fontSize = 36.sp,
            letterSpacing = (-1.2).sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 42.sp,
        )
        if (!s.permission || fresh) {
            Copy(
                stringResource(R.string.ui_setup_intro)
            )
        }
        fun detail(t: Tv) = listOf(t.model, t.ip).filter(String::isNotEmpty).joinToString("   ·   ")
        if (s.permission) {
            if (s.profiles.TVs.isNotEmpty()) Eyebrow(stringResource(R.string.ui_saved))
            s.profiles.TVs.forEach { Item(it.name, detail(it), Glyph.TV) { remote.select(it) } }
            if (s.scanning) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Copy(stringResource(R.string.ui_looking))
            }
            if (s.nearby.isNotEmpty()) Eyebrow(stringResource(R.string.ui_on_network))
            s.nearby.forEach { Item(it.name, detail(it), Glyph.TV) { remote.select(it) } }
            if (s.problem.isNotEmpty()) Copy(s.problem)
        }
        if (!s.scanning) {
            Primary(
                if (!s.permission) stringResource(R.string.ui_allow_and_search)
                else if (fresh) stringResource(R.string.ui_find_tvs) else stringResource(R.string.ui_search_again),
                action = request,
            )
            if (s.permission && !manual) {
                OutlinedButton(
                    onClick = { manual = true },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                ) {
                    Text(stringResource(R.string.ui_enter_ip))
                }
            }
        }
        if (manual && s.permission) {
            Copy(stringResource(R.string.ui_find_address))
            OutlinedTextField(
                ip,
                { ip = it.take(15) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ui_tv_address)) },
                placeholder = { Text("192.168.1.40") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            Primary(stringResource(R.string.ui_connect), !s.scanning) { remote.scan(ip.trim()) }
        }
        if (fresh) Copy(stringResource(R.string.ui_privacy))
    }
}

@Composable
fun Item(title: String, detail: String = "", icon: Glyph? = null, click: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.surfaceContainerLow)
            .clickable(onClick = click)
            .padding(17.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) IconLine(icon, 26.dp, colors.primary)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            if (detail.isNotEmpty()) Copy(detail)
        }
        IconLine(Glyph.RIGHT, 18.dp, colors.onSurfaceVariant)
    }
}

@Composable
private fun Header(s: State, remote: RemoteController, show: (Panel) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            Modifier.weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClickLabel = stringResource(R.string.ui_switch_tv)) { remote.devices() }
                .heightIn(min = 50.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    s.tv?.name.orEmpty(),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    letterSpacing = (-.4).sp,
                    modifier = Modifier.weight(1f, false),
                )
                IconLine(Glyph.DOWN, 19.dp, colors.onSurfaceVariant)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier.size(7.dp)
                        .background(if (s.live) colors.primary else colors.outline, CircleShape)
                )
                val condition =
                    when {
                        s.checkingPower -> stringResource(R.string.ui_checking_tv)
                        s.live && s.recentPowerOff -> stringResource(R.string.ui_power_requested)
                        s.live && s.wakeGuard -> stringResource(R.string.ui_starting_tv)
                        else -> stringResource(s.status.res)
                    }
                Text(
                    if (s.live && s.tv?.plain == true)
                        stringResource(R.string.ui_status_unencrypted, condition)
                    else condition,
                    color = if (s.live) colors.primary else colors.onSurfaceVariant,
                    fontSize = 13.sp,
                )
            }
        }
        Action(stringResource(R.string.ui_settings), icon = Glyph.SETTINGS, background = Color.Transparent) {
            show(Panel.SETTINGS)
        }
        Action(
            stringResource(R.string.key_power),
            icon = Glyph.POWER,
            background = colors.error.copy(.12f),
            tint = colors.error,
        ) {
            remote.power()
        }
    }
}

@Composable
private fun Connection(s: State, remote: RemoteController, show: (Panel) -> Unit, shows: () -> Unit) {
    val waiting = s.status in setOf(Status.CONNECTING, Status.WAKE, Status.STARTING, Status.PAIR)
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 42.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Box(
            Modifier.size(90.dp).background(colors.primary.copy(.10f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (waiting) CircularProgressIndicator(Modifier.fillMaxSize(), strokeWidth = 2.dp)
            IconLine(Glyph.TV, 40.dp, colors.primary)
        }
        Title(if (s.status == Status.PAIR) stringResource(R.string.ui_check_your_tv) else stringResource(s.status.res))
        Copy(
            when (s.status) {
                Status.PAIR ->
                    stringResource(R.string.ui_pair_help)
                Status.CONNECTING -> stringResource(R.string.ui_connecting_help)
                Status.WAKE -> stringResource(R.string.ui_waking)
                Status.STARTING ->
                    stringResource(R.string.ui_starting_help)
                Status.AUTH ->
                    stringResource(R.string.ui_auth_help)
                else -> s.problem.ifEmpty { stringResource(R.string.ui_reconnect_or_choose) }
            }
        )
        if (s.saved && powerChoice(s) == PowerAction.WAKE && s.tv?.quickEligible() == true && !waiting)
            Item(stringResource(R.string.shows), stringResource(R.string.shows_wake_hint), Glyph.MIC, shows)
        if (!waiting) {
            Primary(if (s.status == Status.AUTH) stringResource(R.string.ui_pair_again) else stringResource(R.string.ui_reconnect)) {
                remote.retry(reset = s.status == Status.AUTH)
            }
            if (s.allowPlain)
                Item(stringResource(R.string.ui_try_unencrypted), stringResource(R.string.ui_try_unencrypted_detail)) {
                    show(Panel.LEGACY)
                }
            if (!s.tv?.mac.isNullOrEmpty())
                Item(stringResource(R.string.ui_turn_tv_on), stringResource(R.string.ui_try_waking), Glyph.POWER) { remote.power() }
        }
        OutlinedButton(
            onClick = remote::devices,
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
        ) {
            Text(if (waiting) stringResource(R.string.ui_cancel) else stringResource(R.string.ui_choose_tv))
        }
        Item(stringResource(R.string.ui_connection_help), stringResource(R.string.ui_pairing_and_power), Glyph.TV) { show(Panel.HELP) }
    }
}
