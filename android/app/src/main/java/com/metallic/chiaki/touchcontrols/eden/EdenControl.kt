// SPDX-FileCopyrightText: Copyright 2025 Eden Emulator Project
// SPDX-License-Identifier: GPL-3.0-or-later
//
// Controls are not Views: the overlay draws them all itself and tracks one pointer per control.

package com.metallic.chiaki.touchcontrols.eden

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import com.metallic.chiaki.lib.ControllerState
import com.metallic.chiaki.lib.ControllerTouch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What a control tells its overlay. */
interface EdenHost
{
	val density: Float
	/** The pad state changed outside a touch event (a timer fired), so it should be sent. */
	fun requestEmit()
	fun requestRedraw()
	fun post(runnable: Runnable, delayMs: Long)
	fun cancel(runnable: Runnable)
	fun haptic(harder: Boolean)
}

/** The scratch state the controls add themselves to before it becomes a [ControllerState]. */
class EdenPadOut
{
	var buttons = 0U
	var l2: UByte = 0U
	var r2: UByte = 0U
	var leftX: Short = 0
	var leftY: Short = 0
	var rightX: Short = 0
	var rightY: Short = 0
	val touches = arrayOf(ControllerTouch(), ControllerTouch())

	fun clear()
	{
		buttons = 0U; l2 = 0U; r2 = 0U
		leftX = 0; leftY = 0; rightX = 0; rightY = 0
		touches.forEach { it.id = -1; it.x = 0U; it.y = 0U }
	}

	fun toControllerState() = ControllerState(
		buttons = buttons, l2State = l2, r2State = r2,
		leftX = leftX, leftY = leftY, rightX = rightX, rightY = rightY,
		touches = Array(2) { ControllerTouch(touches[it].x, touches[it].y, touches[it].id) })
}

abstract class EdenControl(val def: EdenControlDef, val data: EdenControlData)
{
	val bounds = Rect()
	/** Pointer id that currently owns this control, or -1. */
	var trackId = -1
	protected val paint = Paint(Paint.FILTER_BITMAP_FLAG)

	val isTracking get() = trackId != -1

	/** Design size times the user's global and per-control scale. */
	fun effectiveScale(cfg: EdenOverlayConfig): Float =
		def.baseScale * (cfg.scalePercent / 100f) * (if(data.scale > 0f) data.scale else 1f)

	abstract fun build(cfg: EdenOverlayConfig, unit: Int, label: String?)
	abstract fun draw(canvas: Canvas)
	abstract fun updateStatus(event: MotionEvent, actionMasked: Int, cfg: EdenOverlayConfig): Boolean
	abstract fun contribute(out: EdenPadOut)
	abstract fun reset()

	open fun setOpacity(alpha: Int) { paint.alpha = alpha }

	fun layout(min: Point, span: Point) = setCenter((data.posX * span.x + min.x).toInt(), (data.posY * span.y + min.y).toInt())

	fun storePosition(min: Point, span: Point)
	{
		if(span.x <= 0 || span.y <= 0)
			return
		data.posX = ((bounds.centerX() - min.x) / span.x.toDouble()).coerceIn(0.0, 1.0)
		data.posY = ((bounds.centerY() - min.y) / span.y.toDouble()).coerceIn(0.0, 1.0)
	}

	open fun setCenter(cx: Int, cy: Int)
	{
		val halfW = bounds.width() / 2
		val halfH = bounds.height() / 2
		bounds.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
	}

	open fun hitTest(x: Int, y: Int) = bounds.contains(x, y)

	fun dragBy(dx: Int, dy: Int, snap: Boolean, gridSize: Int)
	{
		var cx = bounds.centerX() + dx
		var cy = bounds.centerY() + dy
		if(snap)
		{
			cx = EdenGeometry.snapToGrid(cx, gridSize)
			cy = EdenGeometry.snapToGrid(cy, gridSize)
		}
		setCenter(cx, cy)
	}

