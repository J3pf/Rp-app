package dev.j3pf.rp.protocol

import kotlinx.serialization.json.JsonElement
import platform.Foundation.NSLog

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
internal actual fun logDecodeFailure(
    item: JsonElement,
    error: Exception,
) {
    val summary = summarizeDecodeElement(item)
    val errType = error::class.simpleName ?: "Exception"
    NSLog("%@", "Failed to decode tolerant element ($summary): $errType")
}
