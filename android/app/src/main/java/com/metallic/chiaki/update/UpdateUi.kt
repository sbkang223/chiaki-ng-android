// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.update

import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.metallic.chiaki.R
import com.metallic.chiaki.common.Preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The update dialogs. Owned by an activity, so everything stops when it goes away. */
object UpdateUi
{
	private const val AUTO_CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000

	/** Check when the app is opened, at most every few hours, and not for local builds. */
	fun autoCheck(activity: AppCompatActivity)
	{
		val prefs = Preferences(activity)
		if(!prefs.updateCheckEnabled || UpdateManager.isDevBuild)
			return
		val now = System.currentTimeMillis()
		if(now - prefs.updateLastCheckMs < AUTO_CHECK_INTERVAL_MS)
			return
		check(activity, manual = false)
	}

	/** @param manual also report "up to date" and errors, and offer versions that were skipped before */
	fun check(activity: AppCompatActivity, manual: Boolean)
	{
		val prefs = Preferences(activity)
		if(manual)
			Toast.makeText(activity, R.string.update_checking, Toast.LENGTH_SHORT).show()
		activity.lifecycleScope.launch {
			val release = try
			{
				withContext(Dispatchers.IO) { UpdateManager.fetchLatest() }
			}
			catch(e: Exception)
			{
				if(manual)
					Toast.makeText(activity, activity.getString(R.string.update_check_failed, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
				return@launch
			}
			prefs.updateLastCheckMs = System.currentTimeMillis()
			if(release == null || !UpdateManager.isNewer(release))
			{
				if(manual)
					Toast.makeText(activity, activity.getString(R.string.update_up_to_date, UpdateManager.currentVersion?.toString() ?: ""), Toast.LENGTH_LONG).show()
				return@launch
			}
			if(!manual && prefs.updateSkippedVersion == release.version.toString())
				return@launch
			if(activity.isFinishing || activity.isDestroyed)
				return@launch
			prompt(activity, prefs, release)
		}
	}

	private fun prompt(activity: AppCompatActivity, prefs: Preferences, release: UpdateRelease)
	{
		val sizeMb = if(release.apkSize > 0) " (%.1f MB)".format(release.apkSize / 1_048_576.0) else ""
		MaterialAlertDialogBuilder(activity)
			.setTitle(R.string.update_available_title)
			.setMessage(activity.getString(R.string.update_available_message, release.version.toString(), UpdateManager.currentVersion?.toString() ?: "?", sizeMb))
			.setPositiveButton(R.string.update_action_install) { _, _ -> install(activity, release) }
			.setNegativeButton(R.string.update_action_later, null)
			.setNeutralButton(R.string.update_action_skip) { _, _ -> prefs.updateSkippedVersion = release.version.toString() }
			.show()
	}

	private fun install(activity: AppCompatActivity, release: UpdateRelease)
	{
		val padding = (24 * activity.resources.displayMetrics.density).toInt()
		val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true; max = 1000 }
		val text = TextView(activity).apply { setText(R.string.update_downloading) }
		val content = LinearLayout(activity).apply {
			orientation = LinearLayout.VERTICAL
			setPadding(padding, padding / 2, padding, 0)
			addView(text, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
			addView(bar, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
		}
		val dialog = MaterialAlertDialogBuilder(activity)
			.setTitle(R.string.update_available_title)
			.setView(content)
			.setCancelable(false)
			.show()

		activity.lifecycleScope.launch {
			try
			{
				withContext(Dispatchers.IO) {
					UpdateManager.downloadAndInstall(activity, release) { done, total ->
						activity.runOnUiThread {
							if(total > 0)
							{
								bar.isIndeterminate = false
								bar.progress = (done * 1000 / total).toInt()
							}
						}
					}
				}
				text.setText(R.string.update_installing)
				bar.isIndeterminate = true
			}
			catch(e: Exception)
			{
				Toast.makeText(activity, activity.getString(R.string.update_download_failed, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
			}
			finally
			{
				// from here on the system shows its own confirmation, if it needs one
				if(!activity.isFinishing && !activity.isDestroyed)
					dialog.dismiss()
			}
		}
	}
}