	protected fun resizeTo(width: Int, height: Int)
	{
		val cx = if(bounds.isEmpty) width / 2 else bounds.centerX()
		val cy = if(bounds.isEmpty) height / 2 else bounds.centerY()
		bounds.set(cx - width / 2, cy - height / 2, cx + width / 2, cy + height / 2)
	}

	protected fun axisOf(touch: Float, center: Float, half: Float) = if(half <= 0f) 0f else (touch - center) / half

	protected fun isDown(a: Int) = a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_POINTER_DOWN
	protected fun isUp(a: Int) = a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_POINTER_UP || a == MotionEvent.ACTION_CANCEL

	/** Whether an up/cancel event ends this control's own pointer. */
	protected fun endsTracking(event: MotionEvent, a: Int) =
		isTracking && (a == MotionEvent.ACTION_CANCEL || trackId == event.getPointerId(event.actionIndex))
}

/** Any digital control: face buttons, shoulders, triggers, the menu row, PS, stick clicks, combos and macros. */
open class EdenButtonControl(def: EdenControlDef, data: EdenControlData) : EdenControl(def, data)
{
	private val round = def.kind == EdenKind.FACE || def.kind == EdenKind.PS || def.kind == EdenKind.STICK_CLICK || def.kind == EdenKind.MACRO
	private var normal: Bitmap? = null
	private var pressedBitmap: Bitmap? = null

	var pressed = false

	/** Whether to draw the pressed artwork. Macro buttons stay lit for a whole playback. */
	protected open val pressedVisual get() = pressed

	override fun build(cfg: EdenOverlayConfig, unit: Int, label: String?)
	{
		val size = max(8, (effectiveScale(cfg) * unit).toInt())
		fun render(pressed: Boolean): Bitmap = when(def.kind)
		{
			EdenKind.SHOULDER, EdenKind.COMBO -> PadPainter.pill(size, (size * 0.42f).toInt(), label, pressed)
			EdenKind.TRIGGER -> PadPainter.trigger(size, (size * 0.55f).toInt(), def.triggerSlot == TriggerSlot.LEFT, label, pressed)
			EdenKind.MENU -> PadPainter.capsule(size, (size * 1.6f).toInt(), def.glyph, pressed)
			else -> PadPainter.round(size, def.glyph, label, pressed)
		}
		normal = render(false)
		pressedBitmap = render(true)
		resizeTo(normal!!.width, normal!!.height)
	}

	override fun draw(canvas: Canvas)
	{
		val bmp = (if(pressedVisual) pressedBitmap else normal) ?: return
		canvas.drawBitmap(bmp, bounds.left.toFloat(), bounds.top.toFloat(), paint)
	}

	override fun hitTest(x: Int, y: Int): Boolean
	{
		if(!round)
			return bounds.contains(x, y)
		val radius = min(bounds.width(), bounds.height()) / 2f
		val dx = x - bounds.exactCenterX()
		val dy = y - bounds.exactCenterY()
		return dx * dx + dy * dy <= radius * radius
	}

	override fun updateStatus(event: MotionEvent, actionMasked: Int, cfg: EdenOverlayConfig): Boolean
	{
		if(isDown(actionMasked))
		{
			if(isTracking)
				return false
			val index = event.actionIndex
			if(!hitTest(event.getX(index).toInt(), event.getY(index).toInt()))
				return false
			pressed = true
			trackId = event.getPointerId(index)
			return true
		}
		if(isUp(actionMasked))
		{
			if(!endsTracking(event, actionMasked))
				return false
			pressed = false
			trackId = -1
			return true
		}
		return false
	}

