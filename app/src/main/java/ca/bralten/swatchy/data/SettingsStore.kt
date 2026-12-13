package ca.bralten.swatchy.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import ca.bralten.swatchy.calibration.CardLayout
import ca.bralten.swatchy.color.ColorSpaceType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ReticleMode {
    PINPOINT,
    AREA
}

enum class PinpointSizeOption(val label: String) {
    PX_7("7×7 px"),
    PCT_05("0.5% min-dim")
}

data class UserSettings(
    val turnOffCameraOnPause: Boolean = true,
    val applyToneCurve: Boolean = true,
    val layoutPreference: CardLayout = CardLayout.AUTO,
    val pinpointSize: PinpointSizeOption = PinpointSizeOption.PX_7,
    val activeColorSpace: ColorSpaceType = ColorSpaceType.SRGB_HEX,
    val reticleMode: ReticleMode = ReticleMode.PINPOINT
)

private val Context.dataStore by preferencesDataStore(name = "swatchy_settings")

class SettingsStore(private val context: Context) {

    private object Keys {
        val TURN_OFF_CAMERA_ON_PAUSE = booleanPreferencesKey("turn_off_camera_on_pause")
        val APPLY_TONE_CURVE = booleanPreferencesKey("apply_tone_curve")
        val LAYOUT_PREF = stringPreferencesKey("layout_preference")
        val PINPOINT_SIZE = stringPreferencesKey("pinpoint_size")
        val ACTIVE_COLOR_SPACE = stringPreferencesKey("active_color_space")
        val RETICLE_MODE = stringPreferencesKey("reticle_mode")
    }

    val settings: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        UserSettings(
            turnOffCameraOnPause = prefs[Keys.TURN_OFF_CAMERA_ON_PAUSE] ?: true,
            applyToneCurve = prefs[Keys.APPLY_TONE_CURVE] ?: true,
            layoutPreference = prefs[Keys.LAYOUT_PREF]?.let { runCatching { CardLayout.valueOf(it) }.getOrNull() }
                ?: CardLayout.AUTO,
            pinpointSize = prefs[Keys.PINPOINT_SIZE]?.let { runCatching { PinpointSizeOption.valueOf(it) }.getOrNull() }
                ?: PinpointSizeOption.PX_7,
            activeColorSpace = prefs[Keys.ACTIVE_COLOR_SPACE]?.let { runCatching { ColorSpaceType.valueOf(it) }.getOrNull() }
                ?: ColorSpaceType.SRGB_HEX,
            reticleMode = prefs[Keys.RETICLE_MODE]?.let { raw ->
                when (raw) {
                    "AREA", "AREA_1_9" -> ReticleMode.AREA
                    else -> runCatching { ReticleMode.valueOf(raw) }.getOrNull()
                }
            } ?: ReticleMode.PINPOINT
        )
    }

    suspend fun setTurnOffCameraOnPause(enabled: Boolean) {
        context.dataStore.edit { it[Keys.TURN_OFF_CAMERA_ON_PAUSE] = enabled }
    }

    suspend fun setApplyToneCurve(enabled: Boolean) {
        context.dataStore.edit { it[Keys.APPLY_TONE_CURVE] = enabled }
    }

    suspend fun setLayoutPreference(layout: CardLayout) {
        context.dataStore.edit { it[Keys.LAYOUT_PREF] = layout.name }
    }

    suspend fun setPinpointSize(size: PinpointSizeOption) {
        context.dataStore.edit { it[Keys.PINPOINT_SIZE] = size.name }
    }

    suspend fun setActiveColorSpace(space: ColorSpaceType) {
        context.dataStore.edit { it[Keys.ACTIVE_COLOR_SPACE] = space.name }
    }

    suspend fun setReticleMode(mode: ReticleMode) {
        context.dataStore.edit { it[Keys.RETICLE_MODE] = mode.name }
    }
}
