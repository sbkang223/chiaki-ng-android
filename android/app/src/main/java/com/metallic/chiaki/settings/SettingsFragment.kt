// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.settings

import android.app.Activity
import android.content.Intent
import android.content.res.Resources
import android.os.Bundle
import android.text.InputType
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.preference.*
import com.metallic.chiaki.R
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.common.exportAndShareAllSettings
import com.metallic.chiaki.common.ext.viewModelFactory
import com.metallic.chiaki.common.getDatabase
import com.metallic.chiaki.common.importSettingsFromUri
import com.metallic.chiaki.psn.PsnAccount
import com.metallic.chiaki.common.HdrSupport
import com.metallic.chiaki.psn.PsnLoginActivity
import androidx.activity.result.contract.ActivityResultContracts

class DataStore(val preferences: Preferences): PreferenceDataStore()
{
	override fun getBoolean(key: String?, defValue: Boolean) = when(key)
	{
		preferences.logVerboseKey -> preferences.logVerbose
		preferences.swapCrossMoonKey -> preferences.swapCrossMoon
		preferences.rumbleEnabledKey -> preferences.rumbleEnabled
		preferences.motionEnabledKey -> preferences.motionEnabled
		preferences.buttonHapticEnabledKey -> preferences.buttonHapticEnabled
		preferences.hideControlsWithGamepadKey -> preferences.hideControlsWithGamepad
		preferences.sleepOnExitKey -> preferences.sleepOnExit
		preferences.idrOnFecFailureKey -> preferences.idrOnFecFailure
		preferences.consoleKeyboardKey -> preferences.consoleKeyboard
		preferences.pipEnabledKey -> preferences.pipEnabled
		preferences.edenSnapToGridKey -> preferences.edenSnapToGrid
		preferences.edenDpadSlideKey -> preferences.edenDpadSlide
		preferences.edenRelStickCenterKey -> preferences.edenRelStickCenter
		else -> defValue
	}

	override fun getInt(key: String?, defValue: Int) = when(key)
	{
		preferences.edenScaleKey -> preferences.edenScale
		preferences.edenOpacityKey -> preferences.edenOpacity
		preferences.edenGridSizeKey -> preferences.edenGridSize
		else -> defValue
	}

	override fun putInt(key: String?, value: Int)
	{
		when(key)
		{
			preferences.edenScaleKey -> preferences.edenScale = value
			preferences.edenOpacityKey -> preferences.edenOpacity = value
			preferences.edenGridSizeKey -> preferences.edenGridSize = value
		}
	}

	override fun putBoolean(key: String?, value: Boolean)
	{
		when(key)
		{
			preferences.logVerboseKey -> preferences.logVerbose = value
			preferences.swapCrossMoonKey -> preferences.swapCrossMoon = value
			preferences.rumbleEnabledKey -> preferences.rumbleEnabled = value
			preferences.motionEnabledKey -> preferences.motionEnabled = value
			preferences.buttonHapticEnabledKey -> preferences.buttonHapticEnabled = value
			preferences.hideControlsWithGamepadKey -> preferences.hideControlsWithGamepad = value
			preferences.sleepOnExitKey -> preferences.sleepOnExit = value
			preferences.idrOnFecFailureKey -> preferences.idrOnFecFailure = value
			preferences.consoleKeyboardKey -> preferences.consoleKeyboard = value
			preferences.pipEnabledKey -> preferences.pipEnabled = value
			preferences.edenSnapToGridKey -> preferences.edenSnapToGrid = value
			preferences.edenDpadSlideKey -> preferences.edenDpadSlide = value
			preferences.edenRelStickCenterKey -> preferences.edenRelStickCenter = value
		}
	}

	override fun getString(key: String, defValue: String?) = when(key)
	{
		preferences.resolutionKey -> preferences.resolution.value
		preferences.fpsKey -> preferences.fps.value
		preferences.bitrateKey -> preferences.bitrate?.toString() ?: ""
		preferences.codecKey -> preferences.codec.value
		preferences.onScreenControlsStyleKey -> preferences.onScreenControlsStyle.value
		preferences.videoAlignmentKey -> preferences.videoAlignment.value
		preferences.languageKey -> preferences.language
		preferences.backgroundGraceKey -> preferences.backgroundGraceSeconds.toString()
		preferences.streamTimeoutKey -> preferences.streamTimeoutSeconds.toString()
		preferences.packetLossMaxKey -> preferences.packetLossMaxPercent.toString()
		else -> defValue
	}

