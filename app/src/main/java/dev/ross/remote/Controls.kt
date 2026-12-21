package dev.ross.remote

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.abs
import kotlinx.coroutines.delay

internal val colors
    @Composable get() = MaterialTheme.colorScheme
internal val LocalHaptics = staticCompositionLocalOf { true }

enum class Panel {
    QUICK, HELP, PREFERENCES, ADVANCED,
    REPAIR,
    MORE,
    MEDIA,
    KEYPAD,
    APPS,
    TEXT,
    SETTINGS,
    DIAGNOSTICS,
    CHECKS,
    POWER,
    FORGET,
    LEGACY,
}

enum class Glyph(val path: String) {
    MIC("M9 5A3 3 0 0 1 15 5V11A3 3 0 0 1 9 11ZM5 10V11A7 7 0 0 0 19 11V10M12 18V22M9 22H15"),
    FIND("M3 10A7 7 0 1 1 17 10A7 7 0 1 1 3 10M15 15L21 21"),
    TV("M5 4H19Q22 4 22 7V15Q22 18 19 18H5Q2 18 2 15V7Q2 4 5 4ZM8 21H16"),
    POWER("M12 2V11 M6.5 5.5A9 9 0 1 0 17.5 5.5"),
    SETTINGS(
        "M3 7H6M10 7H21M3 17H14M18 17H21M6 7a2 2 0 1 0 4 0a2 2 0 1 0 -4 0M14 17a2 2 0 1 0 4 0a2 2 0 1 0 -4 0"
    ),
    MENU("M4 6H20M4 12H20M4 18H20"),
    DOWN("M6 9L12 15L18 9"),
    UP("M6 15L12 9L18 15"),
    LEFT("M15 6L9 12L15 18"),
    RIGHT("M9 6L15 12L9 18"),
    PLUS("M4 12H20M12 4V20"),
    MINUS("M4 12H20"),
    RETURN("M9 5L3 11L9 17M4 11H15Q21 11 21 17V19"),
    HOME("M3 10L11 3.5Q12 2.5 13 3.5L21 10V19Q21 21 19 21H15V14H9V21H5Q3 21 3 19Z"),
    MORE(
        "M4 11a1 1 0 1 0 0 2a1 1 0 1 0 0 -2M12 11a1 1 0 1 0 0 2a1 1 0 1 0 0 -2M20 11a1 1 0 1 0 0 2a1 1 0 1 0 0 -2"
    ),
    MUTE("M3 9H7L12 5V19L7 15H3ZM16 10L21 15M21 10L16 15"),
    MEDIA("M5 5L14 12L5 19ZM18 5V19"),
    APPS("M4 4H10V10H4ZM14 4H20V10H14ZM4 14H10V20H4ZM14 14H20V20H14Z"),
    KEYPAD("M5 5H6M11.5 5H12.5M18 5H19M5 12H6M11.5 12H12.5M18 12H19M5 19H6M11.5 19H12.5M18 19H19"),
    TEXT(
        "M4 5H20Q22 5 22 7V17Q22 19 20 19H4Q2 19 2 17V7Q2 5 4 5ZM6 9H6.3M10 9H10.3M14 9H14.3M18 9H18.3M6 12H6.3M10 12H10.3M14 12H14.3M18 12H18.3M9 15H15"
    ),
    SOURCE("M9 4H19Q21 4 21 6V18Q21 20 19 20H9M2 12H15M10 7L15 12L10 17"),
    PAD("M4 12A8 8 0 1 0 20 12A8 8 0 1 0 4 12M10 12A2 2 0 1 0 14 12A2 2 0 1 0 10 12"),
    TOUCH(
        "M4 12V6Q4 4 6 4H18Q20 4 20 6V12M8 15L11 18V10A1.5 1.5 0 0 1 14 10V14L19 16V19L17 22H10L6 17Z"
    ),
    STAR("M12 2L15.1 8.4L22 9.5L17 14.5L18.2 21.5L12 18L5.8 21.5L7 14.5L2 9.5L8.9 8.4Z"),
    CLOSE("M6 6L18 18M18 6L6 18"),
    PLAY("M6 4L20 12L6 20Z"),
    PAUSE("M8 5V19M16 5V19"),
    STOP("M5 5H19V19H5Z"),
    REWIND("M12 5L3 12L12 19ZM21 5L12 12L21 19Z"),
    FF("M3 5L12 12L3 19ZM12 5L21 12L12 19Z"),
}

