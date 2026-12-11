package dev.j3pf.rp.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.max

internal actual fun decodeChatImageBitmap(
    bytes: ByteArray,
    maxDim: Int,
): ImageBitmap? =
    runCatching {
        val opts = BitmapFactory.Options()
        if (maxDim > 0) {
            opts.inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            val longest = max(opts.outWidth, opts.outHeight)
            var sample = 1
            while (longest > 0 && longest / (sample * 2) >= maxDim) {
                sample *= 2
            }
            opts.inJustDecodeBounds = false
            opts.inSampleSize = sample
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
    }.getOrNull()