	override fun putString(key: String, value: String?)
	{
		when(key)
		{
			preferences.resolutionKey ->
			{
				val resolution = Preferences.Resolution.values().firstOrNull { it.value == value } ?: return
				preferences.resolution = resolution
			}
			preferences.fpsKey ->
			{
				val fps = Preferences.FPS.values().firstOrNull { it.value == value } ?: return
				preferences.fps = fps
			}
			preferences.bitrateKey -> preferences.bitrate = value?.toIntOrNull()
			preferences.languageKey ->
			{
				val language = Preferences.LANGUAGES.firstOrNull { it == value } ?: return
				preferences.language = language
				// recreates the visible activities in the new language
				preferences.applyLanguage()
			}
			preferences.videoAlignmentKey -> preferences.videoAlignment = Preferences.VideoAlignment.values().firstOrNull { it.value == value } ?: return
			preferences.onScreenControlsStyleKey ->
			{
				val style = Preferences.onScreenControlsStyleAll.firstOrNull { it.value == value } ?: return
				preferences.onScreenControlsStyle = style
			}
			preferences.codecKey ->
			{
				val codec = Preferences.Codec.values().firstOrNull { it.value == value } ?: return
				preferences.codec = codec
			}
			preferences.backgroundGraceKey -> preferences.backgroundGraceSeconds = value?.toIntOrNull() ?: return
			preferences.streamTimeoutKey -> preferences.streamTimeoutSeconds = value?.toIntOrNull() ?: return
			preferences.packetLossMaxKey -> preferences.packetLossMaxPercent = value?.toIntOrNull() ?: return
		}
	}
}

class SettingsFragment: PreferenceFragmentCompat(), TitleFragment
{
	companion object
	{
		private const val PICK_SETTINGS_JSON_REQUEST = 1
	}

	private var psnLoginLauncher: androidx.activity.result.ActivityResultLauncher<Intent>? = null

