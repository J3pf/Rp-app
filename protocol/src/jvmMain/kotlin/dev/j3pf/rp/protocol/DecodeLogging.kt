@file:JvmName("DecodeLoggingJvmKt")

package dev.j3pf.rp.protocol

import kotlinx.serialization.json.JsonElement
import java.util.logging.Level
import java.util.logging.Logger

internal actual fun logDecodeFailure(
    item: JsonElement,
    error: Exception,
) {
    val summary = summarizeDecodeElement(item)
    val errType = error::class.simpleName ?: "Exception"
    Logger.getLogger("RpProtocol").log(Level.WARNING, "Failed to decode tolerant element ($summary): $errType")
}
