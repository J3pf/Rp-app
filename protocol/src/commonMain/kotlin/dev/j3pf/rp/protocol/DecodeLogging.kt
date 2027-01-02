package dev.j3pf.rp.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal fun summarizeDecodeElement(item: JsonElement): String =
    when (item) {
        is JsonObject -> {
            val keys = item.keys.take(12).joinToString(",")
            val suffix = if (item.size > 12) ",..." else ""
            "object(size=${item.size},keys=[$keys$suffix])"
        }
        is JsonArray -> "array(size=${item.size})"
        JsonNull -> "null"
        is JsonPrimitive -> if (item.isString) "string(len=${item.content.length})" else "primitive"
    }

internal expect fun logDecodeFailure(
    item: JsonElement,
    error: Exception,
)
