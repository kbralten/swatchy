package ca.bralten.swatchy.color

import java.util.Locale

object ColorFormatters {

    fun formatPrimaryReadout(values: SwatchColorValues, space: ColorSpaceType): String {
        return when (space) {
            ColorSpaceType.SRGB_HEX -> "${values.hex}  •  rgb(${values.r}, ${values.g}, ${values.b})"
            ColorSpaceType.HSV -> String.format(
                Locale.US,
                "hsv(%.0f°, %.0f%%, %.0f%%)",
                values.hsv.h, values.hsv.s, values.hsv.v
            )
            ColorSpaceType.HSL -> String.format(
                Locale.US,
                "hsl(%.0f°, %.0f%%, %.0f%%)",
                values.hsl.h, values.hsl.s, values.hsl.l
            )
            ColorSpaceType.LAB_D65 -> String.format(
                Locale.US,
                "Lab D65(%.1f, %.1f, %.1f)",
                values.labD65.l, values.labD65.a, values.labD65.b
            )
            ColorSpaceType.LAB_D50 -> String.format(
                Locale.US,
                "Lab D50(%.1f, %.1f, %.1f)",
                values.labD50.l, values.labD50.a, values.labD50.b
            )
            ColorSpaceType.LCH_D65 -> String.format(
                Locale.US,
                "LCh D65(%.1f, %.1f, %.1f°)",
                values.lchD65.l, values.lchD65.c, values.lchD65.h
            )
            ColorSpaceType.LCH_D50 -> String.format(
                Locale.US,
                "LCh D50(%.1f, %.1f, %.1f°)",
                values.lchD50.l, values.lchD50.c, values.lchD50.h
            )
            ColorSpaceType.CMYK -> String.format(
                Locale.US,
                "cmyk(%.0f%%, %.0f%%, %.0f%%, %.0f%%)",
                values.cmyk.c, values.cmyk.m, values.cmyk.y, values.cmyk.k
            )
        }
    }

    fun formatClipboardText(values: SwatchColorValues, space: ColorSpaceType): String {
        return when (space) {
            ColorSpaceType.SRGB_HEX -> values.hex
            ColorSpaceType.HSV -> String.format(
                Locale.US,
                "hsv(%.0f, %.0f%%, %.0f%%)",
                values.hsv.h, values.hsv.s, values.hsv.v
            )
            ColorSpaceType.HSL -> String.format(
                Locale.US,
                "hsl(%.0f, %.0f%%, %.0f%%)",
                values.hsl.h, values.hsl.s, values.hsl.l
            )
            ColorSpaceType.LAB_D65 -> String.format(
                Locale.US,
                "Lab(%.1f, %.1f, %.1f)",
                values.labD65.l, values.labD65.a, values.labD65.b
            )
            ColorSpaceType.LAB_D50 -> String.format(
                Locale.US,
                "Lab_D50(%.1f, %.1f, %.1f)",
                values.labD50.l, values.labD50.a, values.labD50.b
            )
            ColorSpaceType.LCH_D65 -> String.format(
                Locale.US,
                "LCh(%.1f, %.1f, %.1f)",
                values.lchD65.l, values.lchD65.c, values.lchD65.h
            )
            ColorSpaceType.LCH_D50 -> String.format(
                Locale.US,
                "LCh_D50(%.1f, %.1f, %.1f)",
                values.lchD50.l, values.lchD50.c, values.lchD50.h
            )
            ColorSpaceType.CMYK -> String.format(
                Locale.US,
                "cmyk(%.0f%%, %.0f%%, %.0f%%, %.0f%%)",
                values.cmyk.c, values.cmyk.m, values.cmyk.y, values.cmyk.k
            )
        }
    }
}
