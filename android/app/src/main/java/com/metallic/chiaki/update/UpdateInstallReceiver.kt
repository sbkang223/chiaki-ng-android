// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.metallic.chiaki.R

/** Receives the result of the update session started by [UpdateManager.downloadAndInstall]. */
class UpdateInstallReceiver: BroadcastReceiver()
{
	override fun onReceive(context: Context, intent: Intent)
	{
		val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
		val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
		Log.i("UpdateInstall", "status=$status message=$message")
		when(status)
		{
			PackageInstaller.STATUS_PENDING_USER_ACTION ->
			{
				// the system needs a confirmation (first update, or "install unknown apps" not allowed yet)
				val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
				if(confirm != null)
					context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
			}
			PackageInstaller.STATUS_SUCCESS -> {} // the app is restarted by the system
			PackageInstaller.STATUS_FAILURE_ABORTED -> {} // the user declined
			else -> Toast.makeText(context, context.getString(R.string.update_install_failed, message ?: status.toString()), Toast.LENGTH_LONG).show()
		}
	}
}
