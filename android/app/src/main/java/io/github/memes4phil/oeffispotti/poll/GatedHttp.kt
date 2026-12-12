package io.github.memes4phil.oeffispotti.poll

import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** One request. A [body] makes it a POST with exactly [contentType] as its Content-Type. */
data class HttpReq(val url: String, val body: String? = null, val contentType: String = "application/json")

sealed interface HttpRes {
    /** Any HTTP response, whatever its status. [bytes] is the decoded body size. */
    data class Answer(val code: Int, val body: String, val bytes: Int) : HttpRes

    /** No HTTP response. [kind] is an exception class name, never a message. */
    data class NoAnswer(val kind: String, val timeout: Boolean) : HttpRes
}

/** The network itself. Implementations never throw except for cancellation. */
fun interface HttpSend {
    suspend fun send(req: HttpReq): HttpRes
}

/** `OeffiSpotti/<versionName> (+https://github.com/Memes4Phil/oeffi-spotti)` */
fun userAgent(versionName: String): String = "OeffiSpotti/$versionName (+https://github.com/Memes4Phil/oeffi-spotti)"

/**
 * The only way to the network: a request names its gate key and runs inside that gate.
 * The OkHttp client is private to this file, so an ungated request cannot be written elsewhere.
 */
class GatedHttp internal constructor(private val gates: Map<String, Gate>, private val send: HttpSend) {

    fun gate(key: String): Gate = gates.getValue(key)

    /**
     * [request] is built after the gate has opened, so it can carry the current time.
     * [read] turns the answer into an outcome class; it must not keep source text in [Outcome.Refused.why].
     */
    suspend fun <T> call(
        key: String,
        maxWaitMs: Long,
        request: () -> HttpReq,
        read: (HttpRes) -> Outcome<T>,
    ): Gated<T> = gate(key).call(maxWaitMs) { read(send.send(request())) }

    companion object {
        /** Production wiring: one OkHttp client with a 10 s call timeout, no retries, no redirects. */
        fun okHttp(gates: Map<String, Gate>, userAgent: String): GatedHttp = GatedHttp(gates, OkHttpSend(userAgent))
    }
}

private class OkHttpSend(private val userAgent: String) : HttpSend {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .callTimeout(HTTP_TIMEOUT_S, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            // No connection reuse. Requests are 30 s and more apart, ÖBB closes an idle connection after
            // 5 s, and with retries off a request on a connection the server already closed is a failure.
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .addNetworkInterceptor(OneShot)
            .build()
    }

    override suspend fun send(req: HttpReq): HttpRes = suspendCancellableCoroutine { cont ->
        val call = try {
            client.newCall(build(req))
        } catch (e: Exception) {
            cont.resume(HttpRes.NoAnswer(e.javaClass.simpleName, timeout = false))
            return@suspendCancellableCoroutine
        }
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resume(noAnswer(e))
            }

            override fun onResponse(call: Call, response: Response) {
                // The body is read here, still inside the call timeout.
                val res = try {
                    response.use { read(it) }
                } catch (e: IOException) {
                    noAnswer(e)
                } catch (e: Exception) {
                    HttpRes.NoAnswer(e.javaClass.simpleName, timeout = false)
                }
                cont.resume(res)
            }
        })
    }

    private fun build(req: HttpReq): Request {
        val b = Request.Builder()
            .url(req.url)
            .header("User-Agent", userAgent)
            .header("Accept", "*/*")
            .tag(Shots::class.java, Shots())
        // From bytes, so that OkHttp does not append a charset to the Content-Type.
        if (req.body != null) b.post(req.body.toByteArray(Charsets.UTF_8).toRequestBody(req.contentType.toMediaType()))
        return b.build()
    }

    private fun read(response: Response): HttpRes {
        val body = response.body
        val source = body.source()
        source.request(MAX_BODY_BYTES + 1)
        val bytes = source.buffer.readByteArray(minOf(source.buffer.size, MAX_BODY_BYTES))
        val charset = body.contentType()?.charset() ?: Charsets.UTF_8
        return HttpRes.Answer(response.code, String(bytes, charset), bytes.size)
    }

    private fun noAnswer(e: IOException) = HttpRes.NoAnswer(e.javaClass.simpleName, timeout = e is InterruptedIOException)

    private class Shots {
        val sent = AtomicInteger()
    }

    /**
     * One call, one request on the wire. OkHttp repeats a request by itself after a 503 with
     * "Retry-After: 0", even with retries off: that header is removed so the 503 is reported as it is.
     * Any other second request of the same call is refused here.
     */
    private object OneShot : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val shots = chain.request().tag(Shots::class.java)
            if (shots != null && shots.sent.incrementAndGet() > 1) throw IOException("second request blocked")
            val response = chain.proceed(chain.request())
            if (response.code != 503 || response.header("Retry-After") == null) return response
            return response.newBuilder().removeHeader("Retry-After").build()
        }
    }

    private companion object {
        const val HTTP_TIMEOUT_S = 10L
        const val MAX_BODY_BYTES = 4L * 1024 * 1024
    }
}
