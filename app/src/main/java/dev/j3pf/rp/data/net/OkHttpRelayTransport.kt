package dev.j3pf.rp.data.net

import dev.j3pf.rp.client.http.RelayHttpBinaryResponse
import dev.j3pf.rp.client.http.RelayHttpRequest
import dev.j3pf.rp.client.http.RelayHttpResponse
import dev.j3pf.rp.client.http.RelayHttpTimeout
import dev.j3pf.rp.client.http.RelayHttpTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Native JSON transport; the existing cancellable Call.await bridge remains the I/O boundary. */
class OkHttpRelayTransport(
    private val client: OkHttpClient,
) : RelayHttpTransport {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    /** Cliente con timeout corto para las acciones de notificación (6 s, bajo el límite ANR de 10 s). */
    private val quick: OkHttpClient by lazy {
        client.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()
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
        val http = if (request.timeout == RelayHttpTimeout.QUICK) quick else client
        return withContext(Dispatchers.IO) {
            try {
                http.newCall(native).await().use { response ->
                    ApiResult.Ok(RelayHttpResponse(response.code, response.body.string()))
                }
            } catch (e: IOException) {
                ApiResult.Network(e)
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
        val http = if (request.timeout == RelayHttpTimeout.QUICK) quick else client
        return withContext(Dispatchers.IO) {
            try {
                http.newCall(native).await().use { response ->
                    val declared = response.body.contentLength()
                    if (declared > maxBytes) {
                        return@withContext ApiResult.Http(413, "Archivo demasiado grande")
                    }
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0L
                    response.body.byteStream().use { input ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buf)
                            if (read < 0) break
                            total += read
                            if (total > maxBytes) {
                                return@withContext ApiResult.Http(413, "Archivo demasiado grande")
                            }
                            out.write(buf, 0, read)
                        }
                    }
                    ApiResult.Ok(
                        RelayHttpBinaryResponse(
                            code = response.code,
                            bytes = out.toByteArray(),
                            contentType = response.header("Content-Type"),
                        ),
                    )
                }
            } catch (e: IOException) {
                ApiResult.Network(e)
            }
        }
    }
}