	override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?)
	{
		val context = context ?: return

		val viewModel = ViewModelProvider(this, viewModelFactory { SettingsViewModel(getDatabase(context), Preferences(context)) })
			.get(SettingsViewModel::class.java)

		val preferences = viewModel.preferences
		preferenceManager.preferenceDataStore = DataStore(preferences)
		setPreferencesFromResource(R.xml.preferences, rootKey)

		// Picture-in-picture needs Android 8 and a device that supports it
		if(android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O
			|| !context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE))
			preferenceScreen.findPreference<Preference>(getString(R.string.preferences_pip_key))?.isVisible = false

		preferenceScreen.findPreference<ListPreference>(getString(R.string.preferences_language_key))?.let {
			// language names are always shown in their own language
			it.entryValues = Preferences.LANGUAGES.toTypedArray()
			it.entries = arrayOf("English", "한국어")
		}

		preferenceScreen.findPreference<ListPreference>(getString(R.string.preferences_resolution_key))?.let {
			it.entryValues = Preferences.resolutionAll.map { res -> res.value }.toTypedArray()
			it.entries = Preferences.resolutionAll.map { res -> getString(res.title) }.toTypedArray()
		}

		preferenceScreen.findPreference<ListPreference>(getString(R.string.preferences_fps_key))?.let {
			it.entryValues = Preferences.fpsAll.map { fps -> fps.value }.toTypedArray()
			it.entries = Preferences.fpsAll.map { fps -> getString(fps.title) }.toTypedArray()
		}

		val bitratePreference = preferenceScreen.findPreference<EditTextPreference>(getString(R.string.preferences_bitrate_key))
		val bitrateSummaryProvider = Preference.SummaryProvider<EditTextPreference> {
			preferences.bitrate?.toString() ?: getString(R.string.preferences_bitrate_auto, preferences.bitrateAuto)
		}
		bitratePreference?.let {
			it.summaryProvider = bitrateSummaryProvider
			it.setOnBindEditTextListener { editText ->
				editText.hint = getString(R.string.preferences_bitrate_auto, preferences.bitrateAuto)
				editText.inputType = InputType.TYPE_CLASS_NUMBER
				editText.setText(preferences.bitrate?.toString() ?: "")
			}
		}
		viewModel.bitrateAuto.observe(this, Observer {
			bitratePreference?.summaryProvider = bitrateSummaryProvider
		})

		preferenceScreen.findPreference<ListPreference>(getString(R.string.preferences_video_alignment_key))?.let {
			it.entryValues = Preferences.VideoAlignment.values().map { a -> a.value }.toTypedArray()
			it.entries = Preferences.VideoAlignment.values().map { a -> getString(a.title) }.toTypedArray()
		}

		val edenCategory = preferenceScreen.findPreference<PreferenceCategory>("category_eden")
		edenCategory?.isVisible = preferences.onScreenControlsStyle == Preferences.OnScreenControlsStyle.EDEN
		preferenceScreen.findPreference<ListPreference>(getString(R.string.preferences_on_screen_controls_style_key))?.let {
			it.entryValues = Preferences.onScreenControlsStyleAll.map { style -> style.value }.toTypedArray()
			it.entries = Preferences.onScreenControlsStyleAll.map { style -> getString(style.title) }.toTypedArray()
			it.setOnPreferenceChangeListener { _, newValue ->
				edenCategory?.isVisible = newValue == Preferences.OnScreenControlsStyle.EDEN.value
				true
			}
		}
		preferenceScreen.findPreference<Preference>(getString(R.string.preferences_eden_reset_layout_key))?.setOnPreferenceClickListener {
			com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
				.setMessage(R.string.eden_reset_layout_confirm)
				.setPositiveButton(R.string.eden_reset_layout) { _, _ -> com.metallic.chiaki.touchcontrols.eden.EdenControlStore(context).resetAll() }
				.setNegativeButton(android.R.string.cancel, null)
				.show()
			true
		}

		preferenceScreen.findPreference<ListPreference>(getString(R.string.preferences_codec_key))?.let {
			// HDR is only offered if the display can show it
			val codecs = Preferences.codecAll.filter { codec -> codec != Preferences.Codec.CODEC_H265_HDR || HdrSupport.isDisplayHdrCapable(context) }
			it.entryValues = codecs.map { codec -> codec.value }.toTypedArray()
			it.entries = codecs.map { codec -> getString(codec.title) }.toTypedArray()
		}

		fun secondsList(key: Int, values: List<Int>, allowNever: Boolean)
		{
			preferenceScreen.findPreference<ListPreference>(getString(key))?.let {
				it.entryValues = values.map { v -> v.toString() }.toTypedArray()
				it.entries = values.map { v -> if(v == 0 && allowNever) getString(R.string.preferences_seconds_never) else getString(R.string.preferences_seconds_format, v) }.toTypedArray()
			}
		}
		secondsList(R.string.preferences_background_grace_key, listOf(0, 10, 30, 60, 120), false)
		secondsList(R.string.preferences_stream_timeout_key, listOf(3, 5, 10, 20, 0), true)
		preferenceScreen.findPreference<ListPreference>(getString(R.string.preferences_packet_loss_max_key))?.let {
			val values = listOf(0, 2, 5, 10, 20)
			it.entryValues = values.map { v -> v.toString() }.toTypedArray()
			it.entries = values.map { v -> if(v == 0) getString(R.string.preferences_seconds_never) else "$v %" }.toTypedArray()
		}

		val registeredHostsPreference = preferenceScreen.findPreference<Preference>("registered_hosts")
		viewModel.registeredHostsCount.observe(this, Observer {
			registeredHostsPreference?.summary = getString(R.string.preferences_registered_hosts_summary, it)
		})

		val psnPreference = preferenceScreen.findPreference<Preference>("psn_account")
		fun updatePsnPreference()
		{
			psnPreference?.setSummary(if(PsnAccount.get(context).isLoggedIn) R.string.preferences_psn_logged_in else R.string.preferences_psn_logged_out)
		}
		updatePsnPreference()
		psnLoginLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { updatePsnPreference() }
		psnPreference?.setOnPreferenceClickListener {
			val account = PsnAccount.get(context)
			if(account.isLoggedIn)
			{
				account.logout()
				updatePsnPreference()
			}
			else
				psnLoginLauncher?.launch(Intent(context, PsnLoginActivity::class.java))
			true
		}

		preferenceScreen.findPreference<Preference>(getString(R.string.preferences_export_settings_key))?.setOnPreferenceClickListener { exportSettings(); true }
		preferenceScreen.findPreference<Preference>(getString(R.string.preferences_import_settings_key))?.setOnPreferenceClickListener { importSettings(); true }
	}

	override fun getTitle(resources: Resources): String = resources.getString(R.string.title_settings)

	private fun exportSettings()
	{
		val activity = activity ?: return
		exportAndShareAllSettings(activity, lifecycleScope)
	}

	private fun importSettings()
	{
		val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
			addCategory(Intent.CATEGORY_OPENABLE)
			type = "application/json"
		}
		startActivityForResult(intent, PICK_SETTINGS_JSON_REQUEST)
	}

	override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?)
	{
		if(requestCode == PICK_SETTINGS_JSON_REQUEST && resultCode == Activity.RESULT_OK)
		{
			val activity = activity ?: return
			data?.data?.also {
				importSettingsFromUri(activity, it, lifecycleScope)
			}
		}
	}
}
