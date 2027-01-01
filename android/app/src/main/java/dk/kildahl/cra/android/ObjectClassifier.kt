package dk.kildahl.cra.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

internal object ObjectClassifier {
    private const val size = 224
    const val previewSize = size * 2

    fun readPhoto(context: Context, uri: Uri): Bitmap {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = maxOf(info.size.width, info.size.height)
                decoder.setTargetSampleSize((longest / previewSize).coerceAtLeast(1))
            }
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) }
        val longest = maxOf(options.outWidth, options.outHeight)
        options.inSampleSize = 1
        while (longest / options.inSampleSize > previewSize * 2) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        val photo = resolver.openInputStream(uri).use { requireNotNull(BitmapFactory.decodeStream(it, null, options)) }
        val exif = resolver.openInputStream(uri)?.use { ExifInterface(it) } ?: return photo
        if (!exif.isFlipped && exif.rotationDegrees == 0) return photo
        val matrix = Matrix().apply {
            if (exif.isFlipped) setScale(-1f, 1f)
            postRotate(exif.rotationDegrees.toFloat())
        }
        return Bitmap.createBitmap(photo, 0, 0, photo.width, photo.height, matrix, true)
    }

    fun classify(context: Context, photo: Bitmap): Pair<Bitmap, List<String>> {
        val side = minOf(photo.width, photo.height)
        val square = Bitmap.createBitmap(photo, (photo.width - side) / 2, (photo.height - side) / 2, side, side)
        val crop = Bitmap.createScaledBitmap(square, previewSize, previewSize, true)
        val image = Bitmap.createScaledBitmap(crop, size, size, true)
        val pixels = IntArray(size * size)
        image.getPixels(pixels, 0, size, 0, 0, size, size)
        val input = ByteBuffer.allocateDirect(pixels.size * 3)
        for (pixel in pixels) {
            input.put((pixel shr 16).toByte())
            input.put((pixel shr 8).toByte())
            input.put(pixel.toByte())
        }
        input.rewind()
        val labels = context.resources.openRawResource(R.raw.object_labels).bufferedReader().use { it.readLines() }
        val output = ByteArray(labels.size)
        val model = context.assets.openFd("efficientnet_lite0.tflite").use { file ->
            FileInputStream(file.fileDescriptor).channel.use {
                it.map(FileChannel.MapMode.READ_ONLY, file.startOffset, file.length)
            }
        }
        Interpreter(model).use { it.run(input, arrayOf(output)) }
        return crop to matches(labels, output)
    }

    // Lite0's quantized softmax encodes a probability of 1/256 per step. Don't force a guess.
    fun matches(labels: List<String>, scores: ByteArray): List<String> {
        fun score(index: Int) = scores[index].toInt() and 255
        return scores.indices.filter { score(it) >= 26 }
            .sortedByDescending(::score).map { labels[it] }.distinct().take(3)
    }
}
