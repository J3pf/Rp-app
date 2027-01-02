package dev.j3pf.rp.client.http

import dev.j3pf.rp.client.ws.RelayLock
import dev.j3pf.rp.data.net.ApiResult
import kotlinx.cinterop.*
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.*
import platform.darwin.*
import kotlin.coroutines.resume

/** HTTP adapter backed by reused ephemeral Foundation URLSessions with hard resource timeouts and body size caps. */
class UrlSessionRelayTransport : RelayHttpTransport {
    private val lifecycleLock = RelayLock()
    private var closed = false
    private val delegate = SharedHttpDelegate()
    private val defaultSession: NSURLSession =
        createEphemeralSession(
            requestTimeout = DEFAULT_TIMEOUT_SECONDS,
            resourceTimeout = RESOURCE_TIMEOUT_SECONDS,
        )
    private val quickSession: NSURLSession =
        createEphemeralSession(
            requestTimeout = QUICK_TIMEOUT_SECONDS,
            resourceTimeout = QUICK_TIMEOUT_SECONDS,
        )

    private fun createEphemeralSession(
        requestTimeout: Double,
        resourceTimeout: Double,
    ): NSURLSession =
        NSURLSession.sessionWithConfiguration(
            NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
                URLCache = null
                HTTPCookieStorage = null
                HTTPShouldSetCookies = false
                URLCredentialStorage = null
                timeoutIntervalForRequest = requestTimeout
                timeoutIntervalForResource = resourceTimeout
            },
            delegate,
            null,
        )

    fun close() {
        val alreadyClosed =
            lifecycleLock.withLock {
                if (closed) {
                    true
                } else {
                    closed = true
                    false
                }
            }
        if (alreadyClosed) return
        defaultSession.finishTasksAndInvalidate()
        quickSession.finishTasksAndInvalidate()
    }

    override suspend fun execute(request: RelayHttpRequest): ApiResult<RelayHttpResponse> =
        when (val binary = executeBinary(request, MAX_RESPONSE_BYTES.toLong())) {
            is ApiResult.Ok -> ApiResult.Ok(RelayHttpResponse(binary.value.code, binary.value.bytes.decodeToString()))
            is ApiResult.Http -> binary
            is ApiResult.Network -> binary
        }

    override suspend fun executeBinary(
        request: RelayHttpRequest,
        maxBytes: Long,
    ): ApiResult<RelayHttpBinaryResponse> {
        if (lifecycleLock.withLock { closed }) {
            return ApiResult.Network(IllegalStateException("UrlSessionRelayTransport is closed"))
        }
        val url = NSURL.URLWithString(request.url)
            ?: return ApiResult.Network(IllegalArgumentException("Invalid relay URL"))
        val scheme = url.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return ApiResult.Network(IllegalArgumentException("Unsupported relay URL scheme"))
        }
        val timeout = if (request.timeout == RelayHttpTimeout.QUICK) QUICK_TIMEOUT_SECONDS else DEFAULT_TIMEOUT_SECONDS
        val nativeRequest = NSMutableURLRequest(url, NSURLRequestReloadIgnoringLocalCacheData, timeout)
        nativeRequest.setHTTPMethod(request.method)
        if (request.authorization != null) {
            nativeRequest.setValue(request.authorization, AUTHORIZATION_HEADER)
        }
        if (request.body != null) {
            nativeRequest.setValue(JSON_CONTENT_TYPE, CONTENT_TYPE_HEADER)
            val body = request.body
            nativeRequest.HTTPBody = body.toNSData()
        }

        return suspendCancellableCoroutine { continuation ->
            val task =
                lifecycleLock.withLock {
                    if (closed) {
                        null
                    } else {
                        val targetSession =
                            if (request.timeout == RelayHttpTimeout.QUICK) quickSession else defaultSession
                        targetSession.dataTaskWithRequest(nativeRequest)
                    }
                }
            if (task == null) {
                continuation.resume(ApiResult.Network(IllegalStateException("UrlSessionRelayTransport is closed")))
                return@suspendCancellableCoroutine
            }
            delegate.register(task, maxBytes, continuation)
            continuation.invokeOnCancellation {
                delegate.remove(task)
                task.cancel()
            }
            task.resume()
        }
    }

    private class TaskState(
        val maxBytes: Long,
        val continuation: CancellableContinuation<ApiResult<RelayHttpBinaryResponse>>,
    ) {
        val responseChunks = mutableListOf<ByteArray>()
        var totalBytes: Long = 0L
        var exceededLimit: Boolean = false
    }

    private class SharedHttpDelegate : NSObject(), NSURLSessionDataDelegateProtocol {
        private val lock = RelayLock()
        private val tasks = mutableMapOf<NSURLSessionTask, TaskState>()

        fun register(
            task: NSURLSessionTask,
            maxBytes: Long,
            continuation: CancellableContinuation<ApiResult<RelayHttpBinaryResponse>>,
        ) {
            lock.withLock {
                tasks[task] = TaskState(maxBytes, continuation)
            }
        }

        fun remove(task: NSURLSessionTask): TaskState? =
            lock.withLock {
                tasks.remove(task)
            }

        override fun URLSession(
            session: NSURLSession,
            task: NSURLSessionTask,
            willPerformHTTPRedirection: NSHTTPURLResponse,
            newRequest: NSURLRequest,
            completionHandler: (NSURLRequest?) -> Unit,
        ) {
            // Reject all HTTP redirects, matching Android OkHttp followRedirects(false).
            completionHandler(null)
        }

        override fun URLSession(
            session: NSURLSession,
            dataTask: NSURLSessionDataTask,
            didReceiveResponse: NSURLResponse,
            completionHandler: (NSURLSessionResponseDisposition) -> Unit,
        ) {
            val expected = didReceiveResponse.expectedContentLength
            val exceeded =
                if (expected >= 0L) {
                    lock.withLock {
                        val state = tasks[dataTask] ?: return@withLock false
                        if (expected > state.maxBytes) {
                            state.exceededLimit = true
                            state.responseChunks.clear()
                            true
                        } else {
                            false
                        }
                    }
                } else {
                    false
                }
            if (exceeded) {
                completionHandler(NSURLSessionResponseCancel)
            } else {
                completionHandler(NSURLSessionResponseAllow)
            }
        }

        override fun URLSession(
            session: NSURLSession,
            dataTask: NSURLSessionDataTask,
            didReceiveData: NSData,
        ) {
            val chunk = didReceiveData.toByteArray()
            var cancelForSize = false
            lock.withLock {
                val state = tasks[dataTask] ?: return@withLock
                if (state.exceededLimit) return@withLock
                val nextSize = state.totalBytes + chunk.size.toLong()
                if (nextSize > state.maxBytes) {
                    state.exceededLimit = true
                    state.responseChunks.clear()
                    cancelForSize = true
                } else {
                    state.responseChunks += chunk
                    state.totalBytes = nextSize
                }
            }
            if (cancelForSize) {
                dataTask.cancel()
            }
        }

        override fun URLSession(
            session: NSURLSession,
            task: NSURLSessionTask,
            didCompleteWithError: NSError?,
        ) {
            val state = remove(task) ?: return
            val result =
                when {
                    state.exceededLimit -> {
                        ApiResult.Http(413, "Response body exceeded ${state.maxBytes} bytes limit")
                    }
                    didCompleteWithError != null -> {
                        ApiResult.Network(IllegalStateException(didCompleteWithError.localizedDescription))
                    }
                    task.response !is NSHTTPURLResponse -> {
                        ApiResult.Network(IllegalStateException("URLSession returned no HTTP response"))
                    }
                    else -> {
                        val response = task.response as NSHTTPURLResponse
                        val contentType = response.valueForHTTPHeaderField(CONTENT_TYPE_HEADER)
                        ApiResult.Ok(
                            RelayHttpBinaryResponse(
                                code = response.statusCode.toInt(),
                                bytes = state.responseChunks.combineBytes(),
                                contentType = contentType,
                            ),
                        )
                    }
                }
            if (state.continuation.isActive) {
                state.continuation.resume(result)
            }
        }
    }

    private companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 60.0
        const val RESOURCE_TIMEOUT_SECONDS = 60.0
        const val QUICK_TIMEOUT_SECONDS = 8.0
        const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024
        const val AUTHORIZATION_HEADER = "Authorization"
        const val CONTENT_TYPE_HEADER = "Content-Type"
        const val JSON_CONTENT_TYPE = "application/json; charset=utf-8"
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun String.toNSData(): NSData {
    val encoded = encodeToByteArray()
    if (encoded.isEmpty()) return NSData.data()
    val size = encoded.size.toULong()
    return encoded.usePinned { pinned -> NSData.dataWithBytes(pinned.addressOf(0), size) } ?: NSData.data()
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val byteCount = length.toInt()
    if (byteCount == 0) return ByteArray(0)
    val pointer = bytes ?: return ByteArray(0)
    return pointer.readBytes(byteCount)
}

private fun List<ByteArray>.combineBytes(): ByteArray {
    val combined = ByteArray(sumOf(ByteArray::size))
    var offset = 0
    forEach { chunk ->
        chunk.copyInto(combined, destinationOffset = offset)
        offset += chunk.size
    }
    return combined
}
