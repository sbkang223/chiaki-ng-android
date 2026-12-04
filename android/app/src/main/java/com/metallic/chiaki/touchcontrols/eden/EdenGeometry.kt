// SPDX-FileCopyrightText: Copyright 2025 Eden Emulator Project
// SPDX-License-Identifier: GPL-3.0-or-later

package com.metallic.chiaki.touchcontrols.eden

import android.graphics.Point
import android.os.Build
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Screen measurement shared by the Eden-style pad. */
object EdenGeometry
{
	/** The narrowest screen the default layout is laid out for, as a width-to-size-unit ratio. */
	private const val MIN_WIDTH_UNITS = 1.45f

	/** The largest reference unit, in dp. A phone's short side is about 410dp; a 7.6" foldable's is 700dp. */
	const val MAX_UNIT_DP = 440f

	/**
	 * The unit that control sizes and default offsets are expressed in.
	 *
	 * Landscape: the short side, capped by the width the bottom row needs so squarish screens don't
	 * overlap controls. Portrait: the width. Either way it is capped at [maxPx] (see [MAX_UNIT_DP]),
	 * so controls keep a phone's physical size on a tablet-sized inner display instead of growing
	 * with it.
	 */
	fun referenceUnit(width: Int, height: Int, maxPx: Int = Int.MAX_VALUE): Int
	{
		if(width <= 0 || height <= 0)
			return max(1, max(width, height))
		val natural = if(height > width) width else min(height, (width / MIN_WIDTH_UNITS).toInt())
		return max(1, min(natural, maxPx))
	}

	/** Measures the area controls may be placed in, excluding any display cutout. */
	fun computeSafeArea(view: View, outMin: Point, outSpan: Point)
	{
		val width = view.width
		val height = view.height
		outMin.set(0, 0)
		outSpan.set(width, height)

		if(Build.VERSION.SDK_INT < Build.VERSION_CODES.P)
			return
		val cutout = view.rootWindowInsets?.displayCutout ?: return
		// Mirror the larger inset onto the opposite edge so left and right controls keep matching
		val padX = max(cutout.safeInsetLeft, cutout.safeInsetRight)
		val padY = max(cutout.safeInsetTop, cutout.safeInsetBottom)
		outMin.set(padX, padY)
		outSpan.set(max(1, width - 2 * padX), max(1, height - 2 * padY))
	}

	/** Snaps a control's centre to the nearest grid line. */
	fun snapToGrid(value: Int, gridSize: Int): Int
	{
		if(gridSize <= 0)
			return value
		return (value / gridSize.toFloat()).roundToInt() * gridSize
	}
}
