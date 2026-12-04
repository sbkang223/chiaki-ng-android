// SPDX-FileCopyrightText: Copyright 2025 Eden Emulator Project
// SPDX-License-Identifier: GPL-3.0-or-later
//
// Ported from the Eden emulator's Android input overlay (via moonlight-android), with the control
// set and default layout changed to PlayStation 5 (DualSense) conventions.

package com.metallic.chiaki.touchcontrols.eden

import com.metallic.chiaki.lib.ControllerState

enum class EdenKind { FACE, SHOULDER, TRIGGER, MENU, PS, STICK_CLICK, DPAD, STICK, MACRO, COMBO, TOUCHPAD }

enum class AnchorX { LEFT, CENTER, RIGHT }

enum class Glyph { NONE, CROSS, MOON, BOX, PYRAMID, CREATE, OPTIONS }

object TriggerSlot
{
	const val NONE = -1
	const val LEFT = 0
	const val RIGHT = 1
	const val BOTH = 2
}

/**
 * Every control the Eden-style pad can show, with its defaults.
 *
 * Positions are stored as fractions of the safe area. Defaults are declared as an anchor edge plus an
 * offset in reference units (see [EdenGeometry.referenceUnit]) so the layout keeps its proportions on
 * any aspect ratio. Declaration order is draw order, back to front; hit testing walks it in reverse.
 */