@Composable
fun IconLine(icon: Glyph, size: Dp = 24.dp, tint: Color = colors.onSurface) {
    val path = remember(icon) { PathParser().parsePathString(icon.path).toPath() }
    Canvas(Modifier.size(size)) {
        val unit = this.size.width / 24
        drawContext.canvas.save()
        drawContext.canvas.scale(unit, unit)
        drawPath(
            path,
            tint,
            style =
                Stroke(
                    if (icon == Glyph.KEYPAD) 3f else 1.9f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
        )
        drawContext.canvas.restore()
    }
}

@Composable
fun Action(
    label: String,
    modifier: Modifier = Modifier,
    icon: Glyph? = null,
    caption: Boolean = false,
    background: Color = colors.surfaceVariant,
    tint: Color = colors.onSurface,
    repeat: Boolean = false,
    hold: (() -> Unit)? = null,
    textSize: TextUnit = 15.sp,
    size: Dp = 24.dp,
    shape: Shape = CircleShape,
    click: () -> Unit,
) {
    val input = remember { MutableInteractionSource() }
    val holdLabel = if (hold != null) stringResource(R.string.ui_hold, label) else null
    val pressed by input.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.91f else 1f, tween(85))
    val haptic = LocalHapticFeedback.current
    val vibrate = LocalHaptics.current
    val latest by rememberUpdatedState(click)
    var repeated by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) {
        if (pressed) {
            repeated = false
            if (repeat) {
                delay(300)
                while (true) {
                    repeated = true
                    latest()
                    delay(145)
                }
            }
        }
    }
    Box(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(if (pressed) lerp(background, tint, .19f) else background)
            .combinedClickable(
                interactionSource = input,
                indication = LocalIndication.current,
                role = Role.Button,
                onLongClick = hold,
                onLongClickLabel = holdLabel,
                onClick = {
                    if (!repeated) {
                        if (vibrate) haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                        latest()
                    }
                    repeated = false
                },
            )
            .semantics { if (icon != null && !caption) contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) IconLine(icon, size, tint)
            if (caption || icon == null)
                Text(
                    label,
                    color = tint,
                    fontSize = if (caption) 12.sp else textSize,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
        }
    }
}

@Composable
internal fun Pad(diameter: Dp, send: (Command) -> Unit) {
    val c = colors
    Box(
        Modifier.size(diameter)
            .background(
                Brush.linearGradient(
                    listOf(
                        c.outline.copy(alpha = .48f),
                        c.surfaceVariant,
                        c.outline.copy(alpha = .15f),
                    )
                ),
                CircleShape,
            )
            .padding(1.dp)
            .background(
                Brush.verticalGradient(listOf(c.surfaceContainerHigh, c.surfaceVariant)),
                CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.width / 2f
            drawCircle(c.background.copy(alpha = .65f), r * .515f)
            drawCircle(c.outline.copy(alpha = .35f), r * .515f, style = Stroke(1.dp.toPx()))
            for (i in listOf(-1, 1)) for (j in listOf(-1, 1)) {
                val delta = Offset(i * .707f, j * .707f)
                drawLine(
                    c.outline.copy(alpha = .24f),
                    center + delta * (r * .56f),
                    center + delta * (r * .89f),
                    1.dp.toPx(),
                )
            }
        }
        listOf(
                Triple(Alignment.TopCenter, Key.UP, Glyph.UP),
                Triple(Alignment.BottomCenter, Key.DOWN, Glyph.DOWN),
                Triple(Alignment.CenterStart, Key.LEFT, Glyph.LEFT),
                Triple(Alignment.CenterEnd, Key.RIGHT, Glyph.RIGHT),
            )
            .forEach { (a, key, g) ->
                val vertical = key == Key.UP || key == Key.DOWN
                Action(
                    key.text(),
                    Modifier.align(a)
                        .size(
                            if (vertical) diameter * .59f else diameter * .25f,
                            if (vertical) diameter * .25f else diameter * .59f,
                        ),
                    g,
                    size = 30.dp,
                    background = Color.Transparent,
                    repeat = true,
                ) {
                    send(Command.Button(key))
                }
            }
        Action(
            Key.ENTER.text(),
            Modifier.size(diameter * .415f),
            textSize = 21.sp,
            background = c.primary,
            tint = c.onPrimary,
            hold = { send(Command.Button(Key.ENTER, true)) },
        ) {
            send(Command.Button(Key.ENTER))
        }
    }
}

@Composable
private fun Touchpad(diameter: Dp, sensitivity: Sensitivity, send: (Command) -> Unit) {
    val c = colors
    val haptic = LocalHapticFeedback.current
    val vibrate = LocalHaptics.current
    val sendNow by rememberUpdatedState(send)
    val touchpad = stringResource(R.string.ui_touchpad)
    fun hit(key: Key) {
        if (vibrate) haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
        sendNow(Command.Button(key))
    }
    Box(
        Modifier.fillMaxWidth()
            .height(diameter)
            .clip(RoundedCornerShape(42.dp))
            .background(c.surfaceVariant)
            .clickable(onClickLabel = stringResource(R.string.ui_select)) { hit(Key.ENTER) }
            .pointerInput(vibrate, sensitivity) {
                var d = Offset.Zero
                detectDragGestures(onDragStart = { d = Offset.Zero }) { change, delta ->
                    change.consume()
                    d += delta
                    if (d.getDistance() >= sensitivity.distance.dp.toPx()) {
                        hit(
                            if (abs(d.x) > abs(d.y)) {
                                if (d.x > 0) Key.RIGHT else Key.LEFT
                            } else if (d.y > 0) Key.DOWN else Key.UP
                        )
                        d = Offset.Zero
                    }
                }
            }
            .semantics { contentDescription = touchpad },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            for (x in -12..12) for (y in -10..10) drawCircle(
                c.outline.copy(alpha = .35f),
                1.dp.toPx(),
                center + Offset(x * 18.dp.toPx(), y * 18.dp.toPx()),
            )
        }
        Column(
            Modifier.background(c.surfaceVariant, CircleShape)
                .padding(horizontal = 22.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconLine(Glyph.TOUCH, 32.dp, c.primary)
            Text(stringResource(R.string.ui_swipe_or_tap), fontSize = 14.sp)
        }
    }
}

