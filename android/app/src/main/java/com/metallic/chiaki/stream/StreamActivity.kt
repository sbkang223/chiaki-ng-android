// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.stream

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.util.Rational
import android.graphics.Matrix
import android.os.*
import com.metallic.chiaki.discovery.DiscoveryManager
import android.view.*
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.metallic.chiaki.R
import com.metallic.chiaki.common.Preferences
import com.metallic.chiaki.common.ext.viewModelFactory
import com.metallic.chiaki.databinding.ActivityStreamBinding
import com.metallic.chiaki.lib.ConnectInfo
import com.metallic.chiaki.lib.ConnectVideoProfile
import com.metallic.chiaki.lib.ControllerState
import com.metallic.chiaki.lib.KeyboardEvent
import com.metallic.chiaki.lib.KeyboardEventKind
import com.metallic.chiaki.session.*
import com.metallic.chiaki.touchcontrols.DefaultTouchControlsFragment
import com.metallic.chiaki.touchcontrols.TouchControlsFragment
import com.metallic.chiaki.touchcontrols.TouchpadOnlyFragment
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.onEach
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.InputMethodManager
import kotlin.math.min

private sealed class DialogContents
private object StreamQuitDialog: DialogContents()
private object CreateErrorDialog: DialogContents()
private object PinRequestDialog: DialogContents()

class StreamActivity : AppCompatActivity()
{
	companion object
	{
		const val EXTRA_CONNECT_INFO = "connect_info"
		private const val HIDE_UI_TIMEOUT_MS = 2000L
		/** Time a console from rest mode needs before it accepts a connection. */
		private const val WAKEUP_RECONNECT_DELAY_MS = 12_000L
	}

	private lateinit var viewModel: StreamViewModel
	private lateinit var binding: ActivityStreamBinding
	private lateinit var insetsController: WindowInsetsControllerCompat

	private val uiVisibilityHandler = Handler(Looper.getMainLooper())

