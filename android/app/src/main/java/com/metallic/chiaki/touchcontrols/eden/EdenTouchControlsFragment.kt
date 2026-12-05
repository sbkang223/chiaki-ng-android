// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.touchcontrols.eden

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.Observer
import com.metallic.chiaki.R
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.session.StreamInput
import com.metallic.chiaki.stream.StreamViewModel
import com.metallic.chiaki.touchcontrols.TouchControlsFragment
import androidx.lifecycle.ViewModelProvider

/** The Eden-style, freely arrangeable pad with a DualSense look. Chosen in Settings > Controls. */
class EdenTouchControlsFragment : TouchControlsFragment()
{
	private var padView: EdenOscView? = null
	private var macros: EdenMacroEngine? = null
	private var padHidden = false
	private var input: StreamInput? = null

	private val backCallback = object: OnBackPressedCallback(false)
	{
		override fun handleOnBackPressed()
		{
			if(padView?.handleBackPressed() != true)
				return
			updateBackCallback()
		}
	}

	private fun updateBackCallback()
	{
		backCallback.isEnabled = padView?.canHandleBack == true
	}

	override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View
	{
		val context = requireContext()
		val prefs = Preferences(context)
		val root = FrameLayout(context)

		val handler = Handler(Looper.getMainLooper())
		val scheduler = object: MacroScheduler
		{
			override fun postDelayed(runnable: Runnable, delayMs: Long) { handler.postDelayed(runnable, delayMs) }
			override fun remove(runnable: Runnable) { handler.removeCallbacks(runnable) }
		}

		lateinit var view: EdenOscView
		val engine = EdenMacroEngine(MacroStore(context), scheduler, { SystemClock.uptimeMillis() }) {
			view.emitState()
			view.invalidate()
			updateBackCallback()
		}
		view = EdenOscView(context) { ownControllerState = it }
		view.updateConfig(EdenOverlayConfig.from(prefs))
		view.macros = engine
		view.store = EdenControlStore(context)
		view.editModeListener = object: EdenOscView.EditModeListener
		{
			override fun onEditModeChanged(editing: Boolean) = updateBackCallback()
		}
		view.scaleRequestListener = object: EdenOscView.ScaleRequestListener
		{
			override fun onScaleRequested(data: EdenControlData, bounds: android.graphics.Rect) =
				EdenDialogs.showScale(context, view, data)
		}
		padView = view
		macros = engine
		root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

		val density = resources.displayMetrics.density
		val gear = ImageButton(context).apply {
			setImageResource(R.drawable.ic_settings)
			setColorFilter(Color.WHITE)
			background = GradientDrawable().apply {
				shape = GradientDrawable.OVAL
				setColor(0x66000000)
			}
			contentDescription = getString(R.string.eden_settings)
			alpha = 0.6f
			setOnClickListener { EdenDialogs.showSettings(context, view, engine, prefs) { toggleEdit(view) } }
			setOnLongClickListener { togglePadVisibility(view); true }
		}
		root.addView(gear, FrameLayout.LayoutParams((36 * density).toInt(), (36 * density).toInt(), Gravity.TOP or Gravity.END).apply {
			topMargin = (52 * density).toInt()
			marginEnd = (12 * density).toInt()
		})

		requireActivity().onBackPressedDispatcher.addCallback(this, backCallback)
		return root
	}

	override fun onViewCreated(view: View, savedInstanceState: Bundle?)
	{
		super.onViewCreated(view, savedInstanceState)
		onScreenControlsEnabled?.observe(viewLifecycleOwner, Observer {
			if(!it)
				padView?.releaseAllInput()
			view.visibility = if(it) View.VISIBLE else View.GONE
		})
		// Let a physical gamepad button start a macro
		input = ViewModelProvider(requireActivity())[StreamViewModel::class.java].input.also { it.macroTrigger = macros }
	}

	override fun releaseAllInput()
	{
		padView?.releaseAllInput()
	}

	private fun toggleEdit(view: EdenOscView)
	{
		view.setEditing(!view.editing)
		updateBackCallback()
	}

	private fun togglePadVisibility(view: EdenOscView)
	{
		padHidden = !padHidden
		if(padHidden)
			view.releaseAllInput()
		view.visibility = if(padHidden) View.INVISIBLE else View.VISIBLE
	}

	override fun onPause()
	{
		// Anything held would stay latched on the console while the app is away
		padView?.releaseAllInput()
		super.onPause()
	}

	override fun onDestroyView()
	{
		input?.macroTrigger = null
		input = null
		padView?.releaseAllInput()
		backCallback.remove()
		padView = null
		macros = null
		super.onDestroyView()
	}
}
