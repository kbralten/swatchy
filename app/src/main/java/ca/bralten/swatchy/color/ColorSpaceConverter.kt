package ca.bralten.swatchy.color

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class ColorSpaceType(val label: String) {
    SRGB_HEX("RGB / Hex"),
    LAB_D65("Lab D65"),
    LAB_D50("Lab D50"),
    HSV("HSV"),
    HSL("HSL"),
    LCH_D65("LCh D65"),
    LCH_D50("LCh D50"),
    CMYK("CMYK")
}

data class LabColor(val l: Double, val a: Double, val b: Double)
data class LchColor(val l: Double, val c: Double, val h: Double)
data class HsvColor(val h: Double, val s: Double, val v: Double)
data class HslColor(val h: Double, val s: Double, val l: Double)
data class CmykColor(val c: Double, val m: Double, val y: Double, val k: Double)

data class SwatchColorValues(
    val r: Int,
    val g: Int,
    val b: Int,
    val rFloat: Float,
    val gFloat: Float,
    val bFloat: Float,
    val hex: String,
    val linearR: Double,
    val linearG: Double,
    val linearB: Double,
    val hsv: HsvColor,
    val hsl: HslColor,
    val labD65: LabColor,
    val labD50: LabColor,
    val lchD65: LchColor,
    val lchD50: LchColor,
    val cmyk: CmykColor
)

object ColorSpaceConverter {

    private val D50 = doubleArrayOf(0.96422, 1.00000, 0.82521)
    private val D65 = doubleArrayOf(0.95047, 1.00000, 1.08883)

    private val M_SRGB_TO_XYZ_D65 = doubleArrayOf(
        0.4124564, 0.3575761, 0.1804375,
        0.2126729, 0.7151522, 0.0721750,
        0.0193339, 0.1191920, 0.9503041
    )

    private val M_BRADFORD = doubleArrayOf(
         0.8951,  0.2664, -0.1614,
        -0.7502,  1.7135,  0.0367,
         0.0389, -0.0685,  1.0296
    )

    private val M_D65_TO_D50: DoubleArray by lazy {
        val bradfordInv = invert3x3(M_BRADFORD)
        val rho65 = mul3x3Vec(M_BRADFORD, D65)
        val rho50 = mul3x3Vec(M_BRADFORD, D50)
        val diag = doubleArrayOf(
            rho50[0] / rho65[0], 0.0, 0.0,
            0.0, rho50[1] / rho65[1], 0.0,
            0.0, 0.0, rho50[2] / rho65[2]
        )
        mul3x3(bradfordInv, mul3x3(diag, M_BRADFORD))
    }

    fun srgbToLinear(c: Double): Double {
        if (c <= 0.0) return 0.0
        if (c <= 0.04045) return c / 12.92
        return ((c + 0.055) / 1.055).pow(2.4)
    }

    fun convertFromSrgb255(r255: Float, g255: Float, b255: Float): SwatchColorValues {
        val rf = r255.coerceIn(0f, 255f)
        val gf = g255.coerceIn(0f, 255f)
        val bf = b255.coerceIn(0f, 255f)

        val rInt = rf.roundToInt().coerceIn(0, 255)
        val gInt = gf.roundToInt().coerceIn(0, 255)
        val bInt = bf.roundToInt().coerceIn(0, 255)
        val hex = String.format("#%02X%02X%02X", rInt, gInt, bInt)

        val rn = rf / 255.0
        val gn = gf / 255.0
        val bn = bf / 255.0

        val linR = srgbToLinear(rn)
        val linG = srgbToLinear(gn)
        val linB = srgbToLinear(bn)

        val xyz65 = mul3x3Vec(M_SRGB_TO_XYZ_D65, doubleArrayOf(linR, linG, linB))
        val xyz50 = mul3x3Vec(M_D65_TO_D50, xyz65)

        val lab65 = xyzToLab(xyz65, D65)
        val lab50 = xyzToLab(xyz50, D50)

        return SwatchColorValues(
            r = rInt,
            g = gInt,
            b = bInt,
            rFloat = rf,
            gFloat = gf,
            bFloat = bf,
            hex = hex,
            linearR = linR,
            linearG = linG,
            linearB = linB,
            hsv = rgbToHsv(rn, gn, bn),
            hsl = rgbToHsl(rn, gn, bn),
            labD65 = lab65,
            labD50 = lab50,
            lchD65 = labToLch(lab65),
            lchD50 = labToLch(lab50),
            cmyk = rgbToCmyk(rn, gn, bn)
        )
    }

