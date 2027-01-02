package dev.j3pf.rp.data.net

import dev.j3pf.rp.client.http.RelayHttpBinaryResponse
import dev.j3pf.rp.client.http.RelayHttpRequest
import dev.j3pf.rp.client.http.RelayHttpResponse
import dev.j3pf.rp.client.http.RelayHttpTimeout
import dev.j3pf.rp.client.http.RelayHttpTransport
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

internal const val MAX_TEXT_RESPONSE_BYTES = 16L * 1024L * 1024L
internal const val RESPONSE_TOO_LARGE_MESSAGE = "Respuesta demasiado grande"

/**
 * Cancels [call] immediately when the enclosing coroutine enters `Cancelling`, including while a
 * blocking `Dispatchers.IO` body read (`input.read`) is still in progress after response headers arrive.
 */
internal suspend inline fun <T> withCancellableCall(
    call: Call,
    crossinline block: suspend () -> T,
): T =
    coroutineScope {
        val completed = AtomicBoolean(false)
        val cancelWatcher =
            launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    if (!completed.get()) {
                        runCatching { call.cancel() }
                    }
                }
            }
        try {
            block().also { completed.set(true) }
        } finally {
            completed.set(true)
            cancelWatcher.cancel()
        }
    }

internal suspend fun Response.readBoundedUtf8(maxBytes: Long = MAX_TEXT_RESPONSE_BYTES): String? {
    val declared = body.contentLength()
    if (declared > maxBytes) return null
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0L
    body.byteStream().use { input ->
        while (true) {
            coroutineContext.ensureActive()
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
    }
    val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
    return out.toByteArray().toString(charset)
}

/** Native JSON transport; the existing cancellable Call.await bridge remains the I/O boundary. */
class OkHttpRelayTransport internal constructor(
    private val client: OkHttpClient,
    private val maxTextResponseBytes: Long = MAX_TEXT_RESPONSE_BYTES,
) : RelayHttpTransport {
    constructor(client: OkHttpClient) : this(client, MAX_TEXT_RESPONSE_BYTES)

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val safeClient: OkHttpClient =
        if (client.followRedirects || client.followSslRedirects) {
            client
                .newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        } else {
            client
        }

    /** Cliente con timeout corto para las acciones de notificación (6 s, bajo el límite ANR de 10 s). */
    private val quick: OkHttpClient by lazy {
        safeClient.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()
    }

    override suspend fun execute(request: RelayHttpRequest): ApiResult<RelayHttpResponse> {
        val native =
            runCatching {
                Request
                    .Builder()
                    .url(request.url)
                    .apply { request.authorization?.let { header("Authorization", it) } }
                    .method(request.method, request.body?.toRequestBody(jsonType))
                    .build()
            }.getOrElse { return ApiResult.Network(it) }
        val http = if (request.timeout == RelayHttpTimeout.QUICK) quick else safeClient
        return withContext(Dispatchers.IO) {
            val call = http.newCall(native)
            withCancellableCall(call) {
                try {
                    call.await().use { response ->
                        val text = response.readBoundedUtf8(maxTextResponseBytes)
                        if (text == null) {
                            ApiResult.Http(413, RESPONSE_TOO_LARGE_MESSAGE)
                        } else {
                            ApiResult.Ok(RelayHttpResponse(response.code, text))
                        }
                    }
                } catch (e: IOException) {
                    coroutineContext.ensureActive()
                    ApiResult.Network(e)
                }
            }
        }
    }

    override suspend fun executeBinary(
        request: RelayHttpRequest,
        maxBytes: Long,
    ): ApiResult<RelayHttpBinaryResponse> {
        val native =
            runCatching {
                Request
                    .Builder()
                    .url(request.url)
                    .apply { request.authorization?.let { header("Authorization", it) } }
                    .method(request.method, request.body?.toRequestBody(jsonType))
                    .build()
            }.getOrElse { return ApiResult.Network(it) }
        val http = if (request.timeout == RelayHttpTimeout.QUICK) quick else safeClient
        return withContext(Dispatchers.IO) {
            val call = http.newCall(native)
            withCancellableCall(call) {
                try {
                    call.await().use { response ->
                        val declared = response.body.contentLength()
                        if (declared > maxBytes) {
                            ApiResult.Http(413, "Archivo demasiado grande")
                        } else {
                            val out = ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            var total = 0L
                            var tooLarge = false
                            response.body.byteStream().use { input ->
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val read = input.read(buf)
                                    if (read < 0) break
                                    total += read
                                    if (total > maxBytes) {
                                        tooLarge = true
                                        break
                                    }
                                    out.write(buf, 0, read)
                                }
                            }
                            if (tooLarge) {
                                ApiResult.Http(413, "Archivo demasiado grande")
                            } else {
                                ApiResult.Ok(
                                    RelayHttpBinaryResponse(
                                        code = response.code,
                                        bytes = out.toByteArray(),
                                        contentType = response.header("Content-Type"),
                                    ),
                                )
                            }
                        }
                    }
                } catch (e: IOException) {
                    coroutineContext.ensureActive()
                    ApiResult.Network(e)
                }
            }
        }
    }
}