enum class EdenControlDef(
	val id: String,
	val kind: EdenKind,
	val visibleByDefault: Boolean,
	val label: String?,
	/** Size as a fraction of the reference unit, before the user's scale settings. */
	val baseScale: Float,
	val anchorX: AnchorX,
	/** Distance from the anchor edge, in reference units. */
	val dxShort: Float,
	/** Distance from the top, as a fraction of the safe area height. */
	val dyFraction: Float,
	val buttonMask: UInt = 0U,
	val triggerSlot: Int = TriggerSlot.NONE,
	val macroSlot: Int = -1,
	val glyph: Glyph = Glyph.NONE)
{
	TOUCHPAD("touchpad", EdenKind.TOUCHPAD, true, null, 0.50f, AnchorX.CENTER, 0.00f, 0.185f),

	STICK_L("stick_l", EdenKind.STICK, true, null, 0.30f, AnchorX.LEFT, 0.20f, 0.780f),
	STICK_R("stick_r", EdenKind.STICK, true, null, 0.30f, AnchorX.RIGHT, 0.62f, 0.780f),
	DPAD("dpad", EdenKind.DPAD, true, null, 0.25f, AnchorX.LEFT, 0.52f, 0.780f),

	BUTTON_L2("button_l2", EdenKind.TRIGGER, true, "L2", 0.26f, AnchorX.LEFT, 0.16f, 0.290f, 0U, TriggerSlot.LEFT),
	BUTTON_R2("button_r2", EdenKind.TRIGGER, true, "R2", 0.26f, AnchorX.RIGHT, 0.16f, 0.290f, 0U, TriggerSlot.RIGHT),
	BUTTON_L1("button_l1", EdenKind.SHOULDER, true, "L1", 0.26f, AnchorX.LEFT, 0.16f, 0.420f, ControllerState.BUTTON_L1),
	BUTTON_R1("button_r1", EdenKind.SHOULDER, true, "R1", 0.26f, AnchorX.RIGHT, 0.16f, 0.420f, ControllerState.BUTTON_R1),

	// PlayStation diamond: triangle top, circle right, cross bottom, square left
	BUTTON_BOX("button_box", EdenKind.FACE, true, null, 0.11f, AnchorX.RIGHT, 0.35f, 0.760f, ControllerState.BUTTON_BOX, glyph = Glyph.BOX),
	BUTTON_PYRAMID("button_pyramid", EdenKind.FACE, true, null, 0.11f, AnchorX.RIGHT, 0.24f, 0.650f, ControllerState.BUTTON_PYRAMID, glyph = Glyph.PYRAMID),
	BUTTON_MOON("button_moon", EdenKind.FACE, true, null, 0.11f, AnchorX.RIGHT, 0.13f, 0.760f, ControllerState.BUTTON_MOON, glyph = Glyph.MOON),
	BUTTON_CROSS("button_cross", EdenKind.FACE, true, null, 0.11f, AnchorX.RIGHT, 0.24f, 0.870f, ControllerState.BUTTON_CROSS, glyph = Glyph.CROSS),

	// Flanking the touchpad, like on the DualSense
	BUTTON_SHARE("button_share", EdenKind.MENU, true, null, 0.075f, AnchorX.CENTER, -0.33f, 0.120f, ControllerState.BUTTON_SHARE, glyph = Glyph.CREATE),
	BUTTON_OPTIONS("button_options", EdenKind.MENU, true, null, 0.075f, AnchorX.CENTER, 0.33f, 0.120f, ControllerState.BUTTON_OPTIONS, glyph = Glyph.OPTIONS),
	BUTTON_PS("button_ps", EdenKind.PS, true, "PS", 0.085f, AnchorX.CENTER, 0.00f, 0.400f, ControllerState.BUTTON_PS),

	// Hidden by default: double tapping a stick already clicks it
	BUTTON_L3("button_l3", EdenKind.STICK_CLICK, false, "L3", 0.155f, AnchorX.LEFT, 0.20f, 0.550f, ControllerState.BUTTON_L3),
	BUTTON_R3("button_r3", EdenKind.STICK_CLICK, false, "R3", 0.155f, AnchorX.RIGHT, 0.62f, 0.550f, ControllerState.BUTTON_R3),

	// Hidden by default: one finger holding both halves of a pair
	BUTTON_L2_R2("button_l2_r2", EdenKind.COMBO, false, "L2+R2", 0.20f, AnchorX.CENTER, -0.22f, 0.500f, 0U, TriggerSlot.BOTH),
	BUTTON_L3_R3("button_l3_r3", EdenKind.COMBO, false, "L3+R3", 0.20f, AnchorX.CENTER, 0.22f, 0.500f, ControllerState.BUTTON_L3 or ControllerState.BUTTON_R3),

	// Hidden by default, declared last so they draw over anything they are dragged onto
	MACRO_1("macro_1", EdenKind.MACRO, false, "M1", 0.09f, AnchorX.CENTER, -0.325f, 0.600f, 0U, TriggerSlot.NONE, 0),
	MACRO_2("macro_2", EdenKind.MACRO, false, "M2", 0.09f, AnchorX.CENTER, -0.195f, 0.600f, 0U, TriggerSlot.NONE, 1),
	MACRO_3("macro_3", EdenKind.MACRO, false, "M3", 0.09f, AnchorX.CENTER, -0.065f, 0.600f, 0U, TriggerSlot.NONE, 2),
	MACRO_4("macro_4", EdenKind.MACRO, false, "M4", 0.09f, AnchorX.CENTER, 0.065f, 0.600f, 0U, TriggerSlot.NONE, 3),
	MACRO_5("macro_5", EdenKind.MACRO, false, "M5", 0.09f, AnchorX.CENTER, 0.195f, 0.600f, 0U, TriggerSlot.NONE, 4),
	MACRO_6("macro_6", EdenKind.MACRO, false, "M6", 0.09f, AnchorX.CENTER, 0.325f, 0.600f, 0U, TriggerSlot.NONE, 5);

	companion object
	{
		const val MACRO_COUNT = 6

		private fun top(ax: AnchorX, dx: Float, dy: Float) = PortraitSpec(ax, dx, false, dy)
		private fun bottom(ax: AnchorX, dx: Float, dy: Float) = PortraitSpec(ax, dx, true, dy)

		/**
		 * Portrait layout, two tiers at the bottom (sticks, then D-pad and face buttons), shoulders and
		 * touchpad up top. The face diamond keeps the landscape offsets so it stays a diamond.
		 */
		val PORTRAIT: Map<EdenControlDef, PortraitSpec> by lazy {
			mapOf(
				TOUCHPAD to top(AnchorX.CENTER, 0.00f, 0.22f),
				BUTTON_SHARE to top(AnchorX.CENTER, -0.33f, 0.22f),
				BUTTON_OPTIONS to top(AnchorX.CENTER, 0.33f, 0.22f),
				BUTTON_PS to top(AnchorX.CENTER, 0.00f, 0.45f),
				BUTTON_L2 to top(AnchorX.LEFT, 0.16f, 0.55f),
				BUTTON_R2 to top(AnchorX.RIGHT, 0.16f, 0.55f),
				BUTTON_L1 to top(AnchorX.LEFT, 0.16f, 0.67f),
				BUTTON_R1 to top(AnchorX.RIGHT, 0.16f, 0.67f),
				STICK_L to bottom(AnchorX.LEFT, 0.22f, 0.22f),
				STICK_R to bottom(AnchorX.RIGHT, 0.22f, 0.22f),
				DPAD to bottom(AnchorX.LEFT, 0.24f, 0.62f),
				BUTTON_BOX to bottom(AnchorX.RIGHT, 0.35f, 0.62f),
				BUTTON_PYRAMID to bottom(AnchorX.RIGHT, 0.24f, 0.73f),
				BUTTON_MOON to bottom(AnchorX.RIGHT, 0.13f, 0.62f),
				BUTTON_CROSS to bottom(AnchorX.RIGHT, 0.24f, 0.51f),
				BUTTON_L3 to bottom(AnchorX.CENTER, -0.07f, 0.42f),
				BUTTON_R3 to bottom(AnchorX.CENTER, 0.07f, 0.42f),
				BUTTON_L2_R2 to bottom(AnchorX.CENTER, -0.02f, 0.70f),
				BUTTON_L3_R3 to bottom(AnchorX.CENTER, -0.02f, 0.60f),
				MACRO_1 to bottom(AnchorX.CENTER, -0.13f, 0.97f),
				MACRO_2 to bottom(AnchorX.CENTER, 0.00f, 0.97f),
				MACRO_3 to bottom(AnchorX.CENTER, 0.13f, 0.97f),
				MACRO_4 to bottom(AnchorX.CENTER, -0.13f, 0.85f),
				MACRO_5 to bottom(AnchorX.CENTER, 0.00f, 0.85f),
				MACRO_6 to bottom(AnchorX.CENTER, 0.13f, 0.85f),
			)
		}

		fun fromId(id: String): EdenControlDef? = values().firstOrNull { it.id == id }

		fun macroDefs(): Array<EdenControlDef> =
			values().filter { it.macroSlot >= 0 }.sortedBy { it.macroSlot }.toTypedArray()
	}

	/** Where a control goes in portrait: an anchor edge plus offsets in reference units, on both axes. */
	class PortraitSpec(val anchorX: AnchorX, val dx: Float, val fromBottom: Boolean, val dy: Float)

	/** Centre x as a 0..1 fraction of the safe area. */
	fun defaultPosX(safeW: Int, unit: Int, portrait: Boolean = false): Double
	{
		if(safeW <= 0 || unit <= 0)
			return 0.5
		val spec = if(portrait) PORTRAIT[this] else null
		val anchor = spec?.anchorX ?: anchorX
		val fraction = (spec?.dx ?: dxShort).toDouble() * unit / safeW
		return when(anchor)
		{
			AnchorX.LEFT -> fraction
			AnchorX.RIGHT -> 1.0 - fraction
			AnchorX.CENTER -> 0.5 + fraction
		}
	}

	/**
	 * Centre y as a 0..1 fraction of the safe area. Offsets are in reference units from the nearest
	 * edge, so on a screen taller than the layout was drawn for (a 4:3 foldable) the top group stays
	 * at the top and the bottom group at the bottom, at the same physical size as on a phone.
	 */
	fun defaultPosY(safeH: Int, unit: Int, portrait: Boolean = false): Double
	{
		if(safeH <= 0 || unit <= 0)
			return 0.5
		val spec = if(portrait) PORTRAIT[this] else null
		val fromBottom = spec?.fromBottom ?: (dyFraction >= 0.5f)
		val distance = spec?.dy ?: if(dyFraction >= 0.5f) 1f - dyFraction else dyFraction
		val fraction = distance.toDouble() * unit / safeH
		return if(fromBottom) 1.0 - fraction else fraction
	}

	fun toControlData(safeW: Int, safeH: Int, unit: Int, portrait: Boolean = false) =
		EdenControlData(id, visibleByDefault, defaultPosX(safeW, unit, portrait), defaultPosY(safeH, unit, portrait), 1.0f)
}