	private lateinit var gamepadMonitor: PhysicalGamepadMonitor
	private var inPictureInPicture = false
	/** Set when the user flips the on-screen controls switch while a gamepad hides them; cleared when a gamepad comes or goes. */
	private var controlsOverride: Boolean? = null

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)

		val connectInfo = IntentCompat.getParcelableExtra(intent, EXTRA_CONNECT_INFO, ConnectInfo::class.java)
		if(connectInfo == null)
		{
			finish()
			return
		}

		viewModel = ViewModelProvider(this, viewModelFactory {
			StreamViewModel(application, connectInfo)
		})[StreamViewModel::class.java]

		viewModel.input.observe(this)

		binding = ActivityStreamBinding.inflate(layoutInflater)
		setContentView(binding.root)

		if(savedInstanceState == null)
		{
			val padFragment: Fragment =
				if(Preferences(this).onScreenControlsStyle == Preferences.OnScreenControlsStyle.EDEN)
					com.metallic.chiaki.touchcontrols.eden.EdenTouchControlsFragment()
				else
					DefaultTouchControlsFragment()
			supportFragmentManager.beginTransaction()
				.replace(R.id.controlsFragment, padFragment)
				.commitNow()
		}

		if(connectInfo.ps5 && connectInfo.videoProfile.codec == com.metallic.chiaki.lib.Codec.CODEC_H265_HDR)
			window.colorMode = android.content.pm.ActivityInfo.COLOR_MODE_HDR

		WindowCompat.setDecorFitsSystemWindows(window, false)
		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
			window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
		insetsController = WindowCompat.getInsetsController(window, window.decorView)
		insetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

		ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { _, insets ->
			val systemBars = insets.isVisible(WindowInsetsCompat.Type.systemBars())
			if(systemBars)
				showOverlay()
			else
				hideOverlay()
			insets
		}

		viewModel.onScreenControlsEnabled.observe(this, Observer {
			if(binding.onScreenControlsSwitch.isChecked != it)
				binding.onScreenControlsSwitch.isChecked = it
			if(binding.onScreenControlsSwitch.isChecked)
				binding.touchpadOnlySwitch.isChecked = false
		})
		binding.onScreenControlsSwitch.setOnCheckedChangeListener { _, isChecked ->
			controlsOverride = isChecked
			updateControlsVisibility()
			viewModel.setOnScreenControlsEnabled(isChecked)
			showOverlay()
		}

		viewModel.touchpadOnlyEnabled.observe(this, Observer {
			if(binding.touchpadOnlySwitch.isChecked != it)
				binding.touchpadOnlySwitch.isChecked = it
			if(binding.touchpadOnlySwitch.isChecked)
				binding.onScreenControlsSwitch.isChecked = false
		})
		binding.touchpadOnlySwitch.setOnCheckedChangeListener { _, isChecked ->
			viewModel.setTouchpadOnlyEnabled(isChecked)
			showOverlay()
		}

		gamepadMonitor = PhysicalGamepadMonitor(this)
		lifecycleScope.launch {
			gamepadMonitor.present.collect {
				controlsOverride = null
				updateControlsVisibility()
			}
		}

		binding.homeButton.setOnClickListener {
			viewModel.session.goHome()
			showOverlay()
		}
		binding.sleepButton.setOnClickListener {
			// the stream ends (and this screen closes) a moment later, once the console has been told
			viewModel.session.sleepConsoleAndQuit()
		}

		binding.statsSwitch.isChecked = viewModel.preferences.statsOverlayEnabled
		binding.statsSwitch.setOnCheckedChangeListener { _, isChecked ->
			viewModel.preferences.statsOverlayEnabled = isChecked
			updateStatsPolling()
			showOverlay()
		}

		binding.displayModeToggle.addOnButtonCheckedListener { _, _, _ ->
			adjustStreamViewAspect()
			showOverlay()
		}

		//viewModel.session.attachToTextureView(textureView)
		viewModel.session.attachToSurfaceView(binding.surfaceView)
		viewModel.session.state.observe(this, Observer { this.stateChanged(it) })
		adjustStreamViewAspect()
		binding.surfaceView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updatePipParams() }

		viewModel.session.motionReset.onEach { viewModel.input.resetMotion() }.launchIn(lifecycleScope)
		viewModel.session.keyboard.onEach { handleKeyboardEvent(it) }.launchIn(lifecycleScope)

		viewModel.session.ledState.observe(this, Observer {
			viewModel.input.feedback.setLightbar(it.red, it.green, it.blue)
		})

		if(Preferences(this).rumbleEnabled)
		{
			val vibrator = getSystemService(VIBRATOR_SERVICE) as Vibrator
			viewModel.session.rumbleState.observe(this, Observer {
				// Prefer the gamepad that is in use, fall back to the phone
				if(viewModel.input.feedback.rumble(it.left.toInt(), it.right.toInt()))
					return@Observer
				val amplitude = min(255, (it.left.toInt() + it.right.toInt()) / 2)
				vibrator.cancel()
				if(amplitude == 0)
					return@Observer
				if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
					vibrator.vibrate(VibrationEffect.createOneShot(1000, amplitude))
				else
					vibrator.vibrate(1000)
			})
		}
	}

	// There is more than one touch controls fragment (on-screen controls and touchpad only). Every one of them
	// has to stay subscribed: cancelling the previous subscription when the next fragment attaches silently
	// disabled the buttons and sticks. Their states are merged into one.
	private val controlsJobs = mutableMapOf<Fragment, Job>()
	private val controlsStates = mutableMapOf<Fragment, ControllerState>()

	override fun onAttachFragment(fragment: Fragment)
	{
		super.onAttachFragment(fragment)
		if(fragment is TouchControlsFragment)
		{
			controlsJobs.remove(fragment)?.cancel()
			controlsJobs[fragment] = fragment.controllerState
				.onEach {
					controlsStates[fragment] = it
					viewModel.input.touchControllerState = controlsStates.values.reduce { a, b -> a or b }
				}
				.launchIn(lifecycleScope)
			fragment.onScreenControlsEnabled = viewModel.onScreenControlsEnabled
			if(fragment is TouchpadOnlyFragment)
				fragment.touchpadOnlyEnabled = viewModel.touchpadOnlyEnabled
		}
	}

	private val statsHandler = Handler(Looper.getMainLooper())
	private val statsRunnable = object: Runnable
	{
		override fun run()
		{
			val stats = viewModel.session.getStats()
			if(stats != null)
				binding.statsText.text = getString(R.string.stream_stats_format, stats.bitrateMbps, stats.packetLoss * 100.0, stats.rttMs, stats.framesLost)
			statsHandler.postDelayed(this, 1000)
		}
	}

	private fun updateStatsPolling()
	{
		statsHandler.removeCallbacks(statsRunnable)
		val enabled = viewModel.preferences.statsOverlayEnabled
		binding.statsText.isVisible = enabled
		if(enabled)
			statsHandler.post(statsRunnable)
	}

	override fun onResume()
	{
		super.onResume()
		hideSystemUI()
		viewModel.session.resume()
		updateStatsPolling()
		updatePipParams()
	}

	// ---------------------------------------------------------------------------------------------
	// Picture-in-picture: only while a stream is up, never while connecting or reconnecting
	// ---------------------------------------------------------------------------------------------

	private fun canEnterPip(): Boolean =
		Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
			&& packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
			&& viewModel.preferences.pipEnabled
			&& viewModel.session.isStreaming

	private fun buildPipParams(): PictureInPictureParams
	{
		val builder = PictureInPictureParams.Builder()
		val profile = viewModel.session.connectInfo.videoProfile
		if(profile.width > 0 && profile.height > 0)
			builder.setAspectRatio(Rational(profile.width, profile.height))
		val rect = Rect()
		if(binding.surfaceView.getGlobalVisibleRect(rect) && !rect.isEmpty)
			builder.setSourceRectHint(rect)
		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
		{
			builder.setAutoEnterEnabled(canEnterPip())
			builder.setSeamlessResizeEnabled(true)
		}
		return builder.build()
	}

	private fun updatePipParams()
	{
		if(Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE))
			return
		try { setPictureInPictureParams(buildPipParams()) }
		catch(e: IllegalStateException) { /* activity is going away */ }
	}

	override fun onUserLeaveHint()
	{
		super.onUserLeaveHint()
		// Android 12+ enters on its own through auto-enter
		if(Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S && canEnterPip() && !isFinishing)
			enterPictureInPictureMode(buildPipParams())
	}

	override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration)
	{
		super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
		inPictureInPicture = isInPictureInPictureMode
		updateControlsVisibility()
		// The touchpad-only layer is full screen and sits above the pad: it may only come back when the
		// touchpad-only mode is on, otherwise it swallows every touch meant for the buttons.
		val touchpadOnlyOn = viewModel.touchpadOnlyEnabled.value == true
		findViewById<View>(R.id.touchpadOnlyFragment)?.visibility =
			if(isInPictureInPictureMode || !touchpadOnlyOn) View.GONE else View.VISIBLE
		if(isInPictureInPictureMode)
		{
			uiVisibilityHandler.removeCallbacks(hideSystemUIRunnable)
			binding.overlay.isGone = true
			binding.statsText.isGone = true
			binding.progressBar.isGone = true
		}
		else
		{
			if(lifecycle.currentState == Lifecycle.State.CREATED)
			{
				// The PiP window was dismissed: leave like the back button does
				exitStream()
				finish()
				return
			}
			updateStatsPolling()
			hideSystemUI()
		}
	}

	// ---------------------------------------------------------------------------------------------
	// Console text input: the console opens a text field, what is typed here goes back to it
	// ---------------------------------------------------------------------------------------------

	private var keyboardDialog: androidx.appcompat.app.AlertDialog? = null
	private var keyboardEdit: EditText? = null
	private var applyingConsoleText = false

	private fun setKeyboardText(text: String)
	{
		val edit = keyboardEdit ?: return
		if(edit.text.toString() == text)
			return
		applyingConsoleText = true
		edit.setText(text)
		edit.setSelection(edit.text.length)
		applyingConsoleText = false
	}

	private fun handleKeyboardEvent(event: KeyboardEvent)
	{
		when(event.kind)
		{
			KeyboardEventKind.OPEN ->
			{
				keyboardDialog?.dismiss()
				val edit = EditText(this)
				keyboardEdit = edit
				edit.setSingleLine(false)
				edit.addTextChangedListener(object: TextWatcher {
					override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
					override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
					override fun afterTextChanged(s: Editable?)
					{
						if(!applyingConsoleText)
							viewModel.session.keyboardSetText(s?.toString() ?: "")
					}
				})
				val dialog = MaterialAlertDialogBuilder(this)
					.setTitle(R.string.stream_keyboard_title)
					.setView(edit)
					.setPositiveButton(android.R.string.ok) { _, _ -> viewModel.session.keyboardAccept() }
					.setNegativeButton(android.R.string.cancel) { _, _ -> viewModel.session.keyboardReject() }
					.setOnCancelListener { viewModel.session.keyboardReject() }
					.create()
				dialog.setOnDismissListener { if(keyboardDialog === dialog) { keyboardDialog = null; keyboardEdit = null } }
				keyboardDialog = dialog
				dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
				dialog.show()
				setKeyboardText(event.text ?: "")
				edit.requestFocus()
				(getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
			}
			KeyboardEventKind.TEXT_CHANGE -> setKeyboardText(event.text ?: "")
			KeyboardEventKind.REMOTE_CLOSE -> keyboardDialog?.dismiss()
		}
	}

	/** Leaving a running stream on purpose: tears it down right away. */
	private fun exitStream()
	{
		// Errors and dropped streams never reach this with a live connection, so they don't put the console to sleep.
		if(viewModel.preferences.sleepOnExit && viewModel.session.isStreaming)
			viewModel.session.sleepConsoleAndShutdown()
		else
			viewModel.session.shutdown()
		viewModel.input.feedback.release()
	}

	override fun onPause()
	{
		super.onPause()
		statsHandler.removeCallbacks(statsRunnable)
		// Back button / finish(): tear down right away. Otherwise (home, screen off, folding) keep the
		// stream for a grace period, see onStop().
		if(isFinishing)
			exitStream()
	}

	override fun onStart()
	{
		super.onStart()
		gamepadMonitor.start()
	}

	override fun onStop()
	{
		super.onStop()
		gamepadMonitor.stop()
		if(isFinishing)
			viewModel.session.shutdown()
		else
			viewModel.session.enterBackground()
	}

	override fun onDestroy()
	{
		super.onDestroy()
		wakeupHandler.removeCallbacks(wakeupReconnectRunnable)
		controlsJobs.values.forEach { it.cancel() }
		controlsJobs.clear()
		controlsStates.clear()
	}

	private val wakeupHandler = Handler(Looper.getMainLooper())
	private val wakeupReconnectRunnable = Runnable { reconnect() }

	/** Wakes the console like the "Wakeup" entry of the console list, gives it time to boot, then connects again. */
	/** The pad is hidden in picture-in-picture, and while a physical gamepad is connected unless the user asked for it. */
	private fun updateControlsVisibility()
	{
		val hiddenByGamepad = Preferences(this).hideControlsWithGamepad && gamepadMonitor.present.value && controlsOverride != true
		val hide = inPictureInPicture || hiddenByGamepad
		binding.controlsFragment.visibility = if(hide) View.GONE else View.VISIBLE
		if(hide)
		{
			// Whatever was held on the hidden pad must not stay pressed on the console
			supportFragmentManager.fragments.filterIsInstance<TouchControlsFragment>().forEach { it.releaseAllInput() }
		}
	}

	private fun wakeupAndReconnect()
	{
		val info = viewModel.session.connectInfo
		dialogContents = null
		binding.progressBar.visibility = View.VISIBLE
		Toast.makeText(this, R.string.wakeup_waiting, Toast.LENGTH_LONG).show()
		Thread {
			DiscoveryManager.wakeupDirect(info.host, info.registKey, info.ps5)
		}.also { it.isDaemon = true }.start()
		wakeupHandler.removeCallbacks(wakeupReconnectRunnable)
		wakeupHandler.postDelayed(wakeupReconnectRunnable, WAKEUP_RECONNECT_DELAY_MS)
	}

	private fun reconnect()
	{
		dialogContents = null
		viewModel.session.shutdown()
		viewModel.session.resume()
	}

	private val hideSystemUIRunnable = Runnable { hideSystemUI() }

	private fun showOverlay()
	{
		binding.overlay.isVisible = true
		binding.overlay.animate()
			.alpha(1.0f)
			.setListener(object: AnimatorListenerAdapter()
			{
				override fun onAnimationEnd(animation: Animator)
				{
					binding.overlay.alpha = 1.0f
				}
			})
		uiVisibilityHandler.removeCallbacks(hideSystemUIRunnable)
		uiVisibilityHandler.postDelayed(hideSystemUIRunnable, HIDE_UI_TIMEOUT_MS)
	}

	private fun hideOverlay()
	{
		binding.overlay.animate()
			.alpha(0.0f)
			.setListener(object: AnimatorListenerAdapter()
			{
				override fun onAnimationEnd(animation: Animator)
				{
					binding.overlay.isGone = true
				}
			})
	}

	override fun onWindowFocusChanged(hasFocus: Boolean)
	{
		super.onWindowFocusChanged(hasFocus)
		if(hasFocus)
			hideSystemUI()
	}

	private fun hideSystemUI()
	{
		insetsController.hide(WindowInsetsCompat.Type.systemBars())
	}

	private var dialogContents: DialogContents? = null
	private var dialog: AlertDialog? = null
		set(value)
		{
			field = value
			if(value == null)
				dialogContents = null
		}

	private fun stateChanged(state: StreamState)
	{
		binding.progressBar.visibility = if(state == StreamStateConnecting || state is StreamStateReconnecting) View.VISIBLE else View.GONE
		updatePipParams()
		if(state is StreamStateReconnecting)
			Toast.makeText(this, getString(R.string.stream_reconnecting, state.attempt), Toast.LENGTH_SHORT).show()

		when(state)
		{
			is StreamStateQuit ->
			{
				if(dialogContents != StreamQuitDialog)
				{
					if(state.reason.isError)
					{
						dialog?.dismiss()
						val reasonStr = state.reasonString
						val dialog = MaterialAlertDialogBuilder(this)
							.setMessage(getString(R.string.alert_message_session_quit, state.reason.toString())
									+ (if(reasonStr != null) "\n$reasonStr" else ""))
							.setPositiveButton(R.string.action_reconnect) { _, _ ->
								dialog = null
								reconnect()
							}
							.apply {
								// Waking needs an address to send to: consoles reached through PSN have none
								if(viewModel.session.connectInfo.host.isNotBlank())
									setNeutralButton(R.string.action_wakeup_and_reconnect) { _, _ ->
										dialog = null
										wakeupAndReconnect()
									}
							}
							.setOnCancelListener {
								dialog = null
								finish()
							}
							.setNegativeButton(R.string.action_quit_session) { _, _ ->
								dialog = null
								finish()
							}
							.create()
						dialogContents = StreamQuitDialog
						dialog.show()
					}
					else
						finish()
				}
			}

			is StreamStateCreateError ->
			{
				if(dialogContents != CreateErrorDialog)
				{
					dialog?.dismiss()
					val dialog = MaterialAlertDialogBuilder(this)
						.setMessage(getString(R.string.alert_message_session_create_error, state.error.errorCode.toString()))
						.setOnDismissListener {
							dialog = null
							finish()
						}
						.setNegativeButton(R.string.action_quit_session) { _, _ -> }
						.create()
					dialogContents = CreateErrorDialog
					dialog.show()
				}
			}

			is StreamStateFailed ->
			{
				if(dialogContents != CreateErrorDialog)
				{
					dialog?.dismiss()
					val dialog = MaterialAlertDialogBuilder(this)
						.setMessage(state.message)
						.setOnDismissListener {
							dialog = null
							finish()
						}
						.setNegativeButton(R.string.action_quit_session) { _, _ -> }
						.create()
					dialogContents = CreateErrorDialog
					dialog.show()
				}
			}

			is StreamStateLoginPinRequest ->
			{
				if(dialogContents != PinRequestDialog)
				{
					dialog?.dismiss()

					val view = layoutInflater.inflate(R.layout.dialog_login_pin, null)
					val pinEditText = view.findViewById<EditText>(R.id.pinEditText)

					val dialog = MaterialAlertDialogBuilder(this)
						.setMessage(
							if(state.pinIncorrect)
								R.string.alert_message_login_pin_request_incorrect
							else
								R.string.alert_message_login_pin_request)
						.setView(view)
						.setPositiveButton(R.string.action_login_pin_connect) { _, _ ->
							dialog = null
							viewModel.session.setLoginPin(pinEditText.text.toString())
						}
						.setOnCancelListener {
							dialog = null
							finish()
						}
						.setNegativeButton(R.string.action_quit_session) { _, _ ->
							dialog = null
							finish()
						}
						.create()
					dialogContents = PinRequestDialog
					dialog.show()
				}
			}
			else ->{}
		}
	}

	private fun adjustTextureViewAspect(textureView: TextureView)
	{
		val trans = TextureViewTransform(viewModel.session.connectInfo.videoProfile, textureView)
		val resolution = trans.resolutionFor(TransformMode.fromButton(binding.displayModeToggle.checkedButtonId))
		Matrix().also {
			textureView.getTransform(it)
			it.setScale(resolution.width / trans.viewWidth, resolution.height / trans.viewHeight)
			it.postTranslate((trans.viewWidth - resolution.width) * 0.5f, (trans.viewHeight - resolution.height) * 0.5f)
			textureView.setTransform(it)
		}
	}

	private fun adjustSurfaceViewAspect()
	{
		val videoProfile = viewModel.session.connectInfo.videoProfile
		(binding.aspectRatioLayout.layoutParams as? android.widget.FrameLayout.LayoutParams)?.let {
			val gravity = Preferences(this).videoAlignment.gravity
			if(it.gravity != gravity)
			{
				it.gravity = gravity
				binding.aspectRatioLayout.layoutParams = it
			}
		}
		binding.aspectRatioLayout.aspectRatio = videoProfile.width.toFloat() / videoProfile.height.toFloat()
		binding.aspectRatioLayout.mode = TransformMode.fromButton(binding.displayModeToggle.checkedButtonId)
	}

	private fun adjustStreamViewAspect() = adjustSurfaceViewAspect()

	override fun dispatchKeyEvent(event: KeyEvent) = viewModel.input.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
	override fun onGenericMotionEvent(event: MotionEvent) = viewModel.input.onGenericMotionEvent(event) || super.onGenericMotionEvent(event)
}

