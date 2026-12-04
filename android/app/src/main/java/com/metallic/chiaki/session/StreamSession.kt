// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.session

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.util.Log
import android.view.*
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.metallic.chiaki.common.LogManager
import com.metallic.chiaki.lib.*
import com.metallic.chiaki.psn.PsnAccount
import java.util.concurrent.Executors

sealed class StreamState
object StreamStateIdle: StreamState()
object StreamStateConnecting: StreamState()
object StreamStateConnected: StreamState()
data class StreamStateCreateError(val error: CreateError): StreamState()
data class StreamStateQuit(val reason: QuitReason, val reasonString: String?): StreamState()
/** The stream could not be started for a reason that is explained by [message]. */
data class StreamStateFailed(val message: String, val retryable: Boolean = false): StreamState()
data class StreamStateLoginPinRequest(val pinIncorrect: Boolean): StreamState()
/** The connection was lost (or could not be established while recovering) and a new attempt is scheduled. */
data class StreamStateReconnecting(val attempt: Int, val reason: QuitReason?): StreamState()

/**
 * Owns the native session of a stream.
 *
 * Everything that can block (creating, stopping, joining and freeing the native session) runs on a
 * single dedicated thread shared by the whole process. Because it is a single thread, a new session is
 * never created before the previous one has been completely torn down, which is what used to leave
 * the console in a state where reconnecting was impossible.
 *
 * Every session start/stop bumps [generation]. Events of an older generation are dropped, so a late
 * QUIT event of a session we stopped ourselves can never be mistaken for a quit of the current one.
 */
class StreamSession(context: Context, val connectInfo: ConnectInfo, val logManager: LogManager, val logVerbose: Boolean, val input: StreamInput)
{
	companion object
	{
		private const val TAG = "StreamSession"

		private const val REST_MODE_SEND_DELAY_MS = 600L
		private const val RECONNECT_TOTAL_MS = 60_000L
		private const val RP_IN_USE_TOTAL_MS = 45_000L
		private const val RP_IN_USE_RETRY_MS = 5_000L
		private const val RECONNECT_FIRST_DELAY_MS = 1_000L
		private const val RECONNECT_MAX_DELAY_MS = 8_000L

		private val executor = Executors.newSingleThreadExecutor { r ->
			Thread(r, "chiaki-session").also { it.isDaemon = true }
		}
	}

	private val appContext = context.applicationContext
	private val mainHandler = Handler(Looper.getMainLooper())

	private val lock = Any()
	private var generation = 0 // guarded by lock
	private var active = false // guarded by lock: a session exists or is being created for the current generation
	private var nativeSession: Session? = null // guarded by lock
	private var pendingHolepunch = 0L // guarded by lock: PSN connection that is being established

	private val _state = MutableLiveData<StreamState>(StreamStateIdle)
	val state: LiveData<StreamState> get() = _state
	private val _rumbleState = MutableLiveData<RumbleEvent>(RumbleEvent(0U, 0U))
	val rumbleState: LiveData<RumbleEvent> get() = _rumbleState
	private val _ledState = MutableLiveData<LedEvent>()
	val ledState: LiveData<LedEvent> get() = _ledState

	/** Scales the console's rumble to the haptic intensity set in its system settings (0..1). */
	@Volatile private var rumbleMultiplier = 1.0f

	private val _motionReset = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
	/** The console asks to re-center motion controls. */
	val motionReset: kotlinx.coroutines.flow.SharedFlow<Unit> get() = _motionReset

	private val _keyboard = kotlinx.coroutines.flow.MutableSharedFlow<KeyboardEvent>(extraBufferCapacity = 16)
	/** The console opens, edits or closes its text input. */
	val keyboard: kotlinx.coroutines.flow.SharedFlow<KeyboardEvent> get() = _keyboard

	fun keyboardSetText(text: String) { synchronized(lock) { nativeSession?.keyboardSetText(text) } }
	fun keyboardAccept() { synchronized(lock) { nativeSession?.keyboardAccept() } }
	fun keyboardReject() { synchronized(lock) { nativeSession?.keyboardReject() } }