    fun srgbToLabD50(r255: Float, g255: Float, b255: Float): LabColor {
        val linR = srgbToLinear((r255 / 255.0).coerceIn(0.0, 1.0))
        val linG = srgbToLinear((g255 / 255.0).coerceIn(0.0, 1.0))
        val linB = srgbToLinear((b255 / 255.0).coerceIn(0.0, 1.0))
        val xyz65 = mul3x3Vec(M_SRGB_TO_XYZ_D65, doubleArrayOf(linR, linG, linB))
        val xyz50 = mul3x3Vec(M_D65_TO_D50, xyz65)
        return xyzToLab(xyz50, D50)
    }

    fun ciede2000(lab1: LabColor, lab2: LabColor): Double {
        val pow25_7 = 6103515625.0
        val degToRad = PI / 180.0
        val radToDeg = 180.0 / PI

        val c1 = hypot(lab1.a, lab1.b)
        val c2 = hypot(lab2.a, lab2.b)
        val cBar = 0.5 * (c1 + c2)
        val cBar7 = cBar.pow(7.0)
        val g = 0.5 * (1.0 - sqrt(cBar7 / (cBar7 + pow25_7)))

        val a1p = (1.0 + g) * lab1.a
        val a2p = (1.0 + g) * lab2.a
        val c1p = hypot(a1p, lab1.b)
        val c2p = hypot(a2p, lab2.b)

        fun hue(b: Double, ap: Double, cp: Double): Double {
            if (cp == 0.0) return 0.0
            var h = atan2(b, ap) * radToDeg
            if (h < 0.0) h += 360.0
            return h
        }

        val h1p = hue(lab1.b, a1p, c1p)
        val h2p = hue(lab2.b, a2p, c2p)
        val dLp = lab2.l - lab1.l
        val dCp = c2p - c1p

        val c1c2p = c1p * c2p
        val dhp = if (c1c2p == 0.0) {
            0.0
        } else {
            var diff = h2p - h1p
            if (diff > 180.0) diff -= 360.0
            else if (diff < -180.0) diff += 360.0
            diff
        }
        val dHp = 2.0 * sqrt(c1c2p) * sin(0.5 * dhp * degToRad)

        val lBarP = 0.5 * (lab1.l + lab2.l)
        val cBarP = 0.5 * (c1p + c2p)
        val hBarP = when {
            c1c2p == 0.0 -> h1p + h2p
            abs(h1p - h2p) <= 180.0 -> 0.5 * (h1p + h2p)
            h1p + h2p < 360.0 -> 0.5 * (h1p + h2p + 360.0)
            else -> 0.5 * (h1p + h2p - 360.0)
        }

        val t = 1.0 -
            0.17 * cos((hBarP - 30.0) * degToRad) +
            0.24 * cos((2.0 * hBarP) * degToRad) +
            0.32 * cos((3.0 * hBarP + 6.0) * degToRad) -
            0.20 * cos((4.0 * hBarP - 63.0) * degToRad)

        val dTheta = 30.0 * exp(-((hBarP - 275.0) / 25.0).pow(2.0))
        val cBarP7 = cBarP.pow(7.0)
        val rC = 2.0 * sqrt(cBarP7 / (cBarP7 + pow25_7))
        val rT = -sin(2.0 * dTheta * degToRad) * rC

        val lDiff50 = lBarP - 50.0
        val sL = 1.0 + (0.015 * lDiff50 * lDiff50) / sqrt(20.0 + lDiff50 * lDiff50)
        val sC = 1.0 + 0.045 * cBarP
        val sH = 1.0 + 0.015 * cBarP * t

        val termL = dLp / sL
        val termC = dCp / sC
        val termH = dHp / sH
        return sqrt(max(0.0, termL * termL + termC * termC + termH * termH + rT * termC * termH))
    }

    private fun xyzToLab(xyz: DoubleArray, wp: DoubleArray): LabColor {
        val eps = 216.0 / 24389.0
        val kappa = 24389.0 / 27.0
        fun f(t: Double): Double = if (t > eps) cbrt(t) else (kappa * t + 16.0) / 116.0
        val fx = f(xyz[0] / wp[0])
        val fy = f(xyz[1] / wp[1])
        val fz = f(xyz[2] / wp[2])
        return LabColor(
            l = 116.0 * fy - 16.0,
            a = 500.0 * (fx - fy),
            b = 200.0 * (fy - fz)
        )
    }

