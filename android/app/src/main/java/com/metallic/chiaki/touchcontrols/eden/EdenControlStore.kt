// SPDX-FileCopyrightText: Copyright 2025 Eden Emulator Project
// SPDX-License-Identifier: GPL-3.0-or-later

package com.metallic.chiaki.touchcontrols.eden

import android.content.Context
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi

@JsonClass(generateAdapter = true)
data class StoredControl(val id: String, val enabled: Boolean, val posX: Double, val posY: Double, val scale: Float)

@JsonClass(generateAdapter = true)
data class StoredLayout(val controls: List<StoredControl>)

/** Persists the user's layout. Controls missing from storage (e.g. added by an update) get their defaults. */
class EdenControlStore(context: Context)
{
	companion object
	{
		private const val FILE = "EDEN_LAYOUT"
		private const val KEY = "layout"
		private const val KEY_PORTRAIT = "layout_portrait"
		private val adapter get() = Moshi.Builder().build().adapter(StoredLayout::class.java)

		fun encode(layout: List<EdenControlData>): String =
			adapter.toJson(StoredLayout(layout.map { StoredControl(it.id, it.enabled, it.posX, it.posY, it.scale) }))

		fun decode(json: String?, safeW: Int, safeH: Int, unit: Int, portrait: Boolean = false): MutableList<EdenControlData>
		{
			val stored = try { json?.let { adapter.fromJson(it) }?.controls.orEmpty() } catch(e: Exception) { emptyList() }
				.associateBy { it.id }
			return EdenControlDef.values().map { def ->
				stored[def.id]?.let {
					EdenControlData(def.id, it.enabled, it.posX.coerceIn(0.0, 1.0), it.posY.coerceIn(0.0, 1.0),
						EdenControlData.clampScale(it.scale))
				} ?: def.toControlData(safeW, safeH, unit, portrait)
			}.toMutableList()
		}
	}

	private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

	private fun key(portrait: Boolean) = if(portrait) KEY_PORTRAIT else KEY

	/** Portrait and landscape keep separate layouts: one can't be stretched into the other. */
	fun load(portrait: Boolean, safeW: Int, safeH: Int, unit: Int) =
		decode(prefs.getString(key(portrait), null), safeW, safeH, unit, portrait)

	fun save(portrait: Boolean, layout: List<EdenControlData>)
	{
		prefs.edit().putString(key(portrait), encode(layout)).apply()
	}

	/** Forgets both saved arrangements. Macros live in their own file and are kept. */
	fun resetAll()
	{
		prefs.edit().remove(KEY).remove(KEY_PORTRAIT).apply()
	}
}
