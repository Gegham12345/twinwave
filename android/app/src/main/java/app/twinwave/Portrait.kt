package app.twinwave

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.util.Base64

// Decode with a bounded target, apply EXIF orientation, then remove all original metadata.
fun cropPortrait(resolver: ContentResolver,uri: Uri): String {
    val image=ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver,uri)) { decoder,info,_ ->
        val w=info.size.width
        val h=info.size.height
        require(w>0 && h>0 && maxOf(w,h)<=8L*minOf(w,h)) { "Choose a portrait or square image." }
        val scale=minOf(1.0,384.0/minOf(w,h))
        decoder.setTargetSize((w*scale).toInt().coerceAtLeast(1),(h*scale).toInt().coerceAtLeast(1))
        decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
    }
    val side=minOf(image.width,image.height)
    val crop=Bitmap.createBitmap(image,(image.width-side)/2,(image.height-side)/2,side,side)
    try {
        for(q in listOf(87,76,60,42,28)) {
            val out=ByteArrayOutputStream()
            if(crop.compress(Bitmap.CompressFormat.JPEG,q,out) && out.size() in 4..49152)
                return Base64.getEncoder().encodeToString(out.toByteArray())
        }
        error("Try a different photo.")
    } finally {
        if(crop!==image)crop.recycle()
        image.recycle()
    }
}