	@Volatile private var surface: Surface? = null

	private var connected = false // main thread
	private var reconnectAttempt = 0 // main thread; > 0 while recovering
	private var reconnectStartMs = 0L // main thread
	private var reconnectRunnable: Runnable? = null // main thread

	private var wifiLock: WifiManager.WifiLock? = null
	private var networkCallback: ConnectivityManager.NetworkCallback? = null

	init
	{
		input.controllerStateChangedCallback = {
			// native calls happen under the lock so the session can't be freed underneath them
			synchronized(lock) { nativeSession?.setControllerState(it) }
		}
	}

	// ---------------------------------------------------------------------------------------------
	// Lifecycle (main thread)
	// ---------------------------------------------------------------------------------------------

	private val backgroundTimeout = Runnable {
		Log.i(TAG, "Background grace period elapsed, closing stream")
		shutdown()
	}

	/** Starts the stream if it is not running yet. Also cancels a pending background shutdown. */
	fun resume()
	{
		mainHandler.removeCallbacks(backgroundTimeout)
		startSession()
	}

	/** Called when the UI is no longer visible. The stream stays alive for the configured grace period. */
	fun enterBackground()
	{
		mainHandler.removeCallbacks(backgroundTimeout)
		if(synchronized(lock) { active })
			mainHandler.postDelayed(backgroundTimeout, com.metallic.chiaki.common.Preferences(appContext).backgroundGraceSeconds * 1000L)
	}

	/** Until this uptime, a rest mode message is still being sent and the session must stay up. */
	private var restModeDeadline = 0L // main thread
	private val deferredShutdown = Runnable { shutdown() }

	/** Whether a stream is up right now: not connecting, recovering from a drop, or already over. */
	val isStreaming: Boolean get() = connected && reconnectAttempt == 0 && _state.value == StreamStateConnected

	/**
	 * Puts the console into rest mode, then stops like [shutdown]. For leaving the stream on purpose:
	 * the message is only queued, so the teardown waits until the control connection has sent it, even
	 * when the screen and its ViewModel are already gone.
	 */
	fun sleepConsoleAndShutdown()
	{
		synchronized(lock) { nativeSession?.gotoBed() }
		restModeDeadline = SystemClock.uptimeMillis() + REST_MODE_SEND_DELAY_MS
		shutdown()
	}

	/** Stops everything immediately. Never blocks: the native teardown runs on the session thread. */
	fun shutdown()
	{
		val pending = restModeDeadline - SystemClock.uptimeMillis()
		if(pending > 0)
		{
			// A rest mode message is on its way: finish stopping once it has been sent
			mainHandler.removeCallbacks(deferredShutdown)
			mainHandler.postDelayed(deferredShutdown, pending)
			return
		}
		mainHandler.removeCallbacks(backgroundTimeout)
		cancelReconnect()
		reconnectAttempt = 0
		connected = false
		stopMonitoring()
		teardown()
		_state.value = StreamStateIdle
	}

	fun pause() = enterBackground()

	private fun startSession()
	{
		val gen: Int
		synchronized(lock) {
			if(active)
				return
			active = true
			gen = ++generation
		}
		connected = false
		if(reconnectAttempt == 0)
			_state.value = StreamStateConnecting
		startMonitoring()
		executor.execute { startNative(gen) }
	}

	/** Detaches the current native session and schedules its teardown. */
	private fun teardown()
	{
		val s: Session?
		synchronized(lock) {
			generation++
			active = false
			s = nativeSession
			nativeSession = null
			// abort a PSN connection that is still being established
			if(pendingHolepunch != 0L)
				PsnNative.holepunchCancel(pendingHolepunch)
		}
		if(s != null)
			executor.execute {
				s.stop()
				s.dispose()
			}
	}

