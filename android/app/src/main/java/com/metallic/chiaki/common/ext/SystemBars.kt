// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common.ext

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/**
 * From Android 15 on (targetSdk 35) apps are drawn edge-to-edge, so content would end up below the status bar
 * and navigation bar (e.g. the toolbar's menu button under the battery icon). Keeps the view clear of them.
 */
fun View.applySystemBarsPadding()
{
	val left = paddingLeft
	val top = paddingTop
	val right = paddingRight
	val bottom = paddingBottom
	ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
		val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
		v.updatePadding(left + bars.left, top + bars.top, right + bars.right, bottom + bars.bottom)
		insets
	}
	ViewCompat.requestApplyInsets(this)
}
