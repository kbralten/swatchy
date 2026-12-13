package ca.bralten.swatchy.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "swatches")
data class SwatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val label: String = "",
    val note: String = "",

    // Corrected color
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
    val labD65L: Double,
    val labD65A: Double,
    val labD65B: Double,
    val labD50L: Double,
    val labD50A: Double,
    val labD50B: Double,
    val hsvH: Double,
    val hsvS: Double,
    val hsvV: Double,
    val cmykC: Double,
    val cmykM: Double,
    val cmykY: Double,
    val cmykK: Double,

    // Raw (pre-correction) color for comparison
    val rawR: Int,
    val rawG: Int,
    val rawB: Int,
    val rawHex: String,

    // Sampling & calibration metadata
    val reticleMode: String,       // "PINPOINT" or "AREA_1_9"
    val sampleStdDev: Float,
    val calibrationMode: String,   // "NONE", "FIXTURE", "SAMPLE"
    val cardLayout: String,        // "AUTO", "STANDARD", "FLIPPED_1_3"
    val meanDeltaE: Float,
    val hardwareLocked: Boolean,
    val thumbnailPath: String
)
