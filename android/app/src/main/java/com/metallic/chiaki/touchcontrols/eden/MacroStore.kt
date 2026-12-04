// SPDX-FileCopyrightText: Copyright 2025 Eden Emulator Project
// SPDX-License-Identifier: GPL-3.0-or-later

package com.metallic.chiaki.touchcontrols.eden

import android.content.Context
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types

@JsonClass(generateAdapter = true)
data class StoredStep(val buttons: Int, val delayMs: Int, val holdMs: Int)

@JsonClass(generateAdapter = true)
data class StoredMacro(val id: String, val name: String, val repeatWhileHeld: Boolean, val steps: List<StoredStep>)

/** Persists the six macros and the physical-button bindings. */
class MacroStore(context: Context)
{
	companion object
	{
		private const val FILE = "EDEN_MACRO"
		private const val MACROS = "macros"
		private const val BINDINGS = "bindings"
		private val moshi = Moshi.Builder().build()
		private val macroAdapter get() = moshi.adapter<List<StoredMacro>>(Types.newParameterizedType(List::class.java, StoredMacro::class.java))
		private val bindingAdapter get() = moshi.adapter<Map<String, String>>(Types.newParameterizedType(Map::class.java, String::class.java, String::class.java))

		fun encodeMacros(macros: Collection<Macro>): String = macroAdapter.toJson(macros.map { m ->
			StoredMacro(m.id, m.name, m.repeatWhileHeld, m.steps.map { StoredStep(it.buttons, it.delayMs, it.holdMs) })
		})

		fun decodeMacros(json: String?): Map<String, Macro>
		{
			val stored = try { json?.let { macroAdapter.fromJson(it) }.orEmpty() } catch(e: Exception) { emptyList() }
			return stored.associate { s ->
				s.id to Macro(s.id, s.name).also { m ->
					m.repeatWhileHeld = s.repeatWhileHeld
					s.steps.forEach { m.steps.add(MacroStep(it.buttons, it.delayMs, it.holdMs)) }
				}
			}
		}

		fun encodeBindings(bindings: Map<Int, String>): String = bindingAdapter.toJson(bindings.mapKeys { it.key.toString() })

		fun decodeBindings(json: String?): MutableMap<Int, String>
		{
			val stored = try { json?.let { bindingAdapter.fromJson(it) }.orEmpty() } catch(e: Exception) { emptyMap() }
			return stored.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v } }.toMap().toMutableMap()
		}
	}

	private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
	private val macros = decodeMacros(prefs.getString(MACROS, null)).toMutableMap()
	private val bindings = decodeBindings(prefs.getString(BINDINGS, null))

	/** The macro for a slot's control id, or a fresh empty one named after the slot. */
	fun get(id: String): Macro? = macros[id]

	fun getOrCreate(def: EdenControlDef): Macro = macros.getOrPut(def.id) { Macro(def.id, def.label ?: "M") }

	fun put(macro: Macro)
	{
		macros[macro.id] = macro
		prefs.edit().putString(MACROS, encodeMacros(macros.values)).apply()
	}

	fun bindingFor(keyCode: Int): String? = bindings[keyCode]

	fun setBinding(keyCode: Int, macroId: String?)
	{
		if(macroId == null) bindings.remove(keyCode) else bindings[keyCode] = macroId
		prefs.edit().putString(BINDINGS, encodeBindings(bindings)).apply()
	}

	fun hasBindings() = bindings.isNotEmpty()
}
