package dev.ross.remote

fun Tv.preferred(app: AppLink): Method {
    val secure = !plain && pin.isNotEmpty()
    val override = routes[app.id]
    if (override != null && (override != Method.SECURE || secure) &&
        (override != Method.DIAL || dialName(app.id) != null)) return override
    // Household observation for this model family, never a global protocol switch.
    if (secure && model.startsWith("UN55NU7100", ignoreCase = true)) return Method.SECURE
    return if (app.deep) Method.DEEP else Method.NATIVE
}

enum class PowerAction { WAIT, CHECK, WAKE, SCREEN, OFF, ASK, HELP }

fun powerChoice(s: State, fresh: ReportedPower? = null): PowerAction = when {
    s.wakeGuard || s.checkingPower || s.status in listOf(Status.STARTING, Status.WAKE, Status.PAIR) -> PowerAction.WAIT
    !s.saved || !s.permission || s.network == "Offline" ||
        s.status in listOf(Status.CHANGED, Status.AUTH, Status.UNSUPPORTED) -> PowerAction.HELP
    !s.live -> if (s.tv?.mac.isNullOrBlank()) PowerAction.HELP else PowerAction.WAKE
    fresh == ReportedPower.Standby || fresh == ReportedPower.Off -> PowerAction.SCREEN
    s.recentPowerOff -> PowerAction.SCREEN
    fresh == ReportedPower.On -> PowerAction.OFF
    fresh == null -> PowerAction.CHECK
    else -> PowerAction.ASK
}

fun Tv.quickEligible() = !plain && pin.isNotBlank() && localAddress(ip)
