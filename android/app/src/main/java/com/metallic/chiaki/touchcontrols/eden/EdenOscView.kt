// SPDX-FileCopyrightText: Copyright 2025 Eden Emulator Project
// SPDX-License-Identifier: GPL-3.0-or-later
//
// Ported from the Eden-style overlay in moonlight-android: one full-screen View that owns every
// control, draws them, and hands each pointer to exactly one of them.

package com.metallic.chiaki.touchcontrols.eden

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.metallic.chiaki.R
import com.metallic.chiaki.lib.ControllerState
import com.metallic.chiaki.touchcontrols.ButtonHaptics
import kotlin.math.hypot

class EdenOscView(context: Context, private val stateCallback: (ControllerState) -> Unit) : View(context), EdenHost
{
	companion object
	{
		private const val CHROME_COLOR = 0xFF2E7D32.toInt()
		private const val RECORD_COLOR = 0xFFC62828.toInt()
	}

	interface ScaleRequestListener { fun onScaleRequested(data: EdenControlData, bounds: Rect) }
	interface EditModeListener { fun onEditModeChanged(editing: Boolean) }

	var config = EdenOverlayConfig()
		private set
	var store: EdenControlStore? = null
		set(value) { field = value; layout.clear(); rebuildAll() }
	var scaleRequestListener: ScaleRequestListener? = null
	var editModeListener: EditModeListener? = null
	/** Macro support: set by the fragment. */
	var macros: EdenMacroEngine? = null
		set(value) { field = value; rebuildAll() }

	private var layout = mutableListOf<EdenControlData>()
	private var layoutPortrait = false
	private val controls = mutableListOf<EdenControl>()
	private val out = EdenPadOut()
	private val safeMin = Point()
	private val safeSpan = Point()
	private val haptics = ButtonHaptics(context)
	private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

	override val density get() = resources.displayMetrics.density

	var editing = false
		private set

