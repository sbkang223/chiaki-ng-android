// SPDX-FileCopyrightText: Copyright 2025 Eden Emulator Project
// SPDX-License-Identifier: GPL-3.0-or-later

package com.metallic.chiaki.touchcontrols.eden

import com.metallic.chiaki.lib.ControllerState

/**
 * Macro button masks. PlayStation buttons use their [ControllerState] bits; the two triggers are
 * analog on the wire, so they get bits of their own above the 16 button bits.
 */
object MacroButtons
{
	const val L2_BIT = 1 shl 16
	const val R2_BIT = 1 shl 17
	const val MODIFIER_LEAD_MS = 50

	private fun b(mask: UInt) = mask.toInt()

	/** Everything a macro step can hold. The touchpad click is left out: a macro can't record a touch. */
	val RECORDABLE_MASK = (0xFFFF and b(ControllerState.BUTTON_TOUCHPAD).inv()) or L2_BIT or R2_BIT

	/** Triggers and stick clicks are pressed [MODIFIER_LEAD_MS] before the rest of a step, as games expect. */
	val MODIFIER_MASK = L2_BIT or R2_BIT or b(ControllerState.BUTTON_L3) or b(ControllerState.BUTTON_R3)

	class Entry(val mask: Int, val name: String)

	val ENTRIES = listOf(
		Entry(b(ControllerState.BUTTON_CROSS), "✕ Cross"),
		Entry(b(ControllerState.BUTTON_MOON), "○ Circle"),
		Entry(b(ControllerState.BUTTON_BOX), "□ Square"),
		Entry(b(ControllerState.BUTTON_PYRAMID), "△ Triangle"),
		Entry(b(ControllerState.BUTTON_L1), "L1"),
		Entry(b(ControllerState.BUTTON_R1), "R1"),
		Entry(L2_BIT, "L2"),
		Entry(R2_BIT, "R2"),
		Entry(b(ControllerState.BUTTON_L3), "L3"),
		Entry(b(ControllerState.BUTTON_R3), "R3"),
		Entry(b(ControllerState.BUTTON_DPAD_UP), "D-pad Up"),
		Entry(b(ControllerState.BUTTON_DPAD_DOWN), "D-pad Down"),
		Entry(b(ControllerState.BUTTON_DPAD_LEFT), "D-pad Left"),
		Entry(b(ControllerState.BUTTON_DPAD_RIGHT), "D-pad Right"),
		Entry(b(ControllerState.BUTTON_SHARE), "Create"),
		Entry(b(ControllerState.BUTTON_OPTIONS), "Options"),
		Entry(b(ControllerState.BUTTON_PS), "PS"),
	)

	fun leadingModifiers(buttons: Int) = buttons and MODIFIER_MASK

	fun describe(buttons: Int): String =
		ENTRIES.filter { buttons and it.mask != 0 }.joinToString(" + ") { it.name }.ifEmpty { "-" }

	/** Folds a pad state into a macro mask. */
	fun maskOf(out: EdenPadOut): Int =
		(out.buttons.toInt() and 0xFFFF) or (if(out.l2 > 0U) L2_BIT else 0) or (if(out.r2 > 0U) R2_BIT else 0)
}

class MacroStep(buttons: Int, delayMs: Int, holdMs: Int)
{
	companion object
	{
		const val MAX_DELAY_MS = 10000
		const val MIN_HOLD_MS = 25
		const val MAX_HOLD_MS = 10000
		const val DEFAULT_DELAY_MS = 40
		const val DEFAULT_HOLD_MS = 60
		fun clampDelay(v: Int) = v.coerceIn(0, MAX_DELAY_MS)
		fun clampHold(v: Int) = v.coerceIn(MIN_HOLD_MS, MAX_HOLD_MS)
	}

	var buttons = buttons and MacroButtons.RECORDABLE_MASK
	var delayMs = clampDelay(delayMs)
	var holdMs = clampHold(holdMs)

	fun copy() = MacroStep(buttons, delayMs, holdMs)
}

class Macro(val id: String, var name: String)
{
	companion object
	{
		const val MAX_NAME_LENGTH = 3
		fun sanitizeName(input: String?, fallback: String): String
		{
			val trimmed = input?.trim().orEmpty()
			return if(trimmed.isEmpty()) fallback else trimmed.take(MAX_NAME_LENGTH)
		}
	}

	val steps = mutableListOf<MacroStep>()
	var repeatWhileHeld = false

	val isEmpty get() = steps.isEmpty()

	fun copy() = Macro(id, name).also {
		it.repeatWhileHeld = repeatWhileHeld
		steps.forEach { s -> it.steps.add(s.copy()) }
	}

	fun copyFrom(other: Macro)
	{
		name = other.name
		repeatWhileHeld = other.repeatWhileHeld
		steps.clear()
		other.steps.forEach { steps.add(it.copy()) }
	}

	fun totalDurationMs() = steps.sumOf {
		it.delayMs + it.holdMs + if(MacroButtons.leadingModifiers(it.buttons) != 0) 2 * MacroButtons.MODIFIER_LEAD_MS else 0
	}
}

