// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.preference.PreferenceManager
import com.metallic.chiaki.R
import com.metallic.chiaki.lib.Codec
import com.metallic.chiaki.lib.ConnectVideoProfile
import com.metallic.chiaki.lib.VideoFPSPreset
import com.metallic.chiaki.lib.VideoResolutionPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.max
import kotlin.math.min

class Preferences(context: Context)
{
	private val appContext = context.applicationContext

	enum class Resolution(val value: String, @StringRes val title: Int, val preset: VideoResolutionPreset)
	{
		RES_360P("360p", R.string.preferences_resolution_title_360p, VideoResolutionPreset.RES_360P),
		RES_540P("540p", R.string.preferences_resolution_title_540p, VideoResolutionPreset.RES_540P),
		RES_720P("720p", R.string.preferences_resolution_title_720p, VideoResolutionPreset.RES_720P),
		RES_1080P("1080p", R.string.preferences_resolution_title_1080p, VideoResolutionPreset.RES_1080P),
	}

	enum class FPS(val value: String, @StringRes val title: Int, val preset: VideoFPSPreset)
	{
		FPS_30("30", R.string.preferences_fps_title_30, VideoFPSPreset.FPS_30),
		FPS_60("60", R.string.preferences_fps_title_60, VideoFPSPreset.FPS_60)
	}

	enum class Codec(val value: String, @StringRes val title: Int, val codec: com.metallic.chiaki.lib.Codec)
	{
		CODEC_H264("h264", R.string.preferences_codec_title_h264, com.metallic.chiaki.lib.Codec.CODEC_H264),
		CODEC_H265("h265", R.string.preferences_codec_title_h265, com.metallic.chiaki.lib.Codec.CODEC_H265),
		CODEC_H265_HDR("h265_hdr", R.string.preferences_codec_title_h265_hdr, com.metallic.chiaki.lib.Codec.CODEC_H265_HDR)
	}

	enum class OnScreenControlsStyle(val value: String, @StringRes val title: Int)
	{
		CLASSIC("classic", R.string.preferences_on_screen_controls_style_classic),
		EDEN("eden", R.string.preferences_on_screen_controls_style_eden)
	}

	enum class VideoAlignment(val value: String, @StringRes val title: Int, val gravity: Int)
	{
		TOP("top", R.string.preferences_video_alignment_top, android.view.Gravity.CENTER_HORIZONTAL or android.view.Gravity.TOP),
		CENTER("center", R.string.preferences_video_alignment_center, android.view.Gravity.CENTER),
		BOTTOM("bottom", R.string.preferences_video_alignment_bottom, android.view.Gravity.CENTER_HORIZONTAL or android.view.Gravity.BOTTOM)
	}

	companion object
	{
		val LANGUAGES = listOf("en", "ko")

		/** Korean if the phone is set to Korean, English for every other phone language. */
		fun systemLanguage(context: Context): String
		{
			// the app's own language override must not leak into this, so ask for the phone's locales
			val locales =
				if(android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU)
					context.getSystemService(android.app.LocaleManager::class.java)?.systemLocales
				else
					android.content.res.Resources.getSystem().configuration.locales
			return if(locales?.takeIf { !it.isEmpty }?.get(0)?.language == "ko") "ko" else "en"
		}

		/** Applies the language chosen in the settings (the phone's language if supported, otherwise English, until changed) to the whole app. */
		fun applyLanguage(context: Context, language: String)
		{
			if(android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU)
			{
				// AppCompatDelegate cannot do this before an activity exists, so go to the system directly
				val manager = context.getSystemService(android.app.LocaleManager::class.java)
				val locales = android.os.LocaleList.forLanguageTags(language)
				if(manager != null && manager.applicationLocales != locales)
					manager.applicationLocales = locales
			}
			else
				androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
					androidx.core.os.LocaleListCompat.forLanguageTags(language))
		}

