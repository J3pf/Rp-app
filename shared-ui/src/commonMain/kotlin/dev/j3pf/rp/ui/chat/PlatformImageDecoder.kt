package dev.j3pf.rp.ui.chat

import androidx.compose.ui.graphics.ImageBitmap

internal expect fun decodeChatImageBitmap(
    bytes: ByteArray,
    maxDim: Int = 0,
): ImageBitmap?
