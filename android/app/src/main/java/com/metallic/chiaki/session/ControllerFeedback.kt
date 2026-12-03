// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.session

import android.graphics.Color
import android.hardware.input.InputManager
import android.hardware.lights.Light
import android.hardware.lights.LightState
import android.hardware.lights.LightsManager
import android.hardware.lights.LightsRequest
import android.os.Build
import android.os.CombinedVibration
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice

/**
 * Sends rumble and lightbar colour to the physical gamepad that is currently being used.
 * Needs Android 12 (API 31); on older versions or when there is no gamepad nothing is done and
 * the caller falls back to the phone's vibrator.
 */
class ControllerFeedback
{
	@Volatile var deviceId: Int = -1

	private var lightsSession: LightsManager.LightsSession? = null
	private var lightsDeviceId = -1

	private fun device(): InputDevice? =
		if(deviceId < 0) null else InputDevice.getDevice(deviceId)

	/** @return true if the rumble was delivered to a gamepad */
	fun rumble(left: Int, right: Int): Boolean
	{
		if(Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
			return false
		val dev = device() ?: return false
		val manager = dev.vibratorManager
		val ids = manager.vibratorIds
		if(ids.isEmpty())
			return false

		manager.cancel()
		if(left == 0 && right == 0)
			return true
		try
		{
			val effect = { amp: Int -> VibrationEffect.createOneShot(1000, amp.coerceIn(1, 255)) }
			val combined = if(ids.size >= 2 && left > 0 && right > 0)
				CombinedVibration.startParallel()
					.addVibrator(ids[0], effect(left))
					.addVibrator(ids[1], effect(right))
					.combine()
			else
				CombinedVibration.createParallel(effect(maxOf(left, right)))
			manager.vibrate(combined)
		}
		catch(e: Exception)
		{
			return false
		}
		return true
	}

	fun setLightbar(red: Int, green: Int, blue: Int)
	{
		if(Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
			return
		val dev = device() ?: return
		try
		{
			val manager = dev.lightsManager
			val light = manager.lights.firstOrNull { it.type == Light.LIGHT_TYPE_INPUT && it.hasRgbControl() } ?: return
			if(lightsSession == null || lightsDeviceId != dev.id)
			{
				lightsSession?.close()
				lightsSession = manager.openSession()
				lightsDeviceId = dev.id
			}
			lightsSession?.requestLights(
				LightsRequest.Builder()
					.addLight(light, LightState.Builder().setColor(Color.rgb(red, green, blue)).build())
					.build())
		}
		catch(e: Exception)
		{
		}
	}

	fun release()
	{
		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
		{
			try { device()?.vibratorManager?.cancel() } catch(e: Exception) {}
			try { lightsSession?.close() } catch(e: Exception) {}
		}
		lightsSession = null
		lightsDeviceId = -1
	}
}