    private fun labToLch(lab: LabColor): LchColor {
        val c = hypot(lab.a, lab.b)
        val h = if (c < 1e-6) {
            0.0
        } else {
            val raw = atan2(lab.b, lab.a) * 180.0 / PI
            if (raw < 0.0) raw + 360.0 else raw
        }
        return LchColor(l = lab.l, c = c, h = h)
    }

    private fun computeHue(r: Double, g: Double, b: Double, maxC: Double, delta: Double): Double {
        if (delta <= 1e-9) return 0.0
        var h = when (maxC) {
            r -> ((g - b) / delta) % 6.0
            g -> (b - r) / delta + 2.0
            else -> (r - g) / delta + 4.0
        } * 60.0
        if (h < 0.0) h += 360.0
        if (h >= 360.0) h -= 360.0
        return h
    }

    private fun rgbToHsv(r: Double, g: Double, b: Double): HsvColor {
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val h = computeHue(r, g, b, maxC, delta)
        val s = if (maxC <= 1e-9) 0.0 else (delta / maxC) * 100.0
        val v = maxC * 100.0
        return HsvColor(h, s, v)
    }

    private fun rgbToHsl(r: Double, g: Double, b: Double): HslColor {
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val l = 0.5 * (maxC + minC)
        val h = computeHue(r, g, b, maxC, delta)
        val denom = 1.0 - abs(2.0 * l - 1.0)
        val s = if (delta <= 1e-9 || denom <= 1e-9) 0.0 else (delta / denom) * 100.0
        return HslColor(h, s, l * 100.0)
    }

    private fun rgbToCmyk(r: Double, g: Double, b: Double): CmykColor {
        val maxC = max(r, max(g, b))
        val k = 1.0 - maxC
        if (k >= 1.0 - 1e-6) {
            return CmykColor(0.0, 0.0, 0.0, 100.0)
        }
        val denom = 1.0 - k
        val c = ((1.0 - r - k) / denom) * 100.0
        val m = ((1.0 - g - k) / denom) * 100.0
        val y = ((1.0 - b - k) / denom) * 100.0
        return CmykColor(
            c = c.coerceIn(0.0, 100.0),
            m = m.coerceIn(0.0, 100.0),
            y = y.coerceIn(0.0, 100.0),
            k = (k * 100.0).coerceIn(0.0, 100.0)
        )
    }

    private fun mul3x3(a: DoubleArray, b: DoubleArray): DoubleArray {
        val out = DoubleArray(9)
        for (r in 0 until 3) {
            for (c in 0 until 3) {
                out[r * 3 + c] = a[r * 3 + 0] * b[0 * 3 + c] +
                    a[r * 3 + 1] * b[1 * 3 + c] +
                    a[r * 3 + 2] * b[2 * 3 + c]
            }
        }
        return out
    }

    private fun mul3x3Vec(m: DoubleArray, v: DoubleArray): DoubleArray = doubleArrayOf(
        m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
        m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
        m[6] * v[0] + m[7] * v[1] + m[8] * v[2]
    )

    private fun invert3x3(m: DoubleArray): DoubleArray {
        val a00 = m[0]; val a01 = m[1]; val a02 = m[2]
        val a10 = m[3]; val a11 = m[4]; val a12 = m[5]
        val a20 = m[6]; val a21 = m[7]; val a22 = m[8]

        val c00 = a11 * a22 - a12 * a21
        val c01 = -(a10 * a22 - a12 * a20)
        val c02 = a10 * a21 - a11 * a20
        val c10 = -(a01 * a22 - a02 * a21)
        val c11 = a00 * a22 - a02 * a20
        val c12 = -(a00 * a21 - a01 * a20)
        val c20 = a01 * a12 - a02 * a11
        val c21 = -(a00 * a12 - a02 * a10)
        val c22 = a00 * a11 - a01 * a10

        val invDet = 1.0 / (a00 * c00 + a01 * c01 + a02 * c02)
        return doubleArrayOf(
            c00 * invDet, c10 * invDet, c20 * invDet,
            c01 * invDet, c11 * invDet, c21 * invDet,
            c02 * invDet, c12 * invDet, c22 * invDet
        )
    }
}
