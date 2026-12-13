package ca.bralten.swatchy

import ca.bralten.swatchy.data.SwatchEntity
import ca.bralten.swatchy.data.SwatchExporter
import org.junit.Assert.assertTrue
import org.junit.Test

class SwatchExporterTest {

    private fun sampleEntity() = SwatchEntity(
        id = 7L,
        timestampMs = 1765600000000L,
        label = "Terracotta, Matte",
        note = "North window \"daylight\"",
        r = 180, g = 92, b = 64,
        rFloat = 180.2f, gFloat = 92.1f, bFloat = 64.4f,
        hex = "#B45C40",
        linearR = 0.456, linearG = 0.107, linearB = 0.051,
        labD65L = 50.1, labD65A = 34.2, labD65B = 33.4,
        labD50L = 50.3, labD50A = 36.1, labD50B = 31.8,
        hsvH = 14.0, hsvS = 64.0, hsvV = 71.0,
        cmykC = 0.0, cmykM = 49.0, cmykY = 64.0, cmykK = 29.0,
        rawR = 165, rawG = 98, rawB = 72, rawHex = "#A56248",
        reticleMode = "PINPOINT",
        sampleStdDev = 1.8f,
        calibrationMode = "SAMPLE",
        cardLayout = "FLIPPED_1_3",
        meanDeltaE = 1.62f,
        hardwareLocked = true,
        thumbnailPath = ""
    )

    @Test
    fun csvEscapesCommasAndQuotesProperly() {
        val csv = SwatchExporter.toCsv(sampleEntity())
        val lines = csv.lines()
        assertTrue(lines.size == 2)
        assertTrue(lines[0].startsWith("id,timestamp_ms,label,note,hex"))
        assertTrue(lines[1].contains("\"Terracotta, Matte\""))
        assertTrue(lines[1].contains("\"North window \"\"daylight\"\"\""))
        assertTrue(lines[1].contains("#B45C40"))
    }

    @Test
    fun jsonContainsExpectedCalibrationAndColorFields() {
        val json = SwatchExporter.toJson(sampleEntity())
        assertTrue(json.contains("#B45C40"))
        assertTrue(json.contains("FLIPPED_1_3"))
        assertTrue(json.contains("labD50"))
        assertTrue(json.contains("labD65"))
    }
}
