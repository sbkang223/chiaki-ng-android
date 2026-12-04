// SPDX-FileCopyrightText: Copyright 2025 Eden Emulator Project
// SPDX-License-Identifier: GPL-3.0-or-later

package com.metallic.chiaki.touchcontrols.eden

import android.view.KeyEvent

/** Lets a physical gamepad button run a macro instead of its own function. */
interface MacroTrigger
{
	/** @return whether the press was taken by a macro and must not reach the console */
	fun onMacroButtonDown(keyCode: Int): Boolean
	fun onMacroButtonUp(keyCode: Int): Boolean
}

/** Everything about macros that isn't drawing: the six programs, playback, recording and bindings. */
class EdenMacroEngine(
	val store: MacroStore,
	scheduler: MacroScheduler,
	private val clock: () -> Long,
	private val onChanged: () -> Unit) : MacroTrigger
{
	companion object
	{
		/** Physical buttons a macro can be bound to, with their names. */
		val BINDABLE_KEYS = listOf(
			KeyEvent.KEYCODE_BUTTON_A to "A",
			KeyEvent.KEYCODE_BUTTON_B to "B",
			KeyEvent.KEYCODE_BUTTON_X to "X",
			KeyEvent.KEYCODE_BUTTON_Y to "Y",
			KeyEvent.KEYCODE_BUTTON_L1 to "L1",
			KeyEvent.KEYCODE_BUTTON_R1 to "R1",
			KeyEvent.KEYCODE_BUTTON_L2 to "L2",
			KeyEvent.KEYCODE_BUTTON_R2 to "R2",
			KeyEvent.KEYCODE_BUTTON_THUMBL to "L3",
			KeyEvent.KEYCODE_BUTTON_THUMBR to "R3",
			KeyEvent.KEYCODE_BUTTON_1 to "Touchpad click",
		)
	}

	private val defs = EdenControlDef.macroDefs()
	val player = MacroPlayer(scheduler, onChanged)
	var recorder: MacroRecorder? = null
		private set
	private var recordingDone: ((List<MacroStep>) -> Unit)? = null
	/** Keys whose down was taken by a macro, so their up is taken too. */
	private val takenKeys = mutableSetOf<Int>()

	fun nameFor(slot: Int): String? = defs.getOrNull(slot)?.let { store.get(it.id)?.name }

	fun isPlayingAnything() = player.isPlayingAnything()

	fun pressSlot(slot: Int): Boolean
	{
		val def = defs.getOrNull(slot) ?: return false
		return player.start(store.get(def.id))
	}

	fun releaseSlot(slot: Int)
	{
		defs.getOrNull(slot)?.let { player.releaseHold(it.id) }
	}

	fun play(macro: Macro) = player.start(macro)

	fun contribute(out: EdenPadOut) = player.contribute(out)

	fun releaseAll()
	{
		player.stopAll()
		takenKeys.clear()
	}

	// ---- recording ----

	fun startRecording(onDone: (List<MacroStep>) -> Unit)
	{
		releaseAll()
		recordingDone = onDone
		recorder = MacroRecorder(clock)
		onChanged()
	}

	fun recordState(out: EdenPadOut, eventTime: Long) = recorder?.sample(MacroButtons.maskOf(out), eventTime)

	fun stopRecording()
	{
		val r = recorder ?: return
		val done = recordingDone
		recorder = null
		recordingDone = null
		done?.invoke(r.finish())
		onChanged()
	}

	/** Backing out of a recording means "never mind": nothing is kept. */
	fun cancelRecording()
	{
		recorder = null
		recordingDone = null
		onChanged()
	}

	fun abandonRecording()
	{
		recorder = null
		recordingDone = null
	}

	// ---- physical buttons ----

	override fun onMacroButtonDown(keyCode: Int): Boolean
	{
		val id = store.bindingFor(keyCode) ?: return false
		val macro = store.get(id)?.takeIf { !it.isEmpty } ?: return false
		takenKeys.add(keyCode)
		player.start(macro)
		return true
	}

	override fun onMacroButtonUp(keyCode: Int): Boolean
	{
		if(!takenKeys.remove(keyCode))
			return false
		store.bindingFor(keyCode)?.let { player.releaseHold(it) }
		return true
	}
}

/** A macro button on the pad: starts its macro on press, stays lit for the whole playback. */
class EdenMacroControl(def: EdenControlDef, data: EdenControlData, private val engine: EdenMacroEngine?) : EdenButtonControl(def, data)
{
	override val pressedVisual get() = pressed || engine?.player?.isPlaying(def.id) == true

	override fun updateStatus(event: android.view.MotionEvent, actionMasked: Int, cfg: EdenOverlayConfig): Boolean
	{
		val before = pressed
		val changed = super.updateStatus(event, actionMasked, cfg)
		if(pressed && !before)
			engine?.pressSlot(def.macroSlot)
		else if(!pressed && before)
			engine?.releaseSlot(def.macroSlot)
		return changed
	}

	/** The player contributes what a macro holds; the button itself adds nothing. */
	override fun contribute(out: EdenPadOut) {}
}