		val onScreenControlsStyleDefault = OnScreenControlsStyle.CLASSIC
		val onScreenControlsStyleAll = OnScreenControlsStyle.values()
		// 1080p: a regular PS4 can't do it and the library downgrades to 720p on its own
		val resolutionDefault = Resolution.RES_1080P
		val resolutionAll = Resolution.values()
		val fpsDefault = FPS.FPS_60
		val fpsAll = FPS.values()
		val codecDefault = Codec.CODEC_H265
		val codecAll = Codec.values()
	}

	private val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)
	private val sharedPreferenceChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
		when(key)
		{
			resolutionKey -> _bitrateAutoFlow.value = bitrateAuto
		}
	}.also { sharedPreferences.registerOnSharedPreferenceChangeListener(it) }

	private val resources = context.resources

	val discoveryEnabledKey get() = resources.getString(R.string.preferences_discovery_enabled_key)
	var discoveryEnabled
		get() = sharedPreferences.getBoolean(discoveryEnabledKey, true)
		set(value) { sharedPreferences.edit().putBoolean(discoveryEnabledKey, value).apply() }

	val onScreenControlsEnabledKey get() = resources.getString(R.string.preferences_on_screen_controls_enabled_key)
	var onScreenControlsEnabled
		get() = sharedPreferences.getBoolean(onScreenControlsEnabledKey, true)
		set(value) { sharedPreferences.edit().putBoolean(onScreenControlsEnabledKey, value).apply() }

	val statsOverlayEnabledKey get() = resources.getString(R.string.preferences_stats_overlay_enabled_key)
	var statsOverlayEnabled
		get() = sharedPreferences.getBoolean(statsOverlayEnabledKey, false)
		set(value) { sharedPreferences.edit().putBoolean(statsOverlayEnabledKey, value).apply() }

	val touchpadOnlyEnabledKey get() = resources.getString(R.string.preferences_touchpad_only_enabled_key)
	var touchpadOnlyEnabled
		get() = sharedPreferences.getBoolean(touchpadOnlyEnabledKey, false)
		set(value) { sharedPreferences.edit().putBoolean(touchpadOnlyEnabledKey, value).apply() }

	val rumbleEnabledKey get() = resources.getString(R.string.preferences_rumble_enabled_key)
	var rumbleEnabled
		get() = sharedPreferences.getBoolean(rumbleEnabledKey, true)
		set(value) { sharedPreferences.edit().putBoolean(rumbleEnabledKey, value).apply() }

	val motionEnabledKey get() = resources.getString(R.string.preferences_motion_enabled_key)
	var motionEnabled
		get() = sharedPreferences.getBoolean(motionEnabledKey, true)
		set(value) { sharedPreferences.edit().putBoolean(motionEnabledKey, value).apply() }

	val hideControlsWithGamepadKey get() = resources.getString(R.string.preferences_hide_controls_with_gamepad_key)
	var hideControlsWithGamepad
		get() = sharedPreferences.getBoolean(hideControlsWithGamepadKey, true)
		set(value) { sharedPreferences.edit().putBoolean(hideControlsWithGamepadKey, value).apply() }

	val buttonHapticEnabledKey get() = resources.getString(R.string.preferences_button_haptic_enabled_key)
	var buttonHapticEnabled
		get() = sharedPreferences.getBoolean(buttonHapticEnabledKey, true)
		set(value) { sharedPreferences.edit().putBoolean(buttonHapticEnabledKey, value).apply() }

	val videoAlignmentKey get() = resources.getString(R.string.preferences_video_alignment_key)
	var videoAlignment
		get() = VideoAlignment.values().firstOrNull { it.value == sharedPreferences.getString(videoAlignmentKey, VideoAlignment.CENTER.value) } ?: VideoAlignment.CENTER
		set(value) { sharedPreferences.edit().putString(videoAlignmentKey, value.value).apply() }

	val onScreenControlsStyleKey get() = resources.getString(R.string.preferences_on_screen_controls_style_key)
	var onScreenControlsStyle
		get() = onScreenControlsStyleAll.firstOrNull { it.value == sharedPreferences.getString(onScreenControlsStyleKey, onScreenControlsStyleDefault.value) } ?: onScreenControlsStyleDefault
		set(value) { sharedPreferences.edit().putString(onScreenControlsStyleKey, value.value).apply() }

	val edenScaleKey get() = resources.getString(R.string.preferences_eden_scale_key)
	var edenScale
		get() = sharedPreferences.getInt(edenScaleKey, 100)
		set(value) { sharedPreferences.edit().putInt(edenScaleKey, value).apply() }

	val edenOpacityKey get() = resources.getString(R.string.preferences_eden_opacity_key)
	var edenOpacity
		get() = sharedPreferences.getInt(edenOpacityKey, 70)
		set(value) { sharedPreferences.edit().putInt(edenOpacityKey, value).apply() }

	val edenSnapToGridKey get() = resources.getString(R.string.preferences_eden_snap_to_grid_key)
	var edenSnapToGrid
		get() = sharedPreferences.getBoolean(edenSnapToGridKey, true)
		set(value) { sharedPreferences.edit().putBoolean(edenSnapToGridKey, value).apply() }

	val edenGridSizeKey get() = resources.getString(R.string.preferences_eden_grid_size_key)
	var edenGridSize
		get() = sharedPreferences.getInt(edenGridSizeKey, 32)
		set(value) { sharedPreferences.edit().putInt(edenGridSizeKey, value).apply() }

	val edenDpadSlideKey get() = resources.getString(R.string.preferences_eden_dpad_slide_key)
	var edenDpadSlide
		get() = sharedPreferences.getBoolean(edenDpadSlideKey, true)
		set(value) { sharedPreferences.edit().putBoolean(edenDpadSlideKey, value).apply() }

	val edenRelStickCenterKey get() = resources.getString(R.string.preferences_eden_rel_stick_center_key)
	var edenRelStickCenter
		get() = sharedPreferences.getBoolean(edenRelStickCenterKey, true)
		set(value) { sharedPreferences.edit().putBoolean(edenRelStickCenterKey, value).apply() }

	val pipEnabledKey get() = resources.getString(R.string.preferences_pip_key)
	var pipEnabled
		get() = sharedPreferences.getBoolean(pipEnabledKey, true)
		set(value) { sharedPreferences.edit().putBoolean(pipEnabledKey, value).apply() }

	val packetLossMaxKey get() = resources.getString(R.string.preferences_packet_loss_max_key)
	/** Packet loss in percent the console is told about before it lowers its bitrate. 0 = never */
	var packetLossMaxPercent
		get() = sharedPreferences.getString(packetLossMaxKey, "5")?.toIntOrNull() ?: 5
		set(value) { sharedPreferences.edit().putString(packetLossMaxKey, value.toString()).apply() }

	val idrOnFecFailureKey get() = resources.getString(R.string.preferences_idr_on_fec_failure_key)
	var idrOnFecFailure
		get() = sharedPreferences.getBoolean(idrOnFecFailureKey, true)
		set(value) { sharedPreferences.edit().putBoolean(idrOnFecFailureKey, value).apply() }

	val consoleKeyboardKey get() = resources.getString(R.string.preferences_console_keyboard_key)
	var consoleKeyboard
		get() = sharedPreferences.getBoolean(consoleKeyboardKey, true)
		set(value) { sharedPreferences.edit().putBoolean(consoleKeyboardKey, value).apply() }

	fun applyLanguage() = applyLanguage(appContext, language)

	val languageKey get() = resources.getString(R.string.preferences_language_key)
	var language: String
		get() = sharedPreferences.getString(languageKey, null)?.takeIf { it in LANGUAGES } ?: systemLanguage(appContext)
		set(value) { sharedPreferences.edit().putString(languageKey, value).apply() }

	val sleepOnExitKey get() = resources.getString(R.string.preferences_sleep_on_exit_key)
	var sleepOnExit
		get() = sharedPreferences.getBoolean(sleepOnExitKey, false)
		set(value) { sharedPreferences.edit().putBoolean(sleepOnExitKey, value).apply() }

	val logVerboseKey get() = resources.getString(R.string.preferences_log_verbose_key)
	var logVerbose
		get() = sharedPreferences.getBoolean(logVerboseKey, false)
		set(value) { sharedPreferences.edit().putBoolean(logVerboseKey, value).apply() }

	val swapCrossMoonKey get() = resources.getString(R.string.preferences_swap_cross_moon_key)
	var swapCrossMoon
		get() = sharedPreferences.getBoolean(swapCrossMoonKey, false)
		set(value) { sharedPreferences.edit().putBoolean(swapCrossMoonKey, value).apply() }

	val resolutionKey get() = resources.getString(R.string.preferences_resolution_key)
	var resolution
		get() = sharedPreferences.getString(resolutionKey, resolutionDefault.value)?.let { value ->
			Resolution.values().firstOrNull { it.value == value }
		} ?: resolutionDefault
		set(value) { sharedPreferences.edit().putString(resolutionKey, value.value).apply() }

	val fpsKey get() = resources.getString(R.string.preferences_fps_key)
	var fps
		get() = sharedPreferences.getString(fpsKey, fpsDefault.value)?.let { value ->
			FPS.values().firstOrNull { it.value == value }
		}  ?: fpsDefault
		set(value) { sharedPreferences.edit().putString(fpsKey, value.value).apply() }

	fun validateBitrate(bitrate: Int) = max(2000, min(50000, bitrate))
	val bitrateKey get() = resources.getString(R.string.preferences_bitrate_key)
	var bitrate
		get() = sharedPreferences.getInt(bitrateKey, 0).let { if(it == 0) null else validateBitrate(it) }
		set(value) { sharedPreferences.edit().putInt(bitrateKey, if(value != null) validateBitrate(value) else 0).apply() }
	val bitrateAuto get() = videoProfileDefaultBitrate.bitrate
	private val _bitrateAutoFlow by lazy { MutableStateFlow(bitrateAuto) }
	val bitrateAutoFlow: StateFlow<Int> get() = _bitrateAutoFlow.asStateFlow()

	val updateCheckEnabledKey get() = resources.getString(R.string.preferences_update_check_enabled_key)
	/** Look for a newer release on GitHub when the app is opened */
	var updateCheckEnabled
		get() = sharedPreferences.getBoolean(updateCheckEnabledKey, true)
		set(value) { sharedPreferences.edit().putBoolean(updateCheckEnabledKey, value).apply() }

	/** Not a setting: when the last check happened and which version the user chose to skip */
	var updateLastCheckMs
		get() = sharedPreferences.getLong("update_last_check_ms", 0L)
		set(value) { sharedPreferences.edit().putLong("update_last_check_ms", value).apply() }
	var updateSkippedVersion
		get() = sharedPreferences.getString("update_skipped_version", null)
		set(value) { sharedPreferences.edit().putString("update_skipped_version", value).apply() }

	val backgroundGraceKey get() = resources.getString(R.string.preferences_background_grace_key)
	/** How long a stream is kept while the app is in the background, in seconds */
	var backgroundGraceSeconds
		get() = sharedPreferences.getString(backgroundGraceKey, "30")?.toIntOrNull() ?: 30
		set(value) { sharedPreferences.edit().putString(backgroundGraceKey, value.toString()).apply() }

	val streamTimeoutKey get() = resources.getString(R.string.preferences_stream_timeout_key)
	/** How long nothing may be received from the console before the connection counts as lost, in seconds. 0 = never. */
	var streamTimeoutSeconds
		get() = sharedPreferences.getString(streamTimeoutKey, "5")?.toIntOrNull() ?: 5
		set(value) { sharedPreferences.edit().putString(streamTimeoutKey, value.toString()).apply() }

	val codecKey get() = resources.getString(R.string.preferences_codec_key)
	var codec
		get() = sharedPreferences.getString(codecKey, codecDefault.value)?.let { value ->
			Codec.values().firstOrNull { it.value == value }
		}  ?: codecDefault
		set(value) { sharedPreferences.edit().putString(codecKey, value.value).apply() }

	private val videoProfileDefaultBitrate get() = ConnectVideoProfile.preset(resolution.preset, fps.preset, codec.codec)
	val videoProfile get() = videoProfileDefaultBitrate.let {
		val bitrate = bitrate
		if(bitrate == null)
			it
		else
			it.copy(bitrate = bitrate)
	}.let {
		// HDR can come from imported settings, never use it where it can't work
		if(it.codec == com.metallic.chiaki.lib.Codec.CODEC_H265_HDR && !(HdrSupport.isDisplayHdrCapable(appContext) && HdrSupport.isHevcMain10DecoderAvailable()))
			it.copy(codec = com.metallic.chiaki.lib.Codec.CODEC_H265)
		else
			it
	}
}