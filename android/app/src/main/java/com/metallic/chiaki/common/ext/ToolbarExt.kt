// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common.ext

import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar

/**
 * Uses [toolbar] as the action bar with a back arrow and the given title.
 */
fun AppCompatActivity.setupBackToolbar(toolbar: MaterialToolbar, title: CharSequence)
{
	setSupportActionBar(toolbar)
	supportActionBar?.apply {
		setDisplayHomeAsUpEnabled(true)
		this.title = title
	}
	toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
}
