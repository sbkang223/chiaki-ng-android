// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import com.metallic.chiaki.BuildConfig
import org.json.JSONArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A GitHub release of this app that has an APK. */
data class UpdateRelease(
	val version: AppVersion,
	val tag: String,
	val apkName: String,
	val apkUrl: String,
	val apkSize: Long,
	/** hex SHA-256 as published by GitHub for the asset, if it provides one */
	val sha256: String?)

/**
 * Looks for a newer release on GitHub and installs it.
 *
 * Nothing needs to be trusted about the download itself: Android only installs an APK as an update when it is
 * signed with the same key as the installed app. The SHA-256 published by GitHub is checked on top of that.
 */
object UpdateManager
{
	private const val TAG = "UpdateManager"

	/** Releases are published here by .github/workflows/build-android.yml */
	const val REPO = "sbkang223/chiaki-ng-android"

	/**
	 * The first release whose versionCode follows the tag. Older releases all have versionCode 12, which Android
	 * refuses to install as an update, so they are never offered.
	 */
	private val FIRST_UPDATABLE = AppVersion(1, 10, 1, 3, false)

	private const val CONNECT_TIMEOUT_MS = 10_000
	private const val READ_TIMEOUT_MS = 20_000
	const val ACTION_INSTALL_RESULT = "com.metallic.chiaki.update.INSTALL_RESULT"

	val currentVersion: AppVersion? get() = AppVersion.parse(BuildConfig.VERSION_NAME)

	/** Local builds are never nagged automatically, a release would always look newer. */
	val isDevBuild: Boolean get() = currentVersion?.dev ?: true

	private fun open(url: String, accept: String): HttpURLConnection
	{
		val c = URL(url).openConnection() as HttpURLConnection
		c.connectTimeout = CONNECT_TIMEOUT_MS
		c.readTimeout = READ_TIMEOUT_MS
		c.instanceFollowRedirects = true
		c.setRequestProperty("Accept", accept)
		c.setRequestProperty("User-Agent", "chiaki-ng-android-updater")
		return c
	}

	/**
	 * Blocking. @return the newest release (pre-releases included), or null when there is none.
	 * @throws IOException when GitHub can't be reached
	 */
	fun fetchLatest(): UpdateRelease?
	{
		val c = open("https://api.github.com/repos/$REPO/releases?per_page=20", "application/vnd.github+json")
		try
		{
			if(c.responseCode != 200)
				throw IOException("GitHub answered ${c.responseCode}")
			return parseLatest(c.inputStream.bufferedReader().use { it.readText() })
		}
		finally
		{
			c.disconnect()
		}
	}

	internal fun parseLatest(json: String): UpdateRelease?
	{
		val releases = JSONArray(json)
		var best: UpdateRelease? = null
		for(i in 0 until releases.length())
		{
			val r = releases.getJSONObject(i)
			if(r.optBoolean("draft"))
				continue
			val tag = r.optString("tag_name")
			val version = AppVersion.parse(tag) ?: continue
			if(version < FIRST_UPDATABLE)
				continue
			if(tag.startsWith("android-").not())
				continue // only this app's releases, the repository carries the upstream tags as well
			val assets = r.optJSONArray("assets") ?: continue
			for(j in 0 until assets.length())
			{
				val a = assets.getJSONObject(j)
				val name = a.optString("name")
				if(!name.endsWith(".apk"))
					continue
				val digest = a.optString("digest").removePrefix("sha256:").takeIf { it.length == 64 }
				val candidate = UpdateRelease(version, tag, name, a.getString("browser_download_url"), a.optLong("size", -1), digest)
				if(best == null || version > best.version)
					best = candidate
				break
			}
		}
		return best
	}

	fun isNewer(release: UpdateRelease): Boolean
	{
		val current = currentVersion ?: return false
		return release.version > current
	}

	/**
	 * Blocking. Streams the APK into a [PackageInstaller] session and commits it; the result is reported to
	 * [UpdateInstallReceiver]. When the app is the installer of record Android 12+ installs without asking again.
	 *
	 * @param onProgress downloaded bytes, total bytes (or -1)
	 * @throws IOException when the download fails or its checksum does not match
	 */
	fun downloadAndInstall(context: Context, release: UpdateRelease, onProgress: (Long, Long) -> Unit)
	{
		val installer = context.packageManager.packageInstaller
		val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
		params.setAppPackageName(context.packageName)
		if(release.apkSize > 0)
			params.setSize(release.apkSize)
		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
			params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)

		val sessionId = installer.createSession(params)
		val session = installer.openSession(sessionId)
		var committed = false
		try
		{
			val digest = MessageDigest.getInstance("SHA-256")
			val c = open(release.apkUrl, "application/octet-stream")
			try
			{
				if(c.responseCode != 200)
					throw IOException("Download failed: HTTP ${c.responseCode}")
				val total = c.contentLengthLong.takeIf { it > 0 } ?: release.apkSize
				session.openWrite("update.apk", 0, total).use { out ->
					val buf = ByteArray(64 * 1024)
					var done = 0L
					var lastReport = 0L
					c.inputStream.use { input ->
						while(true)
						{
							val n = input.read(buf)
							if(n < 0)
								break
							out.write(buf, 0, n)
							digest.update(buf, 0, n)
							done += n
							if(done - lastReport >= 256 * 1024 || done == total)
							{
								lastReport = done
								onProgress(done, total)
							}
						}
					}
					if(total > 0 && done != total)
						throw IOException("Download incomplete ($done of $total bytes)")
					session.fsync(out)
				}
			}
			finally
			{
				c.disconnect()
			}

			val actual = digest.digest().joinToString("") { "%02x".format(it) }
			if(release.sha256 != null && !release.sha256.equals(actual, ignoreCase = true))
				throw IOException("Checksum mismatch, expected ${release.sha256} but got $actual")

			val intent = Intent(context, UpdateInstallReceiver::class.java).setAction(ACTION_INSTALL_RESULT)
			// the system fills in the status extras, so the PendingIntent has to be mutable
			val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
			val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
			session.commit(pending.intentSender)
			committed = true
			Log.i(TAG, "Committed update to ${release.version}")
		}
		finally
		{
			session.close()
			if(!committed)
				try { installer.abandonSession(sessionId) } catch(e: Exception) {}
		}
	}
}
