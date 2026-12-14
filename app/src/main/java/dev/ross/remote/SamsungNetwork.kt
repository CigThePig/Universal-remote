package dev.ross.remote

import java.net.*
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import okhttp3.*

interface Provider {
    fun scan(): Flow<Tv>

    suspend fun identify(ip: String): Tv?

    fun session(tv: Tv, token: String?, commands: Flow<Command>): Flow<Signal>

    suspend fun wake(mac: String): WakeReceipt

    suspend fun power(tv: Tv): ReportedPower = ReportedPower.Unknown

    suspend fun app(tv: Tv, id: String, method: Method, launch: Boolean): AppResult =
        AppResult(null, AppStatus.UNKNOWN)

    suspend fun audio(tv: Tv): AudioState = AudioState(null, null)
}

sealed interface Signal {
    data object Pairing : Signal

    class Connected(val pin: String, val token: String?) : Signal

    data class Received(val event: Event) : Signal

    data class Queued(val label: String) : Signal

    data class End(val reason: Failure) : Signal
}

enum class Failure {
    AUTH,
    PIN,
    OFFLINE,
    TIMEOUT,
    CLOSED,
    UNSUPPORTED,
}

// One instance per host and handshake attempt. Only a successful channel persists first trust.
internal class DeviceTrust(private val expected: String) : X509TrustManager {
    private val seen = AtomicReference(expected)
    val fingerprint
        get() = seen.get()

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException()
        val actual =
            java.util.Base64.getEncoder()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(leaf.encoded))
        seen.compareAndSet("", actual)
        if (actual != fingerprint) throw CertificateException("TV certificate changed")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException()
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    fun configure(builder: OkHttpClient.Builder, ip: String) {
        val tls = SSLContext.getInstance("TLS")
        tls.init(null, arrayOf(this), null)
        builder.sslSocketFactory(tls.socketFactory, this).hostnameVerifier { host, session ->
            host == ip &&
                fingerprint.isNotEmpty() &&
                runCatching {
                        checkServerTrusted(
                            arrayOf(session.peerCertificates.first() as X509Certificate),
                            null,
                        )
                    }
                    .isSuccess
        }
    }
}

internal fun ssdpReply(packet: String, source: String): String? {
    if (!localAddress(source) || !packet.startsWith("HTTP/1.1 200", true)) return null
    val lower = packet.lowercase()
    return source.takeIf {
        "samsung" in lower || "renderingcontrol" in lower || "mediarenderer" in lower
    }
}

private fun discover(): Set<String> {
    val ips = linkedSetOf<String>()
    DatagramSocket().use { sock ->
        val address = InetAddress.getByName("239.255.255.250")
        listOf(
                "urn:samsung.com:device:RemoteControlReceiver:1",
                "urn:samsung.com:service:MainTVAgent2:1",
                "urn:schemas-upnp-org:service:RenderingControl:1",
                "urn:schemas-upnp-org:device:MediaRenderer:1",
            )
            .forEach {
                val req =
                    "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: $it\r\n\r\n"
                        .toByteArray()
                sock.send(DatagramPacket(req, req.size, address, 1900))
            }
        val start = System.nanoTime()
        sock.soTimeout = 200
        while (System.nanoTime() - start < 2_100_000_000L && ips.size < 16) {
            val packet = DatagramPacket(ByteArray(4096), 4096)
            try {
                sock.receive(packet)
            } catch (_: SocketTimeoutException) {
                continue
            }
            ssdpReply(String(packet.data, 0, packet.length), packet.address.hostAddress ?: continue)
                ?.let(ips::add)
        }
    }
    return ips
}