/** The user's saved arrangement for one control. Position is the centre, as a 0..1 fraction of the safe area. */
class EdenControlData(val id: String, var enabled: Boolean, var posX: Double, var posY: Double, var scale: Float)
{
	companion object
	{
		const val MIN_SCALE = 0.5f
		const val MAX_SCALE = 4.0f
		fun clampScale(scale: Float) = scale.coerceIn(MIN_SCALE, MAX_SCALE)
	}
}

/** Preference values the pad needs, snapshotted so the drawing code doesn't read SharedPreferences. */
class EdenOverlayConfig
{
	/** Percentage, 50..200, where 100 is the design size. */
	var scalePercent = 100
	/** Percentage, 0..100. */
	var opacityPercent = 70
	var snapToGrid = false
	var gridSize = 32
	var dpadSlide = true
	var relativeStickCenter = true

	fun alpha() = (opacityPercent * 255 / 100).coerceIn(0, 255)

	fun requiresRebuild(other: EdenOverlayConfig) = scalePercent != other.scalePercent

	fun copy() = EdenOverlayConfig().also {
		it.scalePercent = scalePercent
		it.opacityPercent = opacityPercent
		it.snapToGrid = snapToGrid
		it.gridSize = gridSize
		it.dpadSlide = dpadSlide
		it.relativeStickCenter = relativeStickCenter
	}

	companion object
	{
		fun from(prefs: com.metallic.chiaki.common.Preferences) = EdenOverlayConfig().also {
			it.scalePercent = prefs.edenScale
			it.opacityPercent = prefs.edenOpacity
			it.snapToGrid = prefs.edenSnapToGrid
			it.gridSize = prefs.edenGridSize
			it.dpadSlide = prefs.edenDpadSlide
			it.relativeStickCenter = prefs.edenRelStickCenter
		}
	}
}
