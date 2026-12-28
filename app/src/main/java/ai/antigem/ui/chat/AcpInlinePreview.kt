package ai.antigem.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

internal fun acpRaster(bytes:ByteArray, mime:String):ImageBitmap? {
    if (bytes.size>1048576 || mime !in setOf("image/png","image/jpeg","image/webp","image/gif")) return null
    val options=BitmapFactory.Options().apply { inJustDecodeBounds=true;inScaled=false }
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
    if(options.outWidth !in 1..8192||options.outHeight !in 1..8192||
        options.outWidth.toLong()*options.outHeight>16L*1024*1024||options.outMimeType!=mime) return null
    options.inJustDecodeBounds=false
    options.inSampleSize=1
    while(maxOf(options.outWidth,options.outHeight)/options.inSampleSize>960) options.inSampleSize*=2
    return BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)?.asImageBitmap()
}
