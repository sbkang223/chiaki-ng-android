// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki

import android.app.Application
import com.metallic.chiaki.common.Preferences

class ChiakiApplication: Application()
{
	override fun onCreate()
	{
		super.onCreate()
		// the phone's language (Korean or English) unless the user picked one in the settings
		Preferences.applyLanguage(this, Preferences(this).language)
	}
}