@Composable
internal fun Rocker(modifier: Modifier, volume: Boolean, hit: (Key) -> Unit) {
    val low = if (volume) Key.VOLDOWN else Key.CHDOWN
    val high = if (volume) Key.VOLUP else Key.CHUP
    Row(
        modifier.height(62.dp).background(colors.surfaceVariant, CircleShape),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Action(
            low.text(),
            Modifier.weight(1f).fillMaxHeight(),
            if (volume) Glyph.MINUS else Glyph.DOWN,
            background = Color.Transparent,
            repeat = true,
        ) {
            hit(low)
        }
        Text(
            stringResource(if (volume) R.string.ui_vol else R.string.ui_ch),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = colors.onSurfaceVariant,
        )
        Action(
            high.text(),
            Modifier.weight(1f).fillMaxHeight(),
            if (volume) Glyph.PLUS else Glyph.UP,
            background = Color.Transparent,
            repeat = true,
        ) {
            hit(high)
        }
    }
}

@Composable
fun Deck(s: State, remote: RemoteController, panel: (Panel) -> Unit, shows: (Boolean) -> Unit) {
    val c = colors
    val prefs = s.prefs
    fun key(k: Key) = remote.send(Command.Button(k))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val diameter = minOf(maxWidth - 20.dp, 308.dp, (maxHeight - 325.dp).coerceAtLeast(208.dp))
        val gap = ((maxHeight - diameter - 282.dp) / 4).coerceIn(10.dp, 48.dp)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Action(
                    prefs.shortcut.text(),
                    Modifier.weight(1f),
                    background = Color.Transparent,
                    tint = c.onSurfaceVariant,
                ) {
                    key(prefs.shortcut)
                }
                Action(
                    stringResource(if (prefs.touch) R.string.ui_dpad else R.string.ui_touchpad),
                    Modifier.weight(1.2f),
                    background = c.primary.copy(.10f),
                    tint = c.primary,
                ) {
                    remote.options(prefs.copy(touch = !prefs.touch))
                }
                Action(
                    Key.MENU.text(),
                    Modifier.weight(1f),
                    background = Color.Transparent,
                    tint = c.onSurfaceVariant,
                ) {
                    key(Key.MENU)
                }
            }
            if (prefs.touch) Touchpad(diameter, prefs.sensitivity, remote::send)
            else Pad(diameter, remote::send)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action(Key.RETURN.text(), Modifier.weight(1f).height(58.dp), Glyph.RETURN) { key(Key.RETURN) }
                Action(
                    Key.HOME.text(),
                    Modifier.weight(1f).height(58.dp),
                    Glyph.HOME,
                    background = c.secondaryContainer,
                    tint = c.onSecondaryContainer,
                ) {
                    key(Key.HOME)
                }
                Action(stringResource(R.string.ui_more), Modifier.weight(1f).height(58.dp), Glyph.MORE) { panel(Panel.MORE) }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Rocker(Modifier.weight(1f), true, ::key)
                Action(Key.MUTE.text(), Modifier.size(54.dp), Glyph.MUTE) { key(Key.MUTE) }
                Rocker(Modifier.weight(1f), false, ::key)
            }
            Row(
                Modifier.fillMaxWidth()
                    .background(c.surfaceContainerLow, RoundedCornerShape(30.dp))
                    .padding(5.dp)
            ) {
                listOf(Panel.KEYPAD, Panel.MEDIA, Panel.APPS, Panel.TEXT).forEach {
                    if (it == Panel.APPS) {
                        Action(stringResource(R.string.shows), Modifier.weight(1.08f).height(68.dp),
                            Glyph.MIC, true, c.primary, c.onPrimary, hold = { shows(false) },
                            shape = RoundedCornerShape(25.dp)) { shows(true) }
                    }
                    Action(
                        stringResource(it.res),
                        Modifier.weight(1f).height(68.dp),
                        Glyph.valueOf(it.name),
                        true,
                        Color.Transparent,
                        c.onSurfaceVariant,
                    ) {
                        panel(it)
                    }
                }
            }
        }
    }
}
