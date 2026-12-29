package dev.j3pf.rp.ui.chat

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFRetain
import platform.CoreFoundation.CFStringRef
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSDictionary
import platform.Foundation.NSMutableData
import platform.Foundation.NSNumber
import platform.Foundation.appendBytes
import platform.Foundation.dataWithCapacity
import platform.ImageIO.CGImageSourceCopyPropertiesAtIndex
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.kCGImagePropertyPixelHeight
import platform.ImageIO.kCGImagePropertyPixelWidth
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceShouldCache
import platform.ImageIO.kCGImageSourceShouldCacheImmediately
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation
import kotlin.math.max
import kotlin.math.roundToInt

private const val MAX_DECODABLE_PIXELS = 40_000_000L

@OptIn(ExperimentalForeignApi::class)
internal actual fun decodeChatImageBitmap(
    bytes: ByteArray,
    maxDim: Int,
): ImageBitmap? =
    runCatching {
        if (bytes.isEmpty()) return null

        // 1. Inspect headers & downsample via ImageIO before rasterizing full pixels.
        val imageIoResult = decodeViaImageIo(bytes, maxDim)
        if (imageIoResult.rejected) return null
        val candidateBytes = imageIoResult.downsampledPngBytes ?: bytes

        // 2. Always verify decoded dimensions via Skia Codec header before rasterization.
        val data = Data.makeFromBytes(candidateBytes)
        try {
            val codec = Codec.makeFromData(data)
            try {
                val width = codec.width.toLong()
                val height = codec.height.toLong()
                if (width <= 0L || height <= 0L || width * height > MAX_DECODABLE_PIXELS) {
                    return null
                }
            } finally {
                codec.close()
            }
            val decoded = Image.makeFromEncoded(candidateBytes)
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
        } finally {
            data.close()
        }
    }.getOrNull()

private data class ImageIoPreprocessResult(
    val rejected: Boolean = false,
    val downsampledPngBytes: ByteArray? = null,
)

@OptIn(ExperimentalForeignApi::class)
private fun cfKeyToObj(key: CFStringRef?): Any? {
    val ref = key ?: return null
    return CFBridgingRelease(CFRetain(ref))
}

@OptIn(ExperimentalForeignApi::class)
private fun decodeViaImageIo(
    bytes: ByteArray,
    maxDim: Int,
): ImageIoPreprocessResult {
    val nsData = NSMutableData.dataWithCapacity(bytes.size.toULong()) ?: return ImageIoPreprocessResult()
    val count = bytes.size.toULong()
    bytes.usePinned { nsData.appendBytes(it.addressOf(0), count) }
    val cfData = CFBridgingRetain(nsData) ?: return ImageIoPreprocessResult()
    try {
        @Suppress("UNCHECKED_CAST")
        val source =
            CGImageSourceCreateWithData(cfData as CFDataRef, null)
                ?: return ImageIoPreprocessResult()
        try {
            val propsRef = CGImageSourceCopyPropertiesAtIndex(source, 0u, null)
            var width = 0L
            var height = 0L
            if (propsRef != null) {
                val props = CFBridgingRelease(propsRef) as? NSDictionary
                val wKey = cfKeyToObj(kCGImagePropertyPixelWidth)
                val hKey = cfKeyToObj(kCGImagePropertyPixelHeight)
                width = (wKey?.let { props?.objectForKey(it) } as? NSNumber)?.longLongValue ?: 0L
                height = (hKey?.let { props?.objectForKey(it) } as? NSNumber)?.longLongValue ?: 0L
            }
            if (width > 0L && height > 0L && width * height > MAX_DECODABLE_PIXELS) {
                return ImageIoPreprocessResult(rejected = true)
            }
            val longest = max(width, height)
            if (maxDim > 0 && longest > maxDim.toLong()) {
                val optionsMap: Map<Any?, Any?> =
                    buildMap {
                        cfKeyToObj(kCGImageSourceCreateThumbnailFromImageAlways)?.let { put(it, true) }
                        cfKeyToObj(kCGImageSourceCreateThumbnailWithTransform)?.let { put(it, true) }
                        cfKeyToObj(kCGImageSourceShouldCache)?.let { put(it, false) }
                        cfKeyToObj(kCGImageSourceShouldCacheImmediately)?.let { put(it, true) }
                        cfKeyToObj(kCGImageSourceThumbnailMaxPixelSize)?.let { put(it, maxDim) }
                    }
                val optionsRef = CFBridgingRetain(optionsMap)
                try {
                    @Suppress("UNCHECKED_CAST")
                    val thumb =
                        CGImageSourceCreateThumbnailAtIndex(
                            source,
                            0u,
                            optionsRef as CFDictionaryRef?,
                        )
                    if (thumb != null) {
                        try {
                            val uiImage = UIImage.imageWithCGImage(thumb)
                            val pngData: NSData? = UIImagePNGRepresentation(uiImage)
                            val pngLen = pngData?.length?.toInt() ?: 0
                            val pngPtr = pngData?.bytes
                            if (pngLen > 0 && pngPtr != null) {
                                return ImageIoPreprocessResult(downsampledPngBytes = pngPtr.readBytes(pngLen))
                            }
                        } finally {
                            CFRelease(thumb)
                        }
                    }
                } finally {
                    if (optionsRef != null) CFRelease(optionsRef)
                }
            }
            return ImageIoPreprocessResult()
        } finally {
            CFRelease(source)
        }
    } finally {
        CFRelease(cfData)
    }
}
