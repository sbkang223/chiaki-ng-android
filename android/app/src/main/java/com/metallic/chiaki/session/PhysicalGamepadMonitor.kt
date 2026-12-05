package com.metallic.chiaki.session

import android.content.Context
import android.hardware.input.InputManager
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tells whether a physical gamepad is attached, and keeps that up to date while started.
 * Ported from the presence check of moonlight-android's ControllerHandler.
 */
class PhysicalGamepadMonitor(context: Context)
{
	private val inputManager = context.getSystemService(Context.INPUT_SERVICE) as InputManager
	private val _present = MutableStateFlow(isAnyGamepadAttached())
	val present: StateFlow<Boolean> get() = _present.asStateFlow()

	private val listener = object: InputManager.InputDeviceListener
	{
		override fun onInputDeviceAdded(deviceId: Int) = refresh()
		override fun onInputDeviceRemoved(deviceId: Int) = refresh()
		override fun onInputDeviceChanged(deviceId: Int) = refresh()
	}

	private var started = false

	fun start()
	{
		if(started)
			return
		started = true
		inputManager.registerInputDeviceListener(listener, null)
		refresh()
	}

	fun stop()
	{
		if(!started)
			return
		started = false
		inputManager.unregisterInputDeviceListener(listener)
	}

	/** Re-reads the device list; reports only when the answer changed. */
	fun refresh()
	{
		val now = isAnyGamepadAttached()
		if(_present.value != now)
		{
			Log.i(TAG, "Physical gamepad present: $now")
			_present.value = now
		}
	}

	private fun isAnyGamepadAttached(): Boolean =
		inputManager.inputDeviceIds.any { id -> InputDevice.getDevice(id)?.let(::isGamepad) == true }

	private fun isGamepad(device: InputDevice): Boolean
	{
		// Virtual devices have no hardware behind them (negative ids); TV remotes and keyboards report
		// SOURCE_KEYBOARD/SOURCE_DPAD only, so neither passes the source test below.
		if(device.isVirtual)
			return false
		val sources = device.sources
		val gamepad = sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD
		val joystick = sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
			&& (device.getMotionRange(MotionEvent.AXIS_X) != null || device.getMotionRange(MotionEvent.AXIS_HAT_X) != null)
		return gamepad || joystick
	}

	private companion object { const val TAG = "PhysicalGamepadMonitor" }
}
