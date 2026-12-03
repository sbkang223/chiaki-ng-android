// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.update

import org.junit.Assert.*
import org.junit.Test

class AppVersionTest
{
	private fun v(s: String) = AppVersion.parse(s)!!

	@Test
	fun parsesTagsAndNames()
	{
		assertEquals(v("1.10.1-rc2"), v("android-v1.10.1-rc2"))
		assertEquals(v("1.10.1"), v("v1.10.1"))
		assertEquals("1.10.1-dev", v("1.10.1-dev").toString())
		assertNull(AppVersion.parse("weekly-canary-release-abc"))
		assertNull(AppVersion.parse("1.10"))
		assertNull(AppVersion.parse("1.10.1-beta"))
		assertNull(AppVersion.parse("1.10.1-rc0"))
	}

	@Test
	fun ordersDevRcFinal()
	{
		assertTrue(v("1.10.1-dev") < v("1.10.1-rc1"))
		assertTrue(v("1.10.1-rc1") < v("1.10.1-rc2"))
		assertTrue(v("1.10.1-rc9") < v("1.10.1-rc10"))
		assertTrue(v("1.10.1-rc10") < v("1.10.1"))
		assertTrue(v("1.10.1") < v("1.10.2-dev"))
		assertTrue(v("1.10.9") < v("1.11.0-rc1"))
		assertTrue(v("1.99.99") < v("2.0.0-dev"))
	}

	@Test
	fun versionCodeMatchesGradleFormula()
	{
		// the same numbers app/build.gradle computes
		assertEquals(1_100_102, v("1.10.1-rc2").versionCode)
		assertEquals(1_100_199, v("1.10.1").versionCode)
		assertEquals(1_100_100, v("1.10.1-dev").versionCode)
		assertTrue(v("1.10.1-dev").versionCode > 12) // above the versionCode of the builds that were installed before this scheme
	}
}