	private val gridPaint = Paint().apply { color = 0x33FFFFFF; strokeWidth = 1f }
	private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		style = Paint.Style.STROKE
		color = 0xCCFFFFFF.toInt()
		strokeWidth = 2f
		pathEffect = android.graphics.DashPathEffect(floatArrayOf(14f, 10f), 0f)
	}
	private val chromePaint = Paint(Paint.ANTI_ALIAS_FLAG)
	private val chromeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		color = 0xFFFFFFFF.toInt()
		textAlign = Paint.Align.CENTER
	}
	private val doneChip = Rect()
	private val stopChip = Rect()

	// ---- host ----

	override fun requestEmit() = emitState()
	override fun requestRedraw() = invalidate()
	override fun post(runnable: Runnable, delayMs: Long) { postDelayed(runnable, delayMs) }
	override fun cancel(runnable: Runnable) { removeCallbacks(runnable) }
	override fun haptic(harder: Boolean) = haptics.trigger(harder)

	// ---- configuration ----

	fun updateConfig(newConfig: EdenOverlayConfig)
	{
		val rebuild = config.requiresRebuild(newConfig)
		config = newConfig
		if(rebuild)
			rebuildAll()
		else
		{
			applyOpacity()
			invalidate()
		}
	}

	private fun applyOpacity() = controls.forEach { it.setOpacity(config.alpha()) }

	fun currentLayout(): List<EdenControlData> = layout

	/** Persists the layout of the current orientation. */
	fun saveLayout() = store?.save(layoutPortrait, layout)

	override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int)
	{
		super.onSizeChanged(w, h, oldw, oldh)
		rebuildAll()
	}

	override fun onDetachedFromWindow()
	{
		releaseAllInput()
		macros?.abandonRecording()
		super.onDetachedFromWindow()
	}

	/** Recomputes the safe area, rebuilds every visible control and repositions it. */
	fun rebuildAll()
	{
		if(width <= 0 || height <= 0)
			return
		EdenGeometry.computeSafeArea(this, safeMin, safeSpan)
		val unit = EdenGeometry.referenceUnit(safeSpan.x, safeSpan.y, (EdenGeometry.MAX_UNIT_DP * density).toInt())
		val portrait = safeSpan.y > safeSpan.x
		if(layout.isEmpty() || portrait != layoutPortrait)
		{
			val store = store ?: return
			layout = store.load(portrait, safeSpan.x, safeSpan.y, unit)
			layoutPortrait = portrait
		}

		// The control objects are about to be discarded: anything held would stay latched on the console
		if(anyTracking() || macros?.isPlayingAnything() == true)
			releaseAllInput()

		val shown = layout.mapNotNull { data -> EdenControlDef.fromId(data.id)?.takeIf { isVisible(it, data) }?.let { it to data } }
		val l3Shown = shown.any { it.first == EdenControlDef.BUTTON_L3 }
		val r3Shown = shown.any { it.first == EdenControlDef.BUTTON_R3 }

		controls.clear()
		for((def, data) in shown)
		{
			val control = create(def, data)
			// A stick's double tap click stands in for its dedicated button, so it is off while that button is shown
			if(control is EdenStickControl)
				control.doubleTapClick = if(def == EdenControlDef.STICK_R) !r3Shown else !l3Shown
			control.build(config, unit, labelFor(def))
			control.layout(safeMin, safeSpan)
			control.setOpacity(config.alpha())
			controls.add(control)
		}
		invalidate()
	}

	private fun create(def: EdenControlDef, data: EdenControlData): EdenControl = when(def.kind)
	{
		EdenKind.DPAD -> EdenDpadControl(def, data)
		EdenKind.STICK -> EdenStickControl(def, data)
		EdenKind.TOUCHPAD -> EdenTouchpadControl(def, data, this)
		EdenKind.MACRO -> EdenMacroControl(def, data, macros)
		else -> EdenButtonControl(def, data)
	}

	private fun isVisible(def: EdenControlDef, data: EdenControlData) =
		data.enabled && (def.kind != EdenKind.MACRO || macros != null)

	private fun labelFor(def: EdenControlDef): String? =
		if(def.kind == EdenKind.MACRO) macros?.nameFor(def.macroSlot) ?: def.label else def.label

	/** Rebuilds the visible set after a show/hide change or a macro rename. */
	fun refreshControls() = rebuildAll()

	fun setControlEnabled(id: String, enabled: Boolean)
	{
		layout.firstOrNull { it.id == id }?.enabled = enabled
		saveLayout()
		rebuildAll()
	}

	fun setControlScale(data: EdenControlData, scale: Float)
	{
		data.scale = EdenControlData.clampScale(scale)
		saveLayout()
		rebuildAll()
	}

	// ---- drawing ----

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)
		if(editing && config.snapToGrid)
			drawGrid(canvas)
		controls.forEach { it.draw(canvas) }
		if(editing)
		{
			drawEditOutlines(canvas)
			drawChip(canvas, doneChip, context.getString(R.string.eden_done), CHROME_COLOR)
			drawHint(canvas, context.getString(R.string.eden_edit_hint))
		}
		else
		{
			val recorder = macros?.recorder
			if(recorder != null)
			{
				drawChip(canvas, stopChip, context.getString(R.string.eden_macro_stop), RECORD_COLOR)
				drawHint(canvas, context.getString(R.string.eden_macro_recording_status, recorder.elapsedText(), recorder.stepCount))
			}
		}
	}

	private fun drawGrid(canvas: Canvas)
	{
		val grid = config.gridSize
		if(grid <= 0)
			return
		var x = safeMin.x % grid
		while(x <= width) { canvas.drawLine(x.toFloat(), 0f, x.toFloat(), height.toFloat(), gridPaint); x += grid }
		var y = safeMin.y % grid
		while(y <= height) { canvas.drawLine(0f, y.toFloat(), width.toFloat(), y.toFloat(), gridPaint); y += grid }
	}

	private fun drawEditOutlines(canvas: Canvas)
	{
		val radius = 8f * density
		val box = RectF()
		controls.forEach {
			box.set(it.bounds)
			canvas.drawRoundRect(box, radius, radius, outlinePaint)
		}
	}

	private fun drawChip(canvas: Canvas, outRect: Rect, text: String, color: Int)
	{
		chromeTextPaint.textSize = 14f * density
		val pad = 10f * density
		val chipWidth = chromeTextPaint.measureText(text) + pad * 3f
		val chipHeight = chromeTextPaint.textSize + pad * 1.6f
		// Below the stream overlay's own buttons at the top-left, so it never hides behind them
		val right = width - 12f * density
		val top = 12f * density
		outRect.set((right - chipWidth).toInt(), top.toInt(), right.toInt(), (top + chipHeight).toInt())
		chromePaint.color = color
		canvas.drawRoundRect(RectF(outRect), chipHeight / 2f, chipHeight / 2f, chromePaint)
		val fm = chromeTextPaint.fontMetrics
		canvas.drawText(text, outRect.centerX().toFloat(), outRect.centerY() - (fm.ascent + fm.descent) / 2f, chromeTextPaint)
	}

	private fun drawHint(canvas: Canvas, hint: String)
	{
		chromeTextPaint.textSize = 12f * density
		val half = chromeTextPaint.measureText(hint) / 2f + 12f * density
		// Bottom centre, between the two sticks, where no control sits by default
		val baseline = height * 0.9f
		val m = chromeTextPaint.fontMetrics
		chromePaint.color = 0x99000000.toInt()
		canvas.drawRoundRect(RectF(width / 2f - half, baseline + m.ascent - 6f * density, width / 2f + half, baseline + m.descent + 6f * density),
			12f * density, 12f * density, chromePaint)
		canvas.drawText(hint, width / 2f, baseline, chromeTextPaint)
	}

	// ---- editing mode ----

	fun setEditing(value: Boolean)
	{
		if(editing == value)
			return
		if(value)
		{
			releaseAllInput()
			macros?.abandonRecording()
		}
		editing = value
		editTarget = null
		editPointerId = -1
		invalidate()
	}

	/** Lets the back gesture leave edit mode or recording. Returns whether it was consumed. */
	fun handleBackPressed(): Boolean
	{
		if(macros?.recorder != null)
		{
			macros?.cancelRecording()
			invalidate()
			return true
		}
		if(!editing)
			return false
		setEditing(false)
		editModeListener?.onEditModeChanged(false)
		return true
	}

	val canHandleBack get() = editing || macros?.recorder != null

	private var editTarget: EdenControl? = null
	private var editPointerId = -1
	private var lastX = 0
	private var lastY = 0
	private var downX = 0
	private var downY = 0
	private var hasMoved = false

	private fun handleEditTouch(event: MotionEvent): Boolean
	{
		val action = event.actionMasked
		val index = event.actionIndex
		val pointerId = event.getPointerId(index)
		val x = event.getX(index).toInt()
		val y = event.getY(index).toInt()
		when(action)
		{
			MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
				if(editPointerId != -1)
					return true
				if(doneChip.contains(x, y))
				{
					setEditing(false)
					editModeListener?.onEditModeChanged(false)
					return true
				}
				controls.lastOrNull { it.hitTest(x, y) }?.let {
					editTarget = it
					editPointerId = pointerId
					lastX = x; downX = x
					lastY = y; downY = y
					hasMoved = false
				}
				return true
			}
			MotionEvent.ACTION_MOVE -> {
				val target = editTarget ?: return true
				val moveIndex = event.findPointerIndex(editPointerId)
				if(moveIndex < 0)
					return true
				val mx = event.getX(moveIndex).toInt()
				val my = event.getY(moveIndex).toInt()
				if(!hasMoved && hypot((mx - downX).toDouble(), (my - downY).toDouble()) <= touchSlop)
					return true
				hasMoved = true
				target.dragBy(mx - lastX, my - lastY, config.snapToGrid, config.gridSize)
				lastX = mx
				lastY = my
				invalidate()
				return true
			}
			MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
				if(pointerId != editPointerId && action != MotionEvent.ACTION_CANCEL)
					return true
				editTarget?.let {
					if(hasMoved)
					{
						it.storePosition(safeMin, safeSpan)
						saveLayout()
					}
					else
						scaleRequestListener?.onScaleRequested(it.data, it.bounds)
				}
				editTarget = null
				editPointerId = -1
				return true
			}
		}
		return true
	}

	// ---- playing ----

	override fun onTouchEvent(event: MotionEvent): Boolean
	{
		// A DualSense touchpad or a mouse arrives as a pointer too; only fingers press on-screen controls
		if(!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN))
			return false
		return if(editing) handleEditTouch(event) else handlePlayTouch(event)
	}

	private fun handlePlayTouch(event: MotionEvent): Boolean
	{
		val action = event.actionMasked
		val down = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN
		val recording = macros?.recorder != null
		var changed = false

		if(down && recording)
		{
			val i = event.actionIndex
			if(stopChip.contains(event.getX(i).toInt(), event.getY(i).toInt()))
			{
				macros?.stopRecording()
				invalidate()
				return true
			}
		}

		if(down)
		{
			// Exactly one control claims a pointer: the one drawn on top
			for(i in controls.indices.reversed())
			{
				val control = controls[i]
				// Macro buttons are inert while recording, since a macro can't record itself
				if(recording && control.def.kind == EdenKind.MACRO)
					continue
				if(control.updateStatus(event, action, config))
				{
					changed = true
					break
				}
			}
			if(changed)
				haptics.trigger(false)
		}
		else
			controls.forEach { if(it.updateStatus(event, action, config)) changed = true }

		if(changed)
		{
			if(recording)
				macros?.recordState(collectState(), event.eventTime)
			else
				emitState()
			invalidate()
		}
		// Everything is ours: there is no touchscreen mouse under the pad to pass touches to
		return true
	}

	private fun anyTracking() = controls.any { it.isTracking }

	private fun collectState(): EdenPadOut
	{
		out.clear()
		controls.forEach { it.contribute(out) }
		return out
	}

	/** Collects every control's contribution, plus whatever macros hold, and sends it as one state. */
	fun emitState()
	{
		collectState()
		macros?.contribute(out)
		stateCallback(out.toControllerState())
	}

	/** Releases everything that is held and sends the zeroed state. */
	fun releaseAllInput()
	{
		macros?.releaseAll()
		controls.forEach { it.reset() }
		out.clear()
		stateCallback(out.toControllerState())
		invalidate()
	}
}