enum class TransformMode
{
	FIT,
	STRETCH,
	ZOOM;

	companion object
	{
		fun fromButton(displayModeButtonId: Int)
			= when (displayModeButtonId)
			{
				R.id.display_mode_stretch_button -> STRETCH
				R.id.display_mode_zoom_button -> ZOOM
				else -> FIT
			}
	}
}

class TextureViewTransform(private val videoProfile: ConnectVideoProfile, private val textureView: TextureView)
{
	private val contentWidth : Float get() = videoProfile.width.toFloat()
	private val contentHeight : Float get() = videoProfile.height.toFloat()
	val viewWidth : Float get() = textureView.width.toFloat()
	val viewHeight : Float get() = textureView.height.toFloat()
	private val contentAspect : Float get() =  contentHeight / contentWidth

	fun resolutionFor(mode: TransformMode): Resolution
		= when(mode)
		{
			TransformMode.STRETCH -> strechedResolution
			TransformMode.ZOOM -> zoomedResolution
			TransformMode.FIT -> normalResolution
		}

	private val strechedResolution get() = Resolution(viewWidth, viewHeight)

	private val zoomedResolution get() =
		if(viewHeight > viewWidth * contentAspect)
		{
			val zoomFactor = viewHeight / contentHeight
			Resolution(contentWidth * zoomFactor, viewHeight)
		}
		else
		{
			val zoomFactor = viewWidth / contentWidth
			Resolution(viewWidth, contentHeight * zoomFactor)
		}

	private val normalResolution get() =
		if(viewHeight > viewWidth * contentAspect)
			Resolution(viewWidth, viewWidth * contentAspect)
		else
			Resolution(viewHeight / contentAspect, viewHeight)
}


data class Resolution(val width: Float, val height: Float)
