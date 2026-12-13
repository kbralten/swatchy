package ca.bralten.swatchy

import ca.bralten.swatchy.color.ColorFormatters
import ca.bralten.swatchy.color.ColorSpaceConverter
import ca.bralten.swatchy.color.ColorSpaceType
import ca.bralten.swatchy.color.LabColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ColorSpaceConverterTest {

    @Test
    fun pureWhiteAndBlackConvertAccurately() {
        val white = ColorSpaceConverter.convertFromSrgb255(255f, 255f, 255f)
        assertEquals("#FFFFFF", white.hex)
        assertEquals(255, white.r)
        assertEquals(255, white.g)
        assertEquals(255, white.b)
        assertTrue(abs(white.labD65.l - 100.0) < 0.05)
        assertTrue(abs(white.labD65.a) < 0.05)
        assertTrue(abs(white.labD65.b) < 0.05)
        assertTrue(abs(white.labD50.l - 100.0) < 0.05)
        assertTrue(abs(white.labD50.a) < 0.05)
        assertTrue(abs(white.labD50.b) < 0.05)
        assertTrue(abs(white.cmyk.k) < 0.01)

        val black = ColorSpaceConverter.convertFromSrgb255(0f, 0f, 0f)
        assertEquals("#000000", black.hex)
        assertTrue(abs(black.labD65.l) < 0.01)
        assertTrue(abs(black.cmyk.k - 100.0) < 0.01)
    }

    @Test
    fun knownSrgbPrimariesAndBlueSkyReference() {
        val red = ColorSpaceConverter.convertFromSrgb255(255f, 0f, 0f)
        assertEquals("#FF0000", red.hex)
        assertTrue(abs(red.hsv.h) < 0.01)
        assertTrue(abs(red.hsv.s - 100.0) < 0.01)
        assertTrue(abs(red.hsv.v - 100.0) < 0.01)
        assertTrue(abs(red.hsl.l - 50.0) < 0.01)
        assertTrue(abs(red.cmyk.m - 100.0) < 0.01)
        assertTrue(abs(red.cmyk.y - 100.0) < 0.01)
        assertTrue(abs(red.cmyk.c) < 0.01)
        // sRGB pure red under D65 has L* ≈ 53.23, a* ≈ 80.11, b* ≈ 67.22
        assertTrue(abs(red.labD65.l - 53.23) < 0.2)
        assertTrue(abs(red.labD65.a - 80.11) < 0.3)
        assertTrue(abs(red.labD65.b - 67.22) < 0.3)

        // Check formatters
        val labText = ColorFormatters.formatClipboardText(red, ColorSpaceType.LAB_D65)
        assertTrue(labText.startsWith("Lab("))
    }

    @Test
    fun ciede2000MatchesSharmaWuDalalPair1() {
        // Sharma, Wu, Dalal (2005) Pair 1: (50.0, 2.6772, -79.7751) vs (50.0, 0.0, -82.7485) -> 2.0425
        val de = ColorSpaceConverter.ciede2000(
            LabColor(50.0, 2.6772, -79.7751),
            LabColor(50.0, 0.0, -82.7485)
        )
        assertTrue("Expected ~2.0425, got $de", abs(de - 2.0425) < 0.001)
    }
}