	override fun contribute(out: EdenPadOut)
	{
		if(!pressed)
			return
		when(def.triggerSlot)
		{
			TriggerSlot.BOTH -> { out.l2 = UByte.MAX_VALUE; out.r2 = UByte.MAX_VALUE }
			TriggerSlot.LEFT -> out.l2 = UByte.MAX_VALUE
			TriggerSlot.RIGHT -> out.r2 = UByte.MAX_VALUE
			else -> out.buttons = out.buttons or def.buttonMask
		}
	}

	override fun reset()
	{
		pressed = false
		trackId = -1
	}
}

/** An analog stick: no dead zone, clamped to the unit circle, optional relative centring, double tap clicks it. */
class EdenStickControl(def: EdenControlDef, data: EdenControlData) : EdenControl(def, data)
{
	companion object
	{
		private const val KNOB_RATIO = 1.66f
		private const val DOUBLE_TAP_MS = 350L
	}

	private val rightStick = def == EdenControlDef.STICK_R
	private var ring: Bitmap? = null
	private var knob: Bitmap? = null
	private var knobPressed: Bitmap? = null
	private val knobPaint = Paint(Paint.FILTER_BITMAP_FLAG)
	private val virtBounds = Rect()

	private var pressed = false
	private var xAxis = 0f
	private var yAxis = 0f
	private var lastReleaseTime = 0L
	private var clicked = false
	var doubleTapClick = true

	override fun build(cfg: EdenOverlayConfig, unit: Int, label: String?)
	{
		val size = max(16, (effectiveScale(cfg) * unit).toInt())
		ring = PadPainter.stickRing(size)
		val knobSize = max(8, (size / KNOB_RATIO).toInt())
		knob = PadPainter.stickKnob(knobSize, false)
		knobPressed = PadPainter.stickKnob(knobSize, true)
		resizeTo(size, size)
		virtBounds.set(bounds)
	}

	override fun setOpacity(alpha: Int)
	{
		super.setOpacity(alpha)
		knobPaint.alpha = alpha
	}

	override fun setCenter(cx: Int, cy: Int)
	{
		super.setCenter(cx, cy)
		if(!pressed)
			virtBounds.set(bounds)
	}

	override fun draw(canvas: Canvas)
	{
		val ring = ring ?: return
		// The ring follows the finger while held, so only the floating one is drawn then
		val at = if(pressed) virtBounds else bounds
		canvas.drawBitmap(ring, at.left.toFloat(), at.top.toFloat(), paint)
		val current = (if(pressed) knobPressed else knob) ?: return
		val kx = virtBounds.centerX() + (xAxis * virtBounds.width() / 2) - current.width / 2
		val ky = virtBounds.centerY() + (yAxis * virtBounds.height() / 2) - current.height / 2
		canvas.drawBitmap(current, kx, ky, knobPaint)
	}

	override fun hitTest(x: Int, y: Int): Boolean
	{
		val radius = min(bounds.width(), bounds.height()) / 2f
		val dx = x - bounds.exactCenterX()
		val dy = y - bounds.exactCenterY()
		return dx * dx + dy * dy <= radius * radius
	}

	override fun updateStatus(event: MotionEvent, actionMasked: Int, cfg: EdenOverlayConfig): Boolean
	{
		if(isDown(actionMasked))
		{
			if(isTracking)
				return false
			val index = event.actionIndex
			val x = event.getX(index).toInt()
			val y = event.getY(index).toInt()
			if(!hitTest(x, y))
				return false
			pressed = true
			trackId = event.getPointerId(index)
			virtBounds.set(bounds)
			if(cfg.relativeStickCenter)
				virtBounds.offset(x - virtBounds.centerX(), y - virtBounds.centerY())
			if(doubleTapClick && SystemClock.uptimeMillis() - lastReleaseTime <= DOUBLE_TAP_MS)
				clicked = true
			return true
		}
		if(isUp(actionMasked))
		{
			if(!endsTracking(event, actionMasked))
				return false
			lastReleaseTime = SystemClock.uptimeMillis()
			reset()
			return true
		}
		if(!isTracking)
			return false
		val pointerIndex = event.findPointerIndex(trackId)
		if(pointerIndex < 0)
			return false
		val axisX = axisOf(event.getX(pointerIndex), virtBounds.exactCenterX(), virtBounds.width() / 2f)
		val axisY = axisOf(event.getY(pointerIndex), virtBounds.exactCenterY(), virtBounds.height() / 2f)
		val angle = atan2(axisY.toDouble(), axisX.toDouble())
		val radius = min(1.0, hypot(axisX.toDouble(), axisY.toDouble()))
		val newX = (cos(angle) * radius).toFloat()
		val newY = (sin(angle) * radius).toFloat()
		val changed = quantize(newX) != quantize(xAxis) || quantize(newY) != quantize(yAxis)
		xAxis = newX
		yAxis = newY
		return changed
	}

