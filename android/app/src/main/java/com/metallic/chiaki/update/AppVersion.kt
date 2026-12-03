// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.update

/**
 * A version like 1.10.1 (final), 1.10.1-rc3 (release candidate) or 1.10.1-dev (local build).
 *
 * The order is dev < rc1 < rc2 < ... < final, per major.minor.patch. [versionCode] must stay in sync with
 * appVersionCode() in app/build.gradle, because Android only installs an update with a higher versionCode.
 */
data class AppVersion(val major: Int, val minor: Int, val patch: Int, val rc: Int?, val dev: Boolean): Comparable<AppVersion>
{
	companion object
	{
		private val regex = Regex("""^(?:android-)?v?(\d{1,2})\.(\d{1,2})\.(\d{1,2})(?:-rc(\d{1,2}))?(-dev)?$""")

		/** Accepts a version name or a release tag such as android-v1.10.1-rc2. null if it is none of them. */
		fun parse(text: String): AppVersion?
		{
			val m = regex.matchEntire(text.trim()) ?: return null
			val rc = m.groupValues[4].ifEmpty { null }?.toInt()
			val dev = m.groupValues[5].isNotEmpty()
			if(rc != null && (rc < 1 || rc > 98))
				return null
			if(rc != null && dev)
				return null
			return AppVersion(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), rc, dev)
		}
	}

	private val slot get() = if(dev) 0 else rc ?: 99

	val versionCode get() = major * 1_000_000 + minor * 10_000 + patch * 100 + slot

	override fun compareTo(other: AppVersion) = versionCode.compareTo(other.versionCode)

	override fun toString() = "$major.$minor.$patch" + (if(rc != null) "-rc$rc" else "") + (if(dev) "-dev" else "")
}