class SamsungNetwork
internal constructor(
    private val plainPort: Int = 8001,
    private val tlsPort: Int = 8002,
    private val candidates: () -> Set<String> = ::discover,
    private val permitted: (String) -> Boolean = ::localAddress,
    private val pairMillis: Long = 45000,
    private val wakeRoute: (() -> WakeRoute)? = null,
) : Provider {
    private val base =
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .build()

    private val services = LocalServices(base, permitted, plainPort, tlsPort)

    override suspend fun app(tv: Tv, id: String, method: Method, launch: Boolean) =
        services.app(tv, id, method, launch)

    override suspend fun audio(tv: Tv) = services.audio(tv)

    override fun scan(): Flow<Tv> = channelFlow {
        val pool = Dispatchers.IO.limitedParallelism(4)
        val ips = withContext(Dispatchers.IO) { candidates() }
        ips.filter(permitted).take(16).forEach { ip ->
            launch(pool) { probe(ip)?.let { send(it) } }
        }
    }

    override suspend fun identify(ip: String) = withContext(Dispatchers.IO) { probe(ip) }

    private fun probe(ip: String): Tv? {
        require(permitted(ip))
        for (secure in listOf(false, true)) {
            val builder = base.newBuilder().callTimeout(2, TimeUnit.SECONDS)
            if (secure) DeviceTrust("").configure(builder, ip)
            val endpoint = if (secure) "https://$ip:$tlsPort" else "http://$ip:$plainPort"
            try {
                val request = Request.Builder().url("$endpoint/api/v2/").build()
                builder.build().newCall(request).execute().use { r ->
                    if (r.isSuccessful) {
                        val data = r.peekBody(128 * 1024).string()
                        Samsung.info(ip, data)?.let {
                            return it
                        }
                    }
                }
            } catch (_: Exception) {
                /* Try the other TV information endpoint. */
            }
        }
        return null
    }

    override fun session(tv: Tv, token: String?, commands: Flow<Command>): Flow<Signal> =
        callbackFlow {
                require(permitted(tv.ip) && (!tv.plain || tv.pin.isEmpty()))
                val tls = DeviceTrust(tv.pin)
                val builder = base.newBuilder().pingInterval(15, TimeUnit.SECONDS)
                if (!tv.plain) tls.configure(builder, tv.ip)
                val url =
                    HttpUrl.Builder()
                        .scheme(if (tv.plain) "http" else "https")
                        .host(tv.ip)
                        .port(if (tv.plain) plainPort else tlsPort)
                        .encodedPath(Samsung.path)
                        .addQueryParameter("name", Samsung.encoded("Universal Remote"))
                        .apply {
                            if (!tv.plain && tv.pin.isNotEmpty() && !token.isNullOrEmpty())
                                addQueryParameter("token", token)
                        }
                        .build()
                val request = Request.Builder().url(url).build()
                fun end(reason: Failure) {
                    trySend(Signal.End(reason))
                    close()
                }
                val timeout = launch {
                    delay(pairMillis)
                    end(Failure.TIMEOUT)
                }
                val writer = AtomicReference<Job?>()
                val held = AtomicReference<Command.Button?>()
                val ws =
                    builder
                        .build()
                        .newWebSocket(
                            request,
                            object : WebSocketListener() {
                                override fun onOpen(webSocket: WebSocket, response: Response) {
                                    trySend(Signal.Pairing)
                                }

                                override fun onMessage(webSocket: WebSocket, text: String) {
                                    val event =
                                        if (text.length > 2_000_000) Event.Invalid
                                        else Samsung.event(text)
                                    when {
                                        event is Event.Denied -> end(Failure.AUTH)
                                        event is Event.Error && writer.get() == null ->
                                            end(Failure.AUTH)
                                        event is Event.Ready && writer.get() == null -> {
                                            timeout.cancel()
                                            trySend(
                                                Signal.Connected(
                                                    tls.fingerprint,
                                                    event.token.takeUnless { tv.plain },
                                                )
                                            )
                                            val worker =
                                                launch(start = CoroutineStart.LAZY) {
                                                    commands.collect { cmd ->
                                                        val hold =
                                                            (cmd as? Command.Button)?.takeIf {
                                                                it.hold
                                                            }
                                                        if (!webSocket.send(Samsung.frame(cmd))) {
                                                            end(Failure.CLOSED)
                                                            return@collect
                                                        }
                                                        if (hold != null) {
                                                            held.set(hold)
                                                            delay(650)
                                                            if (
                                                                held.compareAndSet(hold, null) &&
                                                                    !webSocket.send(
                                                                        Samsung.frame(hold, true)
                                                                    )
                                                            ) {
                                                                end(Failure.CLOSED)
                                                                return@collect
                                                            }
                                                        }
                                                        if (cmd is Command.Type && cmd.finish) {
                                                            delay(180)
                                                            if (
                                                                !webSocket.send(
                                                                    Samsung.frame(Command.Finish)
                                                                )
                                                            ) {
                                                                end(Failure.CLOSED)
                                                                return@collect
                                                            }
                                                        }
                                                        val label =
                                                            when (cmd) {
                                                                is Command.Button -> cmd.key.label
                                                                is Command.Type ->
                                                                    if (cmd.finish)
                                                                        "Text + input end"
                                                                    else "Text only"
                                                                Command.Finish -> "Input end"
                                                                is Command.Launch -> "Launch"
                                                                Command.Apps -> "App list"
                                                            }
                                                        trySend(Signal.Queued(label))
                                                        delay(110)
                                                    }
                                                }
                                            writer.set(worker)
                                            worker.start()
                                        }
                                        event !is Event.Ready && event !is Event.Other ->
                                            trySend(Signal.Received(event))
                                    }
                                }

                                override fun onClosing(
                                    webSocket: WebSocket,
                                    code: Int,
                                    reason: String,
                                ) {
                                    end(if (code == 1008) Failure.AUTH else Failure.CLOSED)
                                }

                                override fun onFailure(
                                    webSocket: WebSocket,
                                    t: Throwable,
                                    response: Response?,
                                ) {
                                    end(
                                        when {
                                            response?.code == 401 || response?.code == 403 ->
                                                Failure.AUTH
                                            response?.code == 404 -> Failure.UNSUPPORTED
                                            tv.pin.isNotEmpty() &&
                                                (t is SSLHandshakeException ||
                                                    t is SSLPeerUnverifiedException) -> Failure.PIN
                                            else -> Failure.OFFLINE
                                        }
                                    )
                                }
                            },
                        )
                awaitClose {
                    timeout.cancel()
                    writer.getAndSet(null)?.cancel()
                    held.getAndSet(null)?.let { ws.send(Samsung.frame(it, true)) }
                    ws.close(1000, null)
                }
            }
            .flowOn(Dispatchers.IO)

    override suspend fun power(tv: Tv) = services.power(tv)

    override suspend fun wake(mac: String): WakeReceipt =
        withContext(Dispatchers.IO) {
            val packet = magicPacket(mac)
            val route = requireNotNull(wakeRoute).invoke()
            require(localAddress(route.ip))
            val targets = wakeTargets(route)
            var count = 0
            var directed = false
            DatagramSocket(null).use { socket ->
                socket.broadcast = true
                socket.bind(InetSocketAddress(InetAddress.getByName(route.ip), 0))
                route.bind(socket)
                repeat(3) { index ->
                    if (index > 0) delay(550)
                    for ((host, port) in targets) {
                        ensureActive()
                        try {
                            socket.send(
                                DatagramPacket(
                                    packet,
                                    packet.size,
                                    InetAddress.getByName(host),
                                    port,
                                )
                            )
                            count++
                            if (host != "255.255.255.255") directed = true
                        } catch (_: java.io.IOException) {
                            /* Some routers reject one broadcast form. */
                        }
                    }
                }
            }
            check(count > 0)
            WakeReceipt(count, directed)
        }
}