	override fun contribute(out: EdenPadOut)
	{
		// PlayStation Y grows downward, the same as the screen, so no inversion here
		val x = quantize(xAxis)
		val y = quantize(yAxis)
		if(rightStick)
		{
			out.rightX = x
			out.rightY = y
			if(clicked)
				out.buttons = out.buttons or ControllerState.BUTTON_R3
		}
		else
		{
			out.leftX = x
			out.leftY = y
			if(clicked)
				out.buttons = out.buttons or ControllerState.BUTTON_L3
		}
	}

	override fun reset()
	{
		pressed = false
		clicked = false
		xAxis = 0f
		yAxis = 0f
		trackId = -1
		virtBounds.set(bounds)
	}
}

fun quantize(v: Float): Short = (v.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()

/** The d-pad: eight directions from a per-axis threshold, drawn as four separate keys. */
class EdenDpadControl(def: EdenControlDef, data: EdenControlData) : EdenControl(def, data)
{
	companion object
	{
		const val AXIS_DEADZONE = 0.5f

		/** Direction bits for a touch offset, each axis -1..1. Bit 0 up, 1 down, 2 left, 3 right. */
		fun directionMask(axisX: Float, axisY: Float): Int =
			(if(axisY < -AXIS_DEADZONE) 1 else 0) or (if(axisY > AXIS_DEADZONE) 2 else 0) or
					(if(axisX < -AXIS_DEADZONE) 4 else 0) or (if(axisX > AXIS_DEADZONE) 8 else 0)
	}

	private var size = 0
	private val bitmaps = HashMap<Int, Bitmap>()
	private var mask = 0

	override fun build(cfg: EdenOverlayConfig, unit: Int, label: String?)
	{
		size = max(16, (effectiveScale(cfg) * unit).toInt())
		bitmaps.clear()
		resizeTo(size, size)
	}

	override fun draw(canvas: Canvas)
	{
		if(size == 0)
			return
		val bmp = bitmaps.getOrPut(mask) { PadPainter.dpad(size, mask) }
		canvas.drawBitmap(bmp, bounds.left.toFloat(), bounds.top.toFloat(), paint)
	}

	override fun updateStatus(event: MotionEvent, actionMasked: Int, cfg: EdenOverlayConfig): Boolean
	{
		if(isUp(actionMasked))
		{
			if(!endsTracking(event, actionMasked))
				return false
			val changed = mask != 0
			reset()
			return changed
		}
		if(isDown(actionMasked))
		{
			if(isTracking)
				return false
			val index = event.actionIndex
			val x = event.getX(index).toInt()
			val y = event.getY(index).toInt()
			if(!hitTest(x, y))
				return false
			trackId = event.getPointerId(index)
			return apply(x, y)
		}
		if(!isTracking || !cfg.dpadSlide)
			return false
		val pointerIndex = event.findPointerIndex(trackId)
		if(pointerIndex < 0)
			return false
		return apply(event.getX(pointerIndex).toInt(), event.getY(pointerIndex).toInt())
	}

	private fun apply(x: Int, y: Int): Boolean
	{
		val newMask = directionMask(axisOf(x.toFloat(), bounds.exactCenterX(), bounds.width() / 2f),
			axisOf(y.toFloat(), bounds.exactCenterY(), bounds.height() / 2f))
		val changed = newMask != mask
		mask = newMask
		return changed
	}

	override fun contribute(out: EdenPadOut)
	{
		if(mask and 1 != 0) out.buttons = out.buttons or ControllerState.BUTTON_DPAD_UP
		if(mask and 2 != 0) out.buttons = out.buttons or ControllerState.BUTTON_DPAD_DOWN
		if(mask and 4 != 0) out.buttons = out.buttons or ControllerState.BUTTON_DPAD_LEFT
		if(mask and 8 != 0) out.buttons = out.buttons or ControllerState.BUTTON_DPAD_RIGHT
	}

	override fun reset()
	{
		mask = 0
		trackId = -1
	}
}

/**
 * The PS5 touchpad. It owns a persistent [ControllerState]: touch ids must stay stable between
 * events, which a state rebuilt from zero on every emit could not do.
 */
class EdenTouchpadControl(def: EdenControlDef, data: EdenControlData, private val host: EdenHost) : EdenControl(def, data)
{
	companion object
	{
		private const val BUTTON_PRESS_MAX_MOVE_DP = 32f
		private const val SHORT_PRESS_MS = 200L
		private const val HOLD_DELAY_MS = 500L
	}

	private class Touch(val stateId: UByte, val startX: Float, val startY: Float, val density: Float)
	{
		var maxDist = 0f
		val moveInsignificant get() = maxDist < BUTTON_PRESS_MAX_MOVE_DP
		fun onMove(x: Float, y: Float) { maxDist = max(maxDist, hypot(x - startX, y - startY) / density) }
		lateinit var holdRunnable: Runnable
	}

	private val state = ControllerState()
	private val pointerTouches = HashMap<Int, Touch>()
	private var shortPressingTouches = listOf<Touch>()
	private var buttonHeld = false
	private var normal: Bitmap? = null
	private var pressedBitmap: Bitmap? = null
	private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFFFFF.toInt() }

	private val shortPressLift = Runnable {
		state.buttons = state.buttons and ControllerState.BUTTON_TOUCHPAD.inv()
		shortPressingTouches.forEach { state.stopTouch(it.stateId) }
		shortPressingTouches = listOf()
		host.requestRedraw()
		host.requestEmit()
	}

	override fun build(cfg: EdenOverlayConfig, unit: Int, label: String?)
	{
		val w = max(32, (effectiveScale(cfg) * unit).toInt())
		val h = max(16, w * ControllerState.TOUCHPAD_HEIGHT.toInt() / ControllerState.TOUCHPAD_WIDTH.toInt())
		normal = PadPainter.touchpad(w, h, false)
		pressedBitmap = PadPainter.touchpad(w, h, true)
		resizeTo(w, h)
	}

	override fun setOpacity(alpha: Int)
	{
		super.setOpacity(alpha)
		dotPaint.alpha = alpha
	}

	override fun draw(canvas: Canvas)
	{
		val clickDown = state.buttons and ControllerState.BUTTON_TOUCHPAD != 0U
		val bmp = (if(clickDown) pressedBitmap else normal) ?: return
		canvas.drawBitmap(bmp, bounds.left.toFloat(), bounds.top.toFloat(), paint)
		val radius = bounds.height() * 0.08f
		state.touches.forEach {
			if(it.id < 0)
				return@forEach
			canvas.drawCircle(bounds.left + bounds.width() * it.x.toFloat() / ControllerState.TOUCHPAD_WIDTH.toFloat(),
				bounds.top + bounds.height() * it.y.toFloat() / ControllerState.TOUCHPAD_HEIGHT.toFloat(), radius, dotPaint)
		}
	}

	private fun touchX(x: Float): UShort =
		(ControllerState.TOUCHPAD_WIDTH.toFloat() * (x - bounds.left) / bounds.width()).toInt()
			.coerceIn(0, ControllerState.TOUCHPAD_WIDTH.toInt() - 1).toUShort()

	private fun touchY(y: Float): UShort =
		(ControllerState.TOUCHPAD_HEIGHT.toFloat() * (y - bounds.top) / bounds.height()).toInt()
			.coerceIn(0, ControllerState.TOUCHPAD_HEIGHT.toInt() - 1).toUShort()

	/** Unlike the other controls this one takes several pointers at once. */
	override fun updateStatus(event: MotionEvent, actionMasked: Int, cfg: EdenOverlayConfig): Boolean
	{
		if(isDown(actionMasked))
		{
			val index = event.actionIndex
			if(!bounds.contains(event.getX(index).toInt(), event.getY(index).toInt()))
				return false
			val id = state.startTouch(touchX(event.getX(index)), touchY(event.getY(index))) ?: return false
			val touch = Touch(id, event.getX(index), event.getY(index), host.density)
			touch.holdRunnable = Runnable {
				if(!touch.moveInsignificant || buttonHeld)
					return@Runnable
				host.haptic(true)
				state.buttons = state.buttons or ControllerState.BUTTON_TOUCHPAD
				buttonHeld = true
				host.requestRedraw()
				host.requestEmit()
			}
			pointerTouches[event.getPointerId(index)] = touch
			if(!buttonHeld)
				host.post(touch.holdRunnable, HOLD_DELAY_MS)
			return true
		}
		if(isUp(actionMasked))
		{
			if(actionMasked == MotionEvent.ACTION_CANCEL)
			{
				val had = pointerTouches.isNotEmpty()
				reset()
				return had
			}
			val touch = pointerTouches.remove(event.getPointerId(event.actionIndex)) ?: return false
			host.cancel(touch.holdRunnable)
			when
			{
				buttonHeld ->
				{
					buttonHeld = false
					state.buttons = state.buttons and ControllerState.BUTTON_TOUCHPAD.inv()
					state.stopTouch(touch.stateId)
				}
				touch.moveInsignificant ->
				{
					shortPressingTouches = shortPressingTouches + touch
					host.cancel(shortPressLift)
					state.buttons = state.buttons or ControllerState.BUTTON_TOUCHPAD
					host.post(shortPressLift, SHORT_PRESS_MS)
				}
				else -> state.stopTouch(touch.stateId)
			}
			return true
		}
		var changed = false
		pointerTouches.forEach { (pointerId, touch) ->
			val index = event.findPointerIndex(pointerId)
			if(index < 0)
				return@forEach
			touch.onMove(event.getX(index), event.getY(index))
			if(state.setTouchPos(touch.stateId, touchX(event.getX(index)), touchY(event.getY(index))))
				changed = true
		}
		return changed
	}

	/** Pointers stay owned by the touchpad until they lift, so the overlay must keep feeding it moves. */
	val hasPointers get() = pointerTouches.isNotEmpty()

	override fun contribute(out: EdenPadOut)
	{
		out.buttons = out.buttons or (state.buttons and ControllerState.BUTTON_TOUCHPAD)
		for(i in 0 until 2)
		{
			out.touches[i].id = state.touches[i].id
			out.touches[i].x = state.touches[i].x
			out.touches[i].y = state.touches[i].y
		}
	}

	override fun reset()
	{
		pointerTouches.values.forEach { host.cancel(it.holdRunnable) }
		pointerTouches.clear()
		host.cancel(shortPressLift)
		shortPressingTouches = listOf()
		buttonHeld = false
		state.buttons = state.buttons and ControllerState.BUTTON_TOUCHPAD.inv()
		state.touches.forEach { it.id = -1 }
		trackId = -1
	}
}
