package dev.ross.remote

import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

private data class Reply(val status: Int?, val body: String, val sent: Boolean)

// One deliberate write per tap. Only status reads follow. None of these calls use a TV token.
internal class LocalServices(
    private val base: OkHttpClient,
    private val permitted: (String) -> Boolean,
    private val httpPort: Int,
    private val tlsPort: Int,
    private val dialPort: Int = 8080,
    private val audioPort: Int = 9197,
) {
    private suspend fun exchange(tv: Tv, endpoint: HttpUrl, request: Request.Builder): Reply =
        suspendCancellableCoroutine { result ->
            require(permitted(tv.ip) && endpoint.host == tv.ip)
            val sent = AtomicBoolean()
            val client =
                base
                    .newBuilder()
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .retryOnConnectionFailure(false)
                    .callTimeout(3200, TimeUnit.MILLISECONDS)
                    .eventListener(
                        object : EventListener() {
                            override fun requestBodyEnd(call: Call, byteCount: Long) {
                                sent.set(true)
                            }
                        }
                    )
            if (endpoint.isHttps) {
                require(!tv.plain && tv.pin.isNotEmpty())
                DeviceTrust(tv.pin).configure(client, tv.ip)
            }
            // A legacy DIAL server can close an HTTP/1.0 probe without announcing it.
            // Give each probe and the single launch a fresh socket, never a replay.
            if (!endpoint.isHttps && endpoint.port == dialPort && endpoint.encodedPath.startsWith("/ws/"))
                request.header("Connection", "close")
            val call = client.build().newCall(request.url(endpoint).build())
            result.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        result.resume(Reply(null, "", sent.get()))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val reply =
                            response.use {
                                val body =
                                    runCatching { it.peekBody(32769).string() }.getOrDefault("")
                                Reply(
                                    it.code,
                                    body.takeIf { b -> b.length <= 32768 }.orEmpty(),
                                    sent.get(),
                                )
                            }
                        result.resume(reply)
                    }
                }
            )
        }

    private fun url(tv: Tv, port: Int, secure: Boolean = false) =
        HttpUrl.Builder().scheme(if (secure) "https" else "http").host(tv.ip).port(port)

    suspend fun power(tv: Tv): ReportedPower {
        if (!tv.quickEligible()) return ReportedPower.Unknown
        val url = url(tv, tlsPort, true).addPathSegments("api/v2/").build()
        val response = exchange(tv, url, Request.Builder())
        return if (response.status == 200)
            Samsung.info(tv.ip, response.body)?.takeIf { it.id == tv.id }?.reported ?: ReportedPower.Unknown
        else ReportedPower.Unknown
    }

    suspend fun app(tv: Tv, id: String, method: Method, launch: Boolean): AppResult {
        require(validAppId(id))
        val endpoint =
            when (method) {
                Method.SECURE ->
                    url(tv, tlsPort, true).addPathSegments("api/v2/applications").addPathSegment(id)
                Method.LOCAL ->
                    url(tv, httpPort).addPathSegments("api/v2/applications").addPathSegment(id)
                Method.DIAL ->
                    url(tv, dialPort)
                        .addPathSegments("ws/app")
                        .addPathSegment(requireNotNull(dialName(id)))
                else -> error("WebSocket launch requested on REST")
            }.build()
        return submit(tv, id, method, launch, endpoint, "")
    }

    // Check only the two known paths on the paired host. Never follow a TV-provided URL.
    // Some sets implement POST but not GET. A tap can cause at most one launch.
    suspend fun title(tv: Tv, request: NetflixRequest): AppResult {
        require(request.route != TitleRoute.PAIRED)
        val id = catalog.first().id
        val paths = listOf("ws/apps/Netflix", "ws/app/Netflix").map {
            url(tv, dialPort).addPathSegments(it).build()
        }
        val preferred = if (request.route == TitleRoute.CLASSIC) paths.reversed() else paths
        var fallback: HttpUrl? = null
        for (endpoint in preferred) {
            val result = exchange(tv, endpoint, Request.Builder())
            currentCoroutineContext().ensureActive()
            if (result.status == 401 || result.status == 403) return AppResult(result.status, AppStatus.DENIED)
            if (result.status == 200 && parseStatus(id, Method.DIAL, result.body) != AppStatus.UNKNOWN)
                return submit(tv, id, Method.DIAL, true, endpoint, request.payload)
            if (result.status == 405 && fallback == null) fallback = endpoint
            if (result.status == null) return AppResult(null, AppStatus.UNKNOWN)
        }
        return if (fallback != null) submit(tv, id, Method.DIAL, true, fallback, request.payload)
        else AppResult(null, AppStatus.UNSUPPORTED)
    }

    private suspend fun submit(
        tv: Tv, id: String, method: Method, launch: Boolean, endpoint: HttpUrl, payload: String
    ): AppResult {
        currentCoroutineContext().ensureActive()
        fun outcome(code: Int?) =
            when (code) {
                401,
                403 -> AppStatus.DENIED
                404 -> AppStatus.MISSING
                405,
                501 -> AppStatus.UNSUPPORTED
                else -> AppStatus.UNKNOWN
            }
        var post: Reply? = null
        if (launch) {
            val type =
                if (method == Method.DIAL) "text/plain; charset=utf-8".toMediaType() else null
            val body = payload.toRequestBody(type)
            // Prevent automatic replay on a 503 with Retry-After: 0.
            val once =
                object : RequestBody() {
                    override fun contentType() = body.contentType()

                    override fun contentLength() = body.contentLength()

                    override fun writeTo(sink: okio.BufferedSink) = body.writeTo(sink)

                    override fun isOneShot() = true
                }
            post = exchange(tv, endpoint, Request.Builder().post(once))
            if (post.status == null || post.status !in 200..299)
                return AppResult(post.status, outcome(post.status), post.sent)
            delay(1300)
        }
        currentCoroutineContext().ensureActive()
        val state = exchange(tv, endpoint, Request.Builder())
        val status =
            when {
                state.status != null && state.status in 200..299 ->
                    parseStatus(id, method, state.body)
                post != null -> AppStatus.UNKNOWN
                else -> outcome(state.status)
            }
        return AppResult(post?.status ?: state.status, status, post?.sent == true)
    }

    // Read-only RenderingControl on Samsung's local TV service. No device-supplied URLs.
    suspend fun audio(tv: Tv): AudioState {
        val endpoint = url(tv, audioPort).addPathSegments("upnp/control/RenderingControl1").build()
        suspend fun read(field: String): Int? {
            val ns = "urn:schemas-upnp-org:service:RenderingControl:1"
            val xml =
                """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:Get$field xmlns:u="$ns"><InstanceID>0</InstanceID><Channel>Master</Channel></u:Get$field></s:Body></s:Envelope>"""
            val request =
                Request.Builder()
                    .header("SOAPACTION", "\"$ns#Get$field\"")
                    .post(xml.toRequestBody("text/xml; charset=utf-8".toMediaType()))
            val response = exchange(tv, endpoint, request)
            if (response.status != 200) return null
            return Regex("<Current$field>\\s*([0-9]{1,3})\\s*</Current$field>")
                .find(response.body)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
        }
        return AudioState(
            read("Volume")?.takeIf { it in 0..100 },
            when (read("Mute")) {
                1 -> true
                0 -> false
                else -> null
            },
        )
    }
}
