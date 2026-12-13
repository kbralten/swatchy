package ca.bralten.swatchy.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

data class LoadedDebugFrame(
    val bitmap: Bitmap,
    val rgbaBuffer: ByteBuffer,
    val width: Int,
    val height: Int,
    val label: String
)

object DebugImageSource {

    fun loadAssetSample(context: Context, assetName: String = "sample.jpg"): LoadedDebugFrame? {
        val orientation = context.assets.open(assetName).use { readExifOrientation(it) }
        val decoded = context.assets.open(assetName).use { decodeBitmapScaled(it, maxDim = 1600) } ?: return null
        return finalizeFrame(decoded, orientation, assetName)
    }

    fun loadFromUri(context: Context, uri: Uri): LoadedDebugFrame? {
        val resolver = context.contentResolver
        val orientation = resolver.openInputStream(uri)?.use { readExifOrientation(it) }
            ?: ExifInterface.ORIENTATION_NORMAL
        val decoded = resolver.openInputStream(uri)?.use { decodeBitmapScaled(it, maxDim = 1600) } ?: return null
        return finalizeFrame(decoded, orientation, uri.lastPathSegment ?: "Photo")
    }

    private fun readExifOrientation(stream: InputStream): Int {
        return runCatching {
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun decodeBitmapScaled(stream: InputStream, maxDim: Int): Bitmap? {
        val bytes = stream.readBytes()
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        val rawMax = max(boundsOpts.outWidth, boundsOpts.outHeight)
        var sampleSize = 1
        while (rawMax / sampleSize > maxDim * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        val curMax = max(bmp.width, bmp.height)
        if (curMax <= maxDim) return bmp
        val scale = maxDim.toFloat() / curMax.toFloat()
        val w = (bmp.width * scale).roundToInt().coerceAtLeast(1)
        val h = (bmp.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
        if (scaled !== bmp) bmp.recycle()
        return scaled
    }

    private fun finalizeFrame(bmp: Bitmap, exifOrientation: Int, label: String): LoadedDebugFrame {
        val matrix = Matrix()
        when (exifOrientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f); matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f); matrix.postScale(-1f, 1f)
            }
        }
        val upright = if (!matrix.isIdentity) {
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
            if (rotated !== bmp) bmp.recycle()
            rotated
        } else {
            bmp
        }

        val argb = if (upright.config != Bitmap.Config.ARGB_8888) {
            val copy = upright.copy(Bitmap.Config.ARGB_8888, false)
            upright.recycle()
            copy
        } else {
            upright
        }

        val buf = ByteBuffer.allocateDirect(argb.byteCount)
        argb.copyPixelsToBuffer(buf)
        buf.rewind()

        return LoadedDebugFrame(
            bitmap = argb,
            rgbaBuffer = buf,
            width = argb.width,
            height = argb.height,
            label = label
        )
    }
}