	private fun startNative(gen: Int)
	{
		synchronized(lock) { if(gen != generation) return }

		var holepunch = 0L
		var psnAccountId: ByteArray? = null
		val psn = connectInfo.psn
		if(psn != null)
		{
			val account = PsnAccount.get(appContext)
			val token = account.validAccessToken()
			psnAccountId = account.psnAccountId
			if(token == null || psnAccountId == null)
			{
				postState(gen, StreamStateFailed(appContext.getString(com.metallic.chiaki.R.string.stream_psn_login_required)))
				return
			}
			holepunch = PsnNative.holepunchCreate(token)
			if(holepunch == 0L)
			{
				postState(gen, StreamStateFailed(appContext.getString(com.metallic.chiaki.R.string.stream_psn_failed, "init"), retryable = true))
				return
			}
			val abandoned = synchronized(lock) {
				if(gen != generation) true else { pendingHolepunch = holepunch; false }
			}
			if(abandoned)
			{
				PsnNative.holepunchFree(holepunch)
				return
			}
			val result = PsnNative.holepunchConnect(holepunch, psn.duid, connectInfo.ps5)
			val stale = synchronized(lock) {
				pendingHolepunch = 0L // from here on it can't be cancelled any more
				gen != generation
			}
			if(!result.isSuccess || stale)
			{
				PsnNative.holepunchFree(holepunch)
				if(!stale)
					postState(gen, StreamStateFailed(appContext.getString(com.metallic.chiaki.R.string.stream_psn_failed, result.toString()), retryable = true))
				return
			}
		}

		// The native session owns the holepunch session from here on, also if creating it fails
		val s = try
		{
			Session(connectInfo, logManager.createNewFile().file.absolutePath, logVerbose, holepunch, psnAccountId)
		}
		catch(e: CreateError)
		{
			postState(gen, StreamStateCreateError(e))
			return
		}

		s.eventCallback = { handleEvent(gen, it) }

		val keep = synchronized(lock) {
			if(gen == generation)
			{
				nativeSession = s
				true
			}
			else
				false
		}
		if(!keep)
		{
			s.dispose()
			return
		}

		val startResult = s.start()
		if(!startResult.isSuccess)
		{
			Log.e(TAG, "Failed to start session: $startResult")
			postState(gen, StreamStateCreateError(CreateError(startResult)))
			return
		}

		// Read the surface under the lock: surfaceDestroyed() clears it and releases the decoder under the same lock
		synchronized(lock) {
			val surface = surface
			if(surface != null && gen == generation)
				nativeSession?.setSurface(surface)
		}
	}

	// ---------------------------------------------------------------------------------------------
	// Events (any thread -> main thread)
	// ---------------------------------------------------------------------------------------------

	private fun postState(gen: Int, state: StreamState)
	{
		mainHandler.post {
			if(synchronized(lock) { gen == generation })
				onStateFromSession(state)
		}
	}

	private fun handleEvent(gen: Int, event: Event)
	{
		if(synchronized(lock) { gen != generation })
			return
		when(event)
		{
			is ConnectedEvent -> postState(gen, StreamStateConnected)
			is QuitEvent -> postState(gen, StreamStateQuit(event.reason, event.reasonString))
			is LoginPinRequestEvent -> postState(gen, StreamStateLoginPinRequest(event.pinIncorrect))
			is RumbleEvent ->
			{
				val m = rumbleMultiplier
				_rumbleState.postValue(RumbleEvent((event.left.toInt() * m).toInt().toUByte(), (event.right.toInt() * m).toInt().toUByte()))
			}
			is HapticIntensityEvent -> rumbleMultiplier = when(event.level)
			{
				0 -> 0.0f
				2 -> 0.5f
				3 -> 0.33f
				else -> 1.0f
			}
			is MotionResetEvent -> _motionReset.tryEmit(Unit)
			is KeyboardEvent -> _keyboard.tryEmit(event)
			is LedEvent -> _ledState.postValue(event)
		}
	}

