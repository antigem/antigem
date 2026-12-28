package ai.antigem.ui.chat

import ai.antigem.desktop.render.DesktopImageDecoder
import ai.antigem.desktop.render.DesktopImageResult
import androidx.compose.ui.graphics.ImageBitmap

internal fun acpRaster(bytes:ByteArray,mime:String):ImageBitmap? {
    if(bytes.size>1048576||mime !in setOf("image/png","image/jpeg","image/webp","image/gif"))return null
    // No SVG, file loader, fetch or remote fallback on this surface.
    if (bytes.isEmpty()||bytes[0].toInt().and(255) !in setOf(0x89,0xff,0x52,0x47)) return null
    return (DesktopImageDecoder.decodeBytes(bytes,mime,960,960) as? DesktopImageResult.Ready)?.bitmap
}
