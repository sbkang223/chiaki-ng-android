// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.psn

import com.metallic.chiaki.common.ext.applySystemBarsPadding
import android.annotation.SuppressLint
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.metallic.chiaki.R
import com.metallic.chiaki.lib.PsnNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shows the PSN login page and completes the login when it redirects with the authorization code. */
class PsnLoginActivity: AppCompatActivity()
{
	private lateinit var webView: WebView
	private var handled = false

	@SuppressLint("SetJavaScriptEnabled")
	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
		title = getString(R.string.psn_login_title)

		// start without a previous PSN web session so the account can be switched
		CookieManager.getInstance().removeAllCookies(null)

		webView = WebView(this)
		webView.settings.javaScriptEnabled = true
		webView.settings.domStorageEnabled = true
		webView.webViewClient = object: WebViewClient()
		{
			override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean
			{
				val url = request.url
				if(url.toString().startsWith(PsnAccount.REDIRECT_PAGE))
				{
					onRedirect(url)
					return true
				}
				return false
			}
		}
		setContentView(webView)
		webView.applySystemBarsPadding()

		val duid = PsnNative.generateDuid()
		if(duid == null)
		{
			Toast.makeText(this, R.string.psn_login_failed, Toast.LENGTH_LONG).show()
			finish()
			return
		}
		webView.loadUrl(PsnAccount.loginUrl(duid))
	}

	private fun onRedirect(url: Uri)
	{
		if(handled)
			return
		handled = true
		val code = url.getQueryParameter("code")
		if(code.isNullOrEmpty())
		{
			Toast.makeText(this, R.string.psn_login_failed, Toast.LENGTH_LONG).show()
			finish()
			return
		}
		lifecycleScope.launch {
			val result = withContext(Dispatchers.IO) { runCatching { PsnAccount.get(this@PsnLoginActivity).login(code) } }
			if(result.isSuccess)
			{
				setResult(RESULT_OK)
				Toast.makeText(this@PsnLoginActivity, R.string.psn_login_success, Toast.LENGTH_SHORT).show()
			}
			else
				Toast.makeText(this@PsnLoginActivity, getString(R.string.psn_login_failed) + ": " + result.exceptionOrNull()?.message, Toast.LENGTH_LONG).show()
			finish()
		}
	}

	override fun onDestroy()
	{
		webView.destroy()
		super.onDestroy()
	}
}