	/** Main thread, only for the current generation. */
	private fun onStateFromSession(state: StreamState)
	{
		when(state)
		{
			is StreamStateConnected ->
			{
				connected = true
				reconnectAttempt = 0
				_state.value = state
			}
			is StreamStateFailed ->
			{
				// A PSN connection that can't be established right now (e.g. while the phone switches networks)
				// is retried like a lost stream, but only when we are already recovering.
				if(!(state.retryable && scheduleBackoffRetry(false, null)))
				{
					stopMonitoring()
					_state.value = state
				}
			}
			is StreamStateQuit ->
			{
				if(!tryScheduleReconnect(state.reason))
				{
					stopMonitoring()
					_state.value = state
				}
			}
			else -> _state.value = state
		}
	}

	// ---------------------------------------------------------------------------------------------
	// Automatic reconnect
	// ---------------------------------------------------------------------------------------------

	private fun shouldRetry(reason: QuitReason): Boolean
	{
		if(!reason.isError)
			return false
		return when(reason.value)
		{
			QuitReason.SESSION_REQUEST_RP_VERSION_MISMATCH,
			QuitReason.PSN_REGIST_FAILED -> false
			// Console is still releasing the previous session
			QuitReason.SESSION_REQUEST_RP_IN_USE -> true
			// The console ended the session on purpose (e.g. ended from its menu, or another client took over).
			// Only keep going if we are already in the middle of recovering.
			QuitReason.STREAM_CONNECTION_REMOTE_DISCONNECTED -> reconnectAttempt > 0
			// Anything else only counts as a recoverable drop if it happened mid-stream or while already recovering
			else -> connected || reconnectAttempt > 0
		}
	}

	private fun tryScheduleReconnect(reason: QuitReason): Boolean
	{
		if(!shouldRetry(reason))
			return false
		return scheduleBackoffRetry(reason.value == QuitReason.SESSION_REQUEST_RP_IN_USE, reason)
	}

	/** Schedules the next attempt with backoff. @return false when the retry budget is used up (or there is nothing to recover) */
	private fun scheduleBackoffRetry(inUse: Boolean, reason: QuitReason?): Boolean
	{
		if(reason == null && reconnectAttempt == 0)
			return false

		val now = android.os.SystemClock.elapsedRealtime()
		if(reconnectAttempt == 0)
			reconnectStartMs = now
		val budget = if(inUse) RP_IN_USE_TOTAL_MS else RECONNECT_TOTAL_MS
		if(now - reconnectStartMs > budget)
		{
			Log.w(TAG, "Giving up reconnecting after ${now - reconnectStartMs} ms")
			reconnectAttempt = 0
			return false
		}

		reconnectAttempt++
		connected = false
		val delay = if(inUse) RP_IN_USE_RETRY_MS
			else minOf(RECONNECT_MAX_DELAY_MS, RECONNECT_FIRST_DELAY_MS shl minOf(reconnectAttempt - 1, 3))
		Log.i(TAG, "Connection lost (${reason}), reconnect attempt $reconnectAttempt in $delay ms")
		scheduleReconnect(delay, reason)
		return true
	}

	private fun scheduleReconnect(delayMs: Long, reason: QuitReason?)
	{
		teardown() // the old native session is torn down before any new one is created
		_state.value = StreamStateReconnecting(reconnectAttempt, reason)
		cancelReconnect()
		val r = Runnable {
			reconnectRunnable = null
			startSession()
		}
		reconnectRunnable = r
		mainHandler.postDelayed(r, delayMs)
	}

	private fun cancelReconnect()
	{
		reconnectRunnable?.let { mainHandler.removeCallbacks(it) }
		reconnectRunnable = null
	}

	// ---------------------------------------------------------------------------------------------
	// Network monitoring + Wi-Fi lock
	// ---------------------------------------------------------------------------------------------

