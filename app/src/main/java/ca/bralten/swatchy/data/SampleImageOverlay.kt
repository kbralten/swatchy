package ca.bralten.swatchy.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Renders the sampling target overlay (Pinpoint crosshair or Area square + alignment guides)
 * onto a clean captured frame so saved swatch images record exactly where the sample was taken.
 */
object SampleImageOverlay {

    fun renderOverlay(
        cleanBitmap: Bitmap,
        reticleMode: ReticleMode,
        sampleImageRect: FloatArray
    ): Bitmap {
        val out = cleanBitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val w = out.width.toFloat()
        val h = out.height.toFloat()
        val minDim = min(w, h)

        val nx0 = sampleImageRect.getOrElse(0) { 0.5f }.coerceIn(0f, 1f)
        val ny0 = sampleImageRect.getOrElse(1) { 0.5f }.coerceIn(0f, 1f)
        val nx1 = sampleImageRect.getOrElse(2) { 0.5f }.coerceIn(0f, 1f)
        val ny1 = sampleImageRect.getOrElse(3) { 0.5f }.coerceIn(0f, 1f)

        when (reticleMode) {
            ReticleMode.PINPOINT -> {
                val cx = ((nx0 + nx1) * 0.5f) * w
                val cy = ((ny0 + ny1) * 0.5f) * h
                val ringRadius = (minDim * 0.042f).coerceIn(14f, 44f)
                val gap = ringRadius * 0.35f
                val arm = ringRadius * 1.55f

                val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = Color.argb(170, 0, 0, 0)
                    strokeWidth = max(3f, ringRadius * 0.22f)
                    strokeCap = Paint.Cap.ROUND
                }
                val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = Color.WHITE
                    strokeWidth = max(1.5f, ringRadius * 0.11f)
                    strokeCap = Paint.Cap.ROUND
                }

                for (paint in listOf(haloPaint, whitePaint)) {
                    canvas.drawCircle(cx, cy, ringRadius, paint)
                    canvas.drawLine(cx - arm, cy, cx - gap, cy, paint)
                    canvas.drawLine(cx + gap, cy, cx + arm, cy, paint)
                    canvas.drawLine(cx, cy - arm, cx, cy - gap, paint)
                    canvas.drawLine(cx, cy + gap, cx, cy + arm, paint)
                }
            }

            ReticleMode.AREA -> {
                val x0 = nx0 * w
                val y0 = ny0 * h
                val x1 = nx1 * w
                val y1 = ny1 * h
                val rect = RectF(x0, y0, x1, y1)

                val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = Color.argb(75, 255, 255, 255)
                    strokeWidth = max(1.5f, minDim * 0.0025f)
                }
                canvas.drawLine(x0, 0f, x0, h, guidePaint)
                canvas.drawLine(x1, 0f, x1, h, guidePaint)
                canvas.drawLine(0f, y0, w, y0, guidePaint)
                canvas.drawLine(0f, y1, w, y1, guidePaint)

                val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = Color.argb(170, 0, 0, 0)
                    strokeWidth = max(4f, minDim * 0.011f)
                }
                val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = Color.WHITE
                    strokeWidth = max(2f, minDim * 0.0055f)
                }
                canvas.drawRect(rect, haloPaint)
                canvas.drawRect(rect, whitePaint)

                val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.WHITE
                }
                val dotRadius = max(3f, minDim * 0.006f)
                canvas.drawCircle(x0, y0, dotRadius, dotPaint)
                canvas.drawCircle(x1, y0, dotRadius, dotPaint)
                canvas.drawCircle(x1, y1, dotRadius, dotPaint)
                canvas.drawCircle(x0, y1, dotRadius, dotPaint)
            }
        }

        return out
    }

    fun encodeWithOverlayJpeg(
        cleanBitmap: Bitmap,
        reticleMode: ReticleMode,
        sampleImageRect: FloatArray,
        quality: Int = 88
    ): ByteArray {
        val annotated = renderOverlay(cleanBitmap, reticleMode, sampleImageRect)
        return try {
            ByteArrayOutputStream().use { baos ->
                annotated.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                baos.toByteArray()
            }
        } finally {
            annotated.recycle()
        }
    }
}
