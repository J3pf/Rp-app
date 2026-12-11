package dev.j3pf.rp.ui.chat

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import kotlin.math.max
import kotlin.math.roundToInt

internal actual fun decodeChatImageBitmap(
    bytes: ByteArray,
    maxDim: Int,
): ImageBitmap? =
    runCatching {
        val decoded = Image.makeFromEncoded(bytes)
        try {
            val longest = max(decoded.width, decoded.height)
            if (maxDim <= 0 || longest <= maxDim || decoded.width <= 0 || decoded.height <= 0) {
                decoded.toComposeImageBitmap()
            } else {
                val scale = maxDim.toFloat() / longest.toFloat()
                val targetW = (decoded.width * scale).roundToInt().coerceAtLeast(1)
                val targetH = (decoded.height * scale).roundToInt().coerceAtLeast(1)
                val surface = Surface.makeRasterN32Premul(targetW, targetH)
                try {
                    surface.canvas.drawImageRect(decoded, Rect.makeWH(targetW.toFloat(), targetH.toFloat()))
                    val scaled = surface.makeImageSnapshot()
                    try {
                        scaled.toComposeImageBitmap()
                    } finally {
                        scaled.close()
                    }
                } finally {
                    surface.close()
                }
            }
        } finally {
            decoded.close()
        }
    }.getOrNull()
