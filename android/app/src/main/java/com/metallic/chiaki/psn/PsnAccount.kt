// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.psn

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * PSN login for remote play over the internet. Mirrors gui/src/psntoken.cpp and gui/src/psnaccountid.cpp
 * of the desktop app, including the OAuth client that the official remote play app uses.
 *
 * Tokens are kept in a file excluded from backups. All network functions block and must not be
 * called from the main thread.
 */
class PsnAccount private constructor(context: Context)
{
	companion object
	{
		private const val CLIENT_ID = "ba495a24-818c-472b-b12d-ff231c1b5745"
		private const val CLIENT_SECRET = "mvaiZkRsAsI1IBkY"
		private const val TOKEN_URL = "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/token"
		const val REDIRECT_PAGE = "https://remoteplay.dl.playstation.net/remoteplay/redirect"
		private const val SCOPE = "psn:clientapp referenceDataService:countryConfig.read pushNotification:webSocket.desktop.connect sessionManager:remotePlaySession.system.update"
		private const val EXPIRY_MARGIN_MS = 60_000L

		@Volatile private var instance: PsnAccount? = null

		fun get(context: Context): PsnAccount =
			instance ?: synchronized(this) { instance ?: PsnAccount(context.applicationContext).also { instance = it } }

		fun loginUrl(duid: String) =
			"https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/authorize?service_entity=urn:service-entity:psn&response_type=code" +
			"&client_id=$CLIENT_ID&redirect_uri=$REDIRECT_PAGE&scope=$SCOPE&request_locale=en_US&ui=pr&service_logo=ps&layout_type=popup" +
			"&smcid=remoteplay&prompt=always&PlatformPrivacyWs1=minimal&duid=$duid&"
	}

	class AuthException(message: String, val unauthorized: Boolean): Exception(message)

	private val file = File(context.noBackupFilesDir, "psn_account.json")
	// `lock` only guards the fields below and is never held during network calls (the UI thread reads the state).
	// `networkLock` serializes login/refresh.
	private val lock = Any()
	private val networkLock = Any()

	private var accessToken: String? = null
	private var refreshToken: String? = null
	private var expiryMs = 0L
	private var accountId: ByteArray? = null

	private val appContext = context

	init { load() }

	val isLoggedIn get() = synchronized(lock) { refreshToken != null && accountId != null }
	val psnAccountId get() = synchronized(lock) { accountId }

	private fun load()
	{
		try
		{
			if(!file.exists())
				return
			val o = JSONObject(file.readText())
			accessToken = o.optString("access_token").ifEmpty { null }
			refreshToken = o.optString("refresh_token").ifEmpty { null }
			expiryMs = o.optLong("expiry_ms", 0L)
			accountId = o.optString("account_id").ifEmpty { null }?.let { Base64.decode(it, Base64.NO_WRAP) }
		}
		catch(e: Exception) {}
	}

	private fun save()
	{
		val o = JSONObject()
		o.put("access_token", accessToken ?: "")
		o.put("refresh_token", refreshToken ?: "")
		o.put("expiry_ms", expiryMs)
		o.put("account_id", accountId?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: "")
		file.writeText(o.toString())
	}

	fun logout()
	{
		synchronized(lock) {
			accessToken = null
			refreshToken = null
			expiryMs = 0L
			accountId = null
			file.delete()
		}
	}

	private fun basicAuth() = "Basic " + Base64.encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray(), Base64.NO_WRAP)

	private fun request(url: String, method: String, body: String?): JSONObject
	{
		val c = URL(url).openConnection() as HttpURLConnection
		try
		{
			c.requestMethod = method
			c.connectTimeout = 10_000
			c.readTimeout = 15_000
			c.setRequestProperty("Authorization", basicAuth())
			if(body != null)
			{
				c.doOutput = true
				c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
				c.outputStream.use { it.write(body.toByteArray()) }
			}
			else
				c.setRequestProperty("Accept", "application/json")
			val code = c.responseCode
			if(code !in 200..299)
				throw AuthException("PSN returned HTTP $code", code == 400 || code == 401)
			return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
		}
		finally
		{
			c.disconnect()
		}
	}

	private fun applyTokenResponse(o: JSONObject)
	{
		synchronized(lock) {
			accessToken = o.getString("access_token")
			refreshToken = o.getString("refresh_token")
			expiryMs = System.currentTimeMillis() + o.getLong("expires_in") * 1000L
		}
	}

	/** Completes the login with the `code` of the redirect URL. */
	fun login(code: String)
	{
		synchronized(networkLock) {
			CaBundle.setup(appContext)
			applyTokenResponse(request(TOKEN_URL, "POST", "grant_type=authorization_code&code=$code&scope=$SCOPE&redirect_uri=$REDIRECT_PAGE&"))
			val token = synchronized(lock) { accessToken }
			val user = request("$TOKEN_URL/$token", "GET", null)
			val userId = user.getString("user_id").toLong()
			synchronized(lock) {
				accountId = ByteArray(8) { i -> ((userId shr (8 * i)) and 0xff).toByte() } // little endian
				save()
			}
		}
	}

	/**
	 * @return a valid access token, refreshed if necessary, or null if there is no login (any more)
	 */
	fun validAccessToken(): String?
	{
		synchronized(networkLock) {
			CaBundle.setup(appContext) // also makes sure the native HTTPS code has its CA bundle before it is used
			val (refresh, token, expiry) = synchronized(lock) { Triple(refreshToken, accessToken, expiryMs) }
			if(refresh == null)
				return null
			if(token != null && System.currentTimeMillis() + EXPIRY_MARGIN_MS < expiry)
				return token
			try
			{
				applyTokenResponse(request(TOKEN_URL, "POST", "grant_type=refresh_token&refresh_token=$refresh&scope=$SCOPE&redirect_uri=$REDIRECT_PAGE&"))
				synchronized(lock) {
					save()
					return accessToken
				}
			}
			catch(e: AuthException)
			{
				// Only an explicit rejection means the login is gone, not e.g. a network error
				if(e.unauthorized)
					logout()
				return null
			}
			catch(e: Exception)
			{
				return null
			}
		}
	}
}
