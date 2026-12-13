package ca.bralten.swatchy.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import ca.bralten.swatchy.R
import ca.bralten.swatchy.color.ColorSpaceConverter
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SwatchExporter {

    fun toJson(swatch: SwatchEntity): String {
        val values = ColorSpaceConverter.convertFromSrgb255(swatch.rFloat, swatch.gFloat, swatch.bFloat)
        return buildString {
            appendLine("{")
            appendLine("  \"id\": ${swatch.id},")
            appendLine("  \"timestampMs\": ${swatch.timestampMs},")
            appendLine("  \"label\": \"${escapeJson(swatch.label)}\",")
            appendLine("  \"note\": \"${escapeJson(swatch.note)}\",")
            appendLine("  \"hex\": \"${escapeJson(swatch.hex)}\",")
            appendLine("  \"srgb\": { \"r\": ${swatch.r}, \"g\": ${swatch.g}, \"b\": ${swatch.b} },")
            appendLine("  \"linearRgb\": { \"r\": ${fmt4(swatch.linearR)}, \"g\": ${fmt4(swatch.linearG)}, \"b\": ${fmt4(swatch.linearB)} },")
            appendLine("  \"labD65\": { \"L\": ${fmt2(swatch.labD65L)}, \"a\": ${fmt2(swatch.labD65A)}, \"b\": ${fmt2(swatch.labD65B)} },")
            appendLine("  \"labD50\": { \"L\": ${fmt2(swatch.labD50L)}, \"a\": ${fmt2(swatch.labD50A)}, \"b\": ${fmt2(swatch.labD50B)} },")
            appendLine("  \"lchD50\": { \"L\": ${fmt2(values.lchD50.l)}, \"C\": ${fmt2(values.lchD50.c)}, \"h\": ${fmt1(values.lchD50.h)} },")
            appendLine("  \"hsv\": { \"h\": ${fmt1(swatch.hsvH)}, \"s\": ${fmt1(swatch.hsvS)}, \"v\": ${fmt1(swatch.hsvV)} },")
            appendLine("  \"hsl\": { \"h\": ${fmt1(values.hsl.h)}, \"s\": ${fmt1(values.hsl.s)}, \"l\": ${fmt1(values.hsl.l)} },")
            appendLine("  \"cmyk\": { \"c\": ${fmt1(swatch.cmykC)}, \"m\": ${fmt1(swatch.cmykM)}, \"y\": ${fmt1(swatch.cmykY)}, \"k\": ${fmt1(swatch.cmykK)} },")
            appendLine("  \"raw\": { \"hex\": \"${escapeJson(swatch.rawHex)}\", \"r\": ${swatch.rawR}, \"g\": ${swatch.rawG}, \"b\": ${swatch.rawB} },")
            appendLine("  \"calibration\": {")
            appendLine("    \"mode\": \"${escapeJson(swatch.calibrationMode)}\",")
            appendLine("    \"layout\": \"${escapeJson(swatch.cardLayout)}\",")
            appendLine("    \"meanDeltaE2000\": ${fmt2(swatch.meanDeltaE.toDouble())},")
            appendLine("    \"hardwareLocked\": ${swatch.hardwareLocked},")
            appendLine("    \"reticleMode\": \"${escapeJson(swatch.reticleMode)}\",")
            appendLine("    \"sampleStdDev\": ${fmt2(swatch.sampleStdDev.toDouble())}")
            appendLine("  }")
            append("}")
        }
    }

    fun toCsv(swatch: SwatchEntity): String {
        val header = listOf(
            "id", "timestamp_ms", "label", "note",
            "hex", "r", "g", "b",
            "lab_d65_L", "lab_d65_a", "lab_d65_b",
            "lab_d50_L", "lab_d50_a", "lab_d50_b",
            "hsv_h", "hsv_s", "hsv_v",
            "cmyk_c", "cmyk_m", "cmyk_y", "cmyk_k",
            "raw_hex", "calibration_mode", "card_layout",
            "mean_delta_e", "hardware_locked", "reticle_mode", "sample_std_dev"
        ).joinToString(",")

        val row = listOf(
            swatch.id.toString(),
            swatch.timestampMs.toString(),
            escapeCsv(swatch.label),
            escapeCsv(swatch.note),
            swatch.hex,
            swatch.r.toString(),
            swatch.g.toString(),
            swatch.b.toString(),
            fmt2(swatch.labD65L), fmt2(swatch.labD65A), fmt2(swatch.labD65B),
            fmt2(swatch.labD50L), fmt2(swatch.labD50A), fmt2(swatch.labD50B),
            fmt1(swatch.hsvH), fmt1(swatch.hsvS), fmt1(swatch.hsvV),
            fmt1(swatch.cmykC), fmt1(swatch.cmykM), fmt1(swatch.cmykY), fmt1(swatch.cmykK),
            swatch.rawHex,
            swatch.calibrationMode,
            swatch.cardLayout,
            fmt2(swatch.meanDeltaE.toDouble()),
            swatch.hardwareLocked.toString(),
            swatch.reticleMode,
            fmt2(swatch.sampleStdDev.toDouble())
        ).joinToString(",")

        return "$header\n$row"
    }

    fun exportSwatchCardPngUri(context: Context, swatch: SwatchEntity): Uri {
        val width = 1080
        val height = 1350
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        canvas.drawColor(Color.parseColor("#121214"))

        val swatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(swatch.r, swatch.g, swatch.b)
        }
        canvas.drawRoundRect(RectF(64f, 64f, width - 64f, 520f), 36f, 36f, swatchPaint)

        val rawPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(swatch.rawR, swatch.rawG, swatch.rawB)
        }
        canvas.drawRoundRect(RectF(width - 240f, 92f, width - 92f, 210f), 20f, 20f, rawPaint)

        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(170, 18, 18, 20)
        }
        canvas.drawRoundRect(RectF(width - 240f, 218f, width - 92f, 256f), 10f, 10f, badgeBg)

        val smallWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("RAW", width - 166f, 245f, smallWhite)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 72f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B8B8C2")
            textSize = 32f
        }
        val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E6E6EC")
            textSize = 34f
            typeface = Typeface.MONOSPACE
        }

        var y = 605f
        canvas.drawText(swatch.hex, 64f, y, titlePaint)
        y += 52f
        val titleLine = swatch.label.ifBlank { "Captured Swatch #${swatch.id}" }
        canvas.drawText(titleLine, 64f, y, subtitlePaint)
        y += 64f

        val lines = listOf(
            "sRGB     ${swatch.r}, ${swatch.g}, ${swatch.b}",
            String.format(Locale.US, "Lab D65  %.1f, %.1f, %.1f", swatch.labD65L, swatch.labD65A, swatch.labD65B),
            String.format(Locale.US, "Lab D50  %.1f, %.1f, %.1f", swatch.labD50L, swatch.labD50A, swatch.labD50B),
            String.format(Locale.US, "HSV      %.0f°, %.0f%%, %.0f%%", swatch.hsvH, swatch.hsvS, swatch.hsvV),
            String.format(Locale.US, "CMYK     %.0f%%, %.0f%%, %.0f%%, %.0f%%", swatch.cmykC, swatch.cmykM, swatch.cmykY, swatch.cmykK),
            String.format(Locale.US, "Calib    %s • %s • ΔE %.2f", swatch.calibrationMode, swatch.cardLayout, swatch.meanDeltaE)
        )
        for (line in lines) {
            canvas.drawText(line, 64f, y, monoPaint)
            y += 54f
        }

        if (swatch.thumbnailPath.isNotEmpty()) {
            val thumb = BitmapFactory.decodeFile(swatch.thumbnailPath)
            if (thumb != null) {
                val dest = Rect(64, 1020, 344, 1286)
                canvas.drawBitmap(thumb, null, dest, null)
                thumb.recycle()
            }
        }

        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(swatch.timestampMs))
        val markDrawable = ContextCompat.getDrawable(context, R.drawable.ic_swatchy_mark)
        if (markDrawable != null) {
            markDrawable.setBounds(380, 1235, 424, 1279)
            markDrawable.draw(canvas)
            canvas.drawText("Swatchy • $dateStr", 438f, 1268f, subtitlePaint)
        } else {
            canvas.drawText("Swatchy • $dateStr", 380f, 1268f, subtitlePaint)
        }

        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, "swatch_${swatch.id}_${swatch.hex.removePrefix("#")}.png")
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bmp.recycle()

        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    private fun escapeJson(value: String): String = buildString {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append(String.format(Locale.US, "\\u%04x", ch.code))
                } else {
                    append(ch)
                }
            }
        }
    }

    private fun escapeCsv(value: String): String {
        if (value.none { it == ',' || it == '"' || it == '\n' || it == '\r' }) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }

    private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
    private fun fmt4(v: Double): String = String.format(Locale.US, "%.4f", v)
}