/** Where the player's timers run. The app uses a main-looper Handler; tests use a fake clock. */
interface MacroScheduler
{
	fun postDelayed(runnable: Runnable, delayMs: Long)
	fun remove(runnable: Runnable)
}

class MacroPlayer(private val scheduler: MacroScheduler, private val onChanged: () -> Unit)
{
	private companion object
	{
		const val PHASE_IDLE = 0
		const val PHASE_MODIFIERS_DOWN = 1
		const val PHASE_ALL_DOWN = 2
		const val PHASE_MODIFIERS_UP = 3
	}

	private inner class Run(macro: Macro): Runnable
	{
		val macroId = macro.id
		val steps = macro.copy().steps
		var looping = macro.repeatWhileHeld
		var index = 0
		var phase = PHASE_IDLE
		var chord = 0

		fun start()
		{
			scheduler.postDelayed(this, steps[0].delayMs.toLong())
		}

		override fun run()
		{
			val step = steps[index]
			val modifiers = MacroButtons.leadingModifiers(step.buttons)
			when
			{
				phase == PHASE_IDLE && modifiers != 0 -> {
					chord = modifiers
					phase = PHASE_MODIFIERS_DOWN
					scheduler.postDelayed(this, MacroButtons.MODIFIER_LEAD_MS.toLong())
				}
				phase == PHASE_IDLE -> {
					chord = step.buttons
					phase = PHASE_ALL_DOWN
					scheduler.postDelayed(this, step.holdMs.toLong())
				}
				phase == PHASE_MODIFIERS_DOWN -> {
					chord = step.buttons
					phase = PHASE_ALL_DOWN
					scheduler.postDelayed(this, step.holdMs.toLong())
				}
				phase == PHASE_ALL_DOWN && modifiers != 0 -> {
					chord = modifiers
					phase = PHASE_MODIFIERS_UP
					scheduler.postDelayed(this, MacroButtons.MODIFIER_LEAD_MS.toLong())
				}
				else -> {
					chord = 0
					phase = PHASE_IDLE
					index++
					if(index >= steps.size)
					{
						if(looping)
						{
							index = 0
							scheduler.postDelayed(this, steps[0].delayMs.toLong())
						}
						else
							runs.remove(this)
					}
					else
						scheduler.postDelayed(this, steps[index].delayMs.toLong())
				}
			}
			onChanged()
		}

		fun cancel()
		{
			scheduler.remove(this)
			chord = 0
		}
	}

	private val runs = mutableListOf<Run>()

	fun isPlaying(macroId: String) = runs.any { it.macroId == macroId }
	fun isPlayingAnything() = runs.isNotEmpty()

	/** Starts a macro. Pressing one that is already running only refreshes its repeat flag. */
	fun start(macro: Macro?): Boolean
	{
		if(macro == null || macro.steps.isEmpty())
			return false
		runs.firstOrNull { it.macroId == macro.id }?.let {
			it.looping = macro.repeatWhileHeld
			return false
		}
		Run(macro).also { runs.add(it); it.start() }
		return true
	}

	/** The button was let go: finish the current pass but don't loop again. */
	fun releaseHold(macroId: String)
	{
		runs.firstOrNull { it.macroId == macroId }?.looping = false
	}

	fun stopAll(): Boolean
	{
		if(runs.isEmpty())
			return false
		val snapshot = runs.toList()
		runs.clear()
		snapshot.forEach { it.cancel() }
		return true
	}

	fun contribute(out: EdenPadOut)
	{
		for(run in runs)
		{
			val chord = run.chord
			if(chord == 0)
				continue
			out.buttons = out.buttons or (chord and 0xFFFF).toUInt()
			if(chord and MacroButtons.L2_BIT != 0) out.l2 = UByte.MAX_VALUE
			if(chord and MacroButtons.R2_BIT != 0) out.r2 = UByte.MAX_VALUE
		}
	}
}

class MacroRecorder(private val clock: () -> Long)
{
	private val recorded = mutableListOf<MacroStep>()
	private var open = false
	private var chord = 0
	private var segmentStart = 0L
	private val recordingStart = clock()
	private var lastRelease = recordingStart

	/** Feeds the held mask at a moment in time. Chords of buttons pressed together become one step. */
	fun sample(mask: Int, now: Long)
	{
		val m = mask and MacroButtons.RECORDABLE_MASK
		if(m != 0)
		{
			if(!open)
			{
				open = true
				chord = 0
				segmentStart = now
			}
			chord = chord or m
			return
		}
		if(open)
			close(now)
	}

	private fun close(now: Long)
	{
		open = false
		if(chord != 0)
		{
			val delay = if(recorded.isEmpty()) 0 else (segmentStart - lastRelease).toInt()
			recorded.add(MacroStep(chord, delay, (now - segmentStart).toInt()))
		}
		chord = 0
		lastRelease = now
	}

	fun finish(): List<MacroStep>
	{
		if(open)
			close(clock())
		return recorded
	}

	val stepCount get() = recorded.size + if(open) 1 else 0

	fun elapsedMs() = clock() - recordingStart

	fun elapsedText(): String
	{
		val seconds = elapsedMs() / 1000
		return "%d:%02d".format(seconds / 60, seconds % 60)
	}
}
