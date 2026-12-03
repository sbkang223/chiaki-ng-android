// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.psn

import android.content.Context
import android.util.Base64
import android.util.Log
import java.io.File
import java.security.KeyStore
import java.security.cert.X509Certificate

/**
 * The native HTTPS code (libcurl + OpenSSL) has no CA bundle on Android, and the system's certificate
 * directory cannot be used by OpenSSL. This writes the system trust store as one PEM file to the location
 * that libcurl was compiled to use (CURL_CA_BUNDLE in third-party/CMakeLists.txt).
 */
object CaBundle
{
	private const val TAG = "CaBundle"
	private const val EXPECTED_PATH = "/data/data/com.metallic.chiaki/no_backup/cacert.pem"
	private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

	@Volatile private var done = false

	@Synchronized
	fun setup(context: Context)
	{
		if(done)
			return
		try
		{
			val file = File(context.noBackupFilesDir, "cacert.pem")
			if(!file.exists() || System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS)
				write(file)
			if(file.canonicalPath != File(EXPECTED_PATH).canonicalPath)
			{
				// e.g. a secondary Android user: /data/user/N/... instead of user 0
				Log.e(TAG, "CA bundle is at ${file.canonicalPath}, but libcurl expects it at $EXPECTED_PATH")
				return
			}
			done = true
		}
		catch(e: Exception)
		{
			Log.e(TAG, "Failed to set up CA bundle", e)
		}
	}

	private fun write(file: File)
	{
		val store = KeyStore.getInstance("AndroidCAStore")
		store.load(null)
		val tmp = File(file.parentFile, file.name + ".tmp")
		var count = 0
		tmp.bufferedWriter().use { out ->
			for(alias in store.aliases())
			{
				val cert = store.getCertificate(alias) as? X509Certificate ?: continue
				out.write("-----BEGIN CERTIFICATE-----\n")
				out.write(Base64.encodeToString(cert.encoded, Base64.NO_WRAP).chunked(64).joinToString("\n"))
				out.write("\n-----END CERTIFICATE-----\n")
				count++
			}
		}
		if(count == 0)
			throw IllegalStateException("no certificates found")
		if(!tmp.renameTo(file))
			throw java.io.IOException("could not move the CA bundle into place")
		Log.i(TAG, "Wrote $count CA certificates")
	}
}