	private fun startMonitoring()
	{
		if(wifiLock == null)
		{
			try
			{
				val wm = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
				val mode = if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
					WifiManager.WIFI_MODE_FULL_LOW_LATENCY
				else
					@Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
				wifiLock = wm?.createWifiLock(mode, "chiaki:stream")?.also {
					it.setReferenceCounted(false)
					it.acquire()
				}
			}
			catch(e: Exception)
			{
				Log.w(TAG, "Failed to acquire Wi-Fi lock", e)
			}
		}

		if(networkCallback == null)
		{
			val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
			val cb = object: ConnectivityManager.NetworkCallback()
			{
				override fun onLost(network: Network)
				{
					mainHandler.post { onNetworkLost() }
				}

				override fun onAvailable(network: Network)
				{
					mainHandler.post { onNetworkAvailable() }
				}
			}
			try
			{
				cm.registerDefaultNetworkCallback(cb)
				networkCallback = cb
			}
			catch(e: Exception)
			{
				Log.w(TAG, "Failed to register network callback", e)
			}
		}
	}

	private fun stopMonitoring()
	{
		wifiLock?.let { if(it.isHeld) it.release() }
		wifiLock = null
		networkCallback?.let {
			try
			{
				(appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.unregisterNetworkCallback(it)
			}
			catch(e: Exception) {}
		}
		networkCallback = null
	}

	private fun onNetworkLost()
	{
		val wasActive = synchronized(lock) { active }
		if(!wasActive || !connected)
			return
		// Don't wait for the native timeout: the stream is certainly dead.
		Log.i(TAG, "Default network lost while streaming")
		val reason = QuitReason(QuitReason.STREAM_CONNECTION_TIMEOUT)
		reconnectStartMs = android.os.SystemClock.elapsedRealtime()
		reconnectAttempt = 1
		connected = false
		scheduleReconnect(RECONNECT_FIRST_DELAY_MS, reason)
	}

	private fun onNetworkAvailable()
	{
		// A network came back while we were waiting for the next attempt: don't wait any longer
		val pending = reconnectRunnable ?: return
		mainHandler.removeCallbacks(pending)
		mainHandler.postDelayed(pending, 500)
	}

	// ---------------------------------------------------------------------------------------------
	// Surface / input
	// ---------------------------------------------------------------------------------------------

	fun attachToSurfaceView(surfaceView: SurfaceView)
	{
		surfaceView.holder.addCallback(object: SurfaceHolder.Callback {
			override fun surfaceCreated(holder: SurfaceHolder) { }

			override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int)
			{
				val surface = holder.surface
				val hadSurface = this@StreamSession.surface != null
				if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
				{
					// Lets the 120 Hz panel pick a refresh rate that is a multiple of the stream's frame rate
					try { surface.setFrameRate(connectInfo.videoProfile.maxFPS.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE) }
					catch(e: Exception) { Log.w(TAG, "setFrameRate failed", e) }
				}
				this@StreamSession.surface = surface
				synchronized(lock) {
					nativeSession?.let {
						it.setSurface(surface)
						// A fresh decoder can only start at a keyframe
						if(!hadSurface && connected)
							it.requestIdr()
					}
				}
			}

			override fun surfaceDestroyed(holder: SurfaceHolder)
			{
				// The decoder must have let go of the surface before this returns
				this@StreamSession.surface = null
				synchronized(lock) { nativeSession?.setSurface(null) }
			}
		})
	}

	/** Safe to call from the main thread at any time. */
	fun getStats(): Session.Stats? = synchronized(lock) { if(connected) nativeSession?.getStats() else null }

	/** Opens the PS home screen on the console. */
	fun goHome() { executor.execute { synchronized(lock) { nativeSession?.goHome() } } }

	/**
	 * Puts the console into rest mode and ends the stream.
	 * The message is queued by the library before we stop, it is delivered first.
	 */
	fun sleepConsoleAndQuit()
	{
		synchronized(lock) { nativeSession?.gotoBed() }
		// The message is only queued. Keep the session up for a moment so the control connection can send it
		// before it is stopped, then end the stream like a normal quit (the UI finishes on STOPPED).
		mainHandler.postDelayed({
			shutdown()
			_state.value = StreamStateQuit(QuitReason(QuitReason.STOPPED), null)
		}, REST_MODE_SEND_DELAY_MS)
	}

	fun setLoginPin(pin: String)
	{
		synchronized(lock) { nativeSession?.setLoginPin(pin) }
	}
}
