package ca.bralten.swatchy.calibration

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class PatchyEngineInstrumentedTest {

    private fun loadSampleBitmap(): Bitmap {
        val ctx = InstrumentationRegistry.getInstrumentation().context
        return ctx.assets.open("sample.jpg").use { stream ->
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeStream(stream, null, opts)!!
        }
    }

    private fun bitmapToDirectRgbaBuffer(bitmap: Bitmap): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(buf)
        buf.rewind()
        return buf
    }

    private fun rotateBitmap(src: Bitmap, degrees: Float): Bitmap {
        if (degrees == 0f) return src
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    @Test
    fun sampleJpgDetectsSpyderCheckr24AndCalibratesAccurately() {
        val bmp = loadSampleBitmap()
        val buf = bitmapToDirectRgbaBuffer(bmp)

        val res = PatchyNative.detectAndSolve(
            rgbaBuffer = buf,
            width = bmp.width,
            height = bmp.height,
            rotationDegrees = 0,
            preferredLayout = CardLayout.AUTO
        )

        assertTrue("Expected card detection on sample.jpg, got confidence=${res.confidence}", res.detected)
        assertEquals("Expected SpyderCHECKR 24 flipped-1-3 layout", CardLayout.FLIPPED_1_3, res.layout)
        assertTrue("Expected confidence > 0.85, got ${res.confidence}", res.confidence > 0.85f)

        val profile = res.profile
        assertNotNull(profile)
        profile!!
        Log.i(
            "PatchyTest",
            "sample.jpg conf=${res.confidence} deBefore=${profile.meanDeltaEBefore} deMat=${profile.meanDeltaEMatrixOnly} deAfter=${profile.meanDeltaEAfter}"
        )
        assertTrue(
            "Expected post-calibration meanDeltaE < 5.5, got ${profile.meanDeltaEAfter}",
            profile.meanDeltaEAfter < 5.5f
        )
        assertTrue(
            "Expected progressive reduction: before=${profile.meanDeltaEBefore}, mat=${profile.meanDeltaEMatrixOnly}, after=${profile.meanDeltaEAfter}",
            profile.meanDeltaEAfter < profile.meanDeltaEMatrixOnly &&
                profile.meanDeltaEMatrixOnly < profile.meanDeltaEBefore
        )
    }

    @Test
    fun rotatedVariantsDetectFlipped13WithLowDeltaE() {
        val upright = loadSampleBitmap()
        val rotations = listOf(90, 180, 270)
        for (cwDegreesNeeded in rotations) {
            val preRotated = rotateBitmap(upright, (360 - cwDegreesNeeded).toFloat())
            val buf = bitmapToDirectRgbaBuffer(preRotated)
            val res = PatchyNative.detectAndSolve(
                rgbaBuffer = buf,
                width = preRotated.width,
                height = preRotated.height,
                rotationDegrees = cwDegreesNeeded,
                preferredLayout = CardLayout.AUTO
            )
            assertTrue("Rotation $cwDegreesNeeded failed detection", res.detected)
            assertEquals("Rotation $cwDegreesNeeded wrong layout", CardLayout.FLIPPED_1_3, res.layout)
            assertTrue(
                "Rotation $cwDegreesNeeded deltaE=${res.profile?.meanDeltaEAfter}",
                (res.profile?.meanDeltaEAfter ?: 99f) < 5.5f
            )
            preRotated.recycle()
        }
        upright.recycle()
    }

    @Test
    fun manualCornerSolveProducesValidCalibration() {
        val bmp = loadSampleBitmap()
        val buf = bitmapToDirectRgbaBuffer(bmp)
        val autoRes = PatchyNative.detectAndSolve(buf, bmp.width, bmp.height, 0, CardLayout.AUTO)
        assertTrue(autoRes.detected)

        val perturbed = autoRes.corners.copyOf()
        perturbed[0] += 0.004f
        perturbed[1] += 0.003f

        buf.rewind()
        val manualRes = PatchyNative.solveWithManualCorners(
            rgbaBuffer = buf,
            width = bmp.width,
            height = bmp.height,
            rotationDegrees = 0,
            corners = perturbed,
            preferredLayout = CardLayout.AUTO
        )
        assertTrue(manualRes.detected)
        assertEquals(CardLayout.FLIPPED_1_3, manualRes.layout)
        assertTrue(
            "Manual solve meanDeltaE=${manualRes.profile?.meanDeltaEAfter}",
            (manualRes.profile?.meanDeltaEAfter ?: 99f) < 5.5f
        )
        bmp.recycle()
    }

    @Test
    fun syntheticColorCastChartCalibratesUnder1DeltaE() {
        val refLab = arrayOf(
            doubleArrayOf(38.0, 14.0, 16.0), doubleArrayOf(66.0, 16.0, 18.0),
            doubleArrayOf(50.0, -5.0, -22.0), doubleArrayOf(43.0, -14.0, 21.0),
            doubleArrayOf(55.0, 9.0, -25.0), doubleArrayOf(71.0, -32.0, 0.0),
            doubleArrayOf(62.0, 34.0, 60.0), doubleArrayOf(40.0, 9.0, -43.0),
            doubleArrayOf(52.0, 48.0, 17.0), doubleArrayOf(31.0, 21.0, -21.0),
            doubleArrayOf(72.0, -23.0, 57.0), doubleArrayOf(73.0, 19.0, 68.0),
            doubleArrayOf(29.0, 19.0, -54.0), doubleArrayOf(55.0, -39.0, 33.0),
            doubleArrayOf(42.0, 57.0, 29.0), doubleArrayOf(82.0, 4.0, 79.0),
            doubleArrayOf(51.0, 50.0, -13.0), doubleArrayOf(50.0, -28.0, -29.0),
            doubleArrayOf(96.0, 0.0, 0.0), doubleArrayOf(81.0, 0.0, 0.0),
            doubleArrayOf(66.0, 0.0, 0.0), doubleArrayOf(52.0, 0.0, 0.0),
            doubleArrayOf(35.0, 0.0, 0.0), doubleArrayOf(20.0, 0.0, 0.0)
        )

        val width = 960
        val height = 640
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(28, 28, 30))

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val cardLeft = 90f
        val cardTop = 60f
        val cellW = 130f
        val cellH = 130f
        val gap = 10f

        for (row in 0 until 4) {
            for (col in 0 until 6) {
                val srcCol = if (row == 0 || row == 2) 5 - col else col
                val lab = refLab[row * 6 + srcCol]
                val lin = labD50ToLinearRgb(lab[0], lab[1], lab[2])
                // Apply synthetic warm cast + gamma shift
                val castR = linearToSrgb((lin[0].coerceIn(0.0, 1.0) * 0.92).pow(1.12))
                val castG = linearToSrgb((lin[1].coerceIn(0.0, 1.0) * 0.80).pow(1.12))
                val castB = linearToSrgb((lin[2].coerceIn(0.0, 1.0) * 0.65).pow(1.12))

                paint.color = Color.rgb(
                    (castR * 255.0).roundToInt().coerceIn(0, 255),
                    (castG * 255.0).roundToInt().coerceIn(0, 255),
                    (castB * 255.0).roundToInt().coerceIn(0, 255)
                )
                val x0 = cardLeft + col * cellW + gap
                val y0 = cardTop + row * cellH + gap
                canvas.drawRect(x0, y0, x0 + cellW - 2 * gap, y0 + cellH - 2 * gap, paint)
            }
        }

        val buf = bitmapToDirectRgbaBuffer(bmp)
        val res = PatchyNative.detectAndSolve(buf, width, height, 0, CardLayout.AUTO)
        assertTrue("Synthetic chart should be detected", res.detected)
        assertEquals(CardLayout.FLIPPED_1_3, res.layout)
        val profile = res.profile!!
        Log.i(
            "PatchyTest",
            "synthetic deBefore=${profile.meanDeltaEBefore} deMat=${profile.meanDeltaEMatrixOnly} deAfter=${profile.meanDeltaEAfter}"
        )
        assertTrue("Expected synthetic deBefore > 5.0, got ${profile.meanDeltaEBefore}", profile.meanDeltaEBefore > 5.0f)
        assertTrue("Expected synthetic deAfter < 1.0, got ${profile.meanDeltaEAfter}", profile.meanDeltaEAfter < 1.0f)
        bmp.recycle()
    }

    @Test
    fun cpuStage4CorrectionAndReticleTrimmedMeanWorkCorrectly() {
        val bmp = loadSampleBitmap()
        val buf = bitmapToDirectRgbaBuffer(bmp)
        val res = PatchyNative.detectAndSolve(buf, bmp.width, bmp.height, 0, CardLayout.AUTO)
        assertTrue(res.detected)
        val profile = res.profile!!

        val src = ByteBuffer.allocateDirect(4 * 4)
        val dst = ByteBuffer.allocateDirect(4 * 4)
        val px = byteArrayOf(
            120, 120, 120, 255.toByte(),
            200.toByte(), 50, 50, 255.toByte(),
            30, 180.toByte(), 70, 255.toByte(),
            250.toByte(), 250.toByte(), 250.toByte(), 128.toByte()
        )
        src.put(px).rewind()
        PatchyNative.correctRgbaBuffer(src, dst, 4, profile, applyToneCurve = true, strength = 1.0f)
        dst.rewind()
        val out = ByteArray(16)
        dst.get(out)
        assertEquals(128.toByte(), out[15])

        val reticleBuf = ByteBuffer.allocateDirect(10 * 4)
        for (i in 0 until 2) reticleBuf.put(byteArrayOf(0, 0, 0, 255.toByte()))
        for (i in 0 until 6) reticleBuf.put(byteArrayOf(100, 120, 140.toByte(), 255.toByte()))
        for (i in 0 until 2) reticleBuf.put(byteArrayOf(255.toByte(), 255.toByte(), 255.toByte(), 255.toByte()))
        reticleBuf.rewind()

        val agg = PatchyNative.aggregateReticleRgba(reticleBuf, 10)
        assertTrue("Expected R=100, got ${agg.r}", abs(agg.r - 100f) < 0.01f)
        assertTrue("Expected G=120, got ${agg.g}", abs(agg.g - 120f) < 0.01f)
        assertTrue("Expected B=140, got ${agg.b}", abs(agg.b - 140f) < 0.01f)
        assertTrue("Expected zero stdDev after outlier trim, got ${agg.stdDev}", agg.stdDev < 0.01f)
        bmp.recycle()
    }

    private fun linearToSrgb(c: Double): Double {
        if (c <= 0.0) return 0.0
        if (c <= 0.0031308) return 12.92 * c
        return minOf(1.0, 1.055 * c.pow(1.0 / 2.4) - 0.055)
    }

    private fun labD50ToLinearRgb(L: Double, a: Double, b: Double): DoubleArray {
        val eps = 216.0 / 24389.0
        val kappa = 24389.0 / 27.0
        fun fInv(f: Double): Double {
            val f3 = f * f * f
            return if (f3 > eps) f3 else (116.0 * f - 16.0) / kappa
        }
        val fy = (L + 16.0) / 116.0
        val fx = a / 500.0 + fy
        val fz = fy - b / 200.0
        val x50 = fInv(fx) * 0.96422
        val y50 = fInv(fy) * 1.00000
        val z50 = fInv(fz) * 0.82521

        // Bradford D50 -> D65 (precomputed exact matrix)
        val x65 = 0.9555766 * x50 - 0.0230393 * y50 + 0.0631636 * z50
        val y65 = -0.0282895 * x50 + 1.0099416 * y50 + 0.0210077 * z50
        val z65 = 0.0122982 * x50 - 0.0204830 * y50 + 1.3299098 * z50

        // XYZ D65 -> Linear sRGB
        return doubleArrayOf(
            3.2404542 * x65 - 1.5371385 * y65 - 0.4985314 * z65,
            -0.9692660 * x65 + 1.8760108 * y65 + 0.0415560 * z65,
            0.0556434 * x65 - 0.2040259 * y65 + 1.0572252 * z65
        )
    }
}
