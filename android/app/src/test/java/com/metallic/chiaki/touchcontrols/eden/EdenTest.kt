package com.metallic.chiaki.touchcontrols.eden

import com.metallic.chiaki.lib.ControllerState
import org.junit.Assert.*
import org.junit.Test

private class FakeScheduler : MacroScheduler
{
	var now = 0L
	private class Task(val at: Long, val runnable: Runnable)
	private val tasks = mutableListOf<Task>()
	override fun postDelayed(runnable: Runnable, delayMs: Long) { tasks.add(Task(now + delayMs, runnable)) }
	override fun remove(runnable: Runnable) { tasks.removeAll { it.runnable === runnable } }

	/** Advances time, running everything that comes due, in order. */
	fun advance(ms: Long)
	{
		val end = now + ms
		while(true)
		{
			val next = tasks.filter { it.at <= end }.minByOrNull { it.at } ?: break
			tasks.remove(next)
			now = next.at
			next.runnable.run()
		}
		now = end
	}
}

class MacroPlayerTest
{
	private fun chordNow(player: MacroPlayer): EdenPadOut = EdenPadOut().also { player.contribute(it) }

	@Test
	fun playsStepsInOrderWithDelayAndHold()
	{
		val s = FakeScheduler()
		val player = MacroPlayer(s) {}
		val macro = Macro("macro_1", "M1")
		macro.steps.add(MacroStep(ControllerState.BUTTON_CROSS.toInt(), 100, 50))
		macro.steps.add(MacroStep(ControllerState.BUTTON_MOON.toInt(), 30, 40))
		assertTrue(player.start(macro))

		s.advance(99)
		assertEquals(0U, chordNow(player).buttons)
		s.advance(2) // 101: first step pressed
		assertEquals(ControllerState.BUTTON_CROSS, chordNow(player).buttons)
		s.advance(50) // released
		assertEquals(0U, chordNow(player).buttons)
		s.advance(40) // second step (delay 30) is down
		assertEquals(ControllerState.BUTTON_MOON, chordNow(player).buttons)
		s.advance(100)
		assertFalse(player.isPlayingAnything())
	}

	@Test
	fun triggersAndStickClicksComeFirst()
	{
		val s = FakeScheduler()
		val player = MacroPlayer(s) {}
		val macro = Macro("macro_1", "M1")
		macro.steps.add(MacroStep(MacroButtons.R2_BIT or ControllerState.BUTTON_CROSS.toInt(), 0, 100))
		player.start(macro)

		s.advance(1) // modifiers alone
		var out = chordNow(player)
		assertEquals(UByte.MAX_VALUE, out.r2)
		assertEquals(0U, out.buttons)
		s.advance(MacroButtons.MODIFIER_LEAD_MS.toLong()) // whole chord
		out = chordNow(player)
		assertEquals(UByte.MAX_VALUE, out.r2)
		assertEquals(ControllerState.BUTTON_CROSS, out.buttons)
	}

	@Test
	fun repeatsUntilReleased()
	{
		val s = FakeScheduler()
		val player = MacroPlayer(s) {}
		val macro = Macro("macro_1", "M1").also { it.repeatWhileHeld = true }
		macro.steps.add(MacroStep(ControllerState.BUTTON_BOX.toInt(), 0, 25))
		player.start(macro)
		s.advance(1000)
		assertTrue(player.isPlaying("macro_1"))
		player.releaseHold("macro_1")
		s.advance(200)
		assertFalse(player.isPlaying("macro_1"))
	}

	@Test
	fun emptyMacroDoesNotStart()
	{
		assertFalse(MacroPlayer(FakeScheduler()) {}.start(Macro("macro_1", "M1")))
	}
}

class MacroRecorderTest
{
	@Test
	fun recordsChordsWithDelays()
	{
		var t = 0L
		val r = MacroRecorder { t }
		val cross = ControllerState.BUTTON_CROSS.toInt()
		val moon = ControllerState.BUTTON_MOON.toInt()
		r.sample(cross, 100)
		r.sample(cross or MacroButtons.L2_BIT, 120) // chord grows
		r.sample(0, 200)
		r.sample(moon, 500)
		t = 560
		val steps = r.finish()
		assertEquals(2, steps.size)
		assertEquals(cross or MacroButtons.L2_BIT, steps[0].buttons)
		assertEquals(0, steps[0].delayMs)
		assertEquals(100, steps[0].holdMs)
		assertEquals(moon, steps[1].buttons)
		assertEquals(300, steps[1].delayMs)
		assertEquals(60, steps[1].holdMs)
	}
}

class EdenStoreTest
{
	@Test
	fun macrosRoundTrip()
	{
		val macro = Macro("macro_2", "AB").also { it.repeatWhileHeld = true }
		macro.steps.add(MacroStep(MacroButtons.L2_BIT or 1, 40, 60))
		val decoded = MacroStore.decodeMacros(MacroStore.encodeMacros(listOf(macro)))["macro_2"]!!
		assertEquals("AB", decoded.name)
		assertTrue(decoded.repeatWhileHeld)
		assertEquals(1, decoded.steps.size)
		assertEquals(MacroButtons.L2_BIT or 1, decoded.steps[0].buttons)
		assertEquals(40, decoded.steps[0].delayMs)
		assertEquals(60, decoded.steps[0].holdMs)
	}

	@Test
	fun bindingsRoundTrip()
	{
		val decoded = MacroStore.decodeBindings(MacroStore.encodeBindings(mapOf(96 to "macro_1", 103 to "macro_3")))
		assertEquals("macro_1", decoded[96])
		assertEquals("macro_3", decoded[103])
	}

	@Test
	fun layoutRoundTripAndDefaults()
	{
		val defaults = EdenControlStore.decode(null, 1920, 1080, 1080)
		assertEquals(EdenControlDef.values().size, defaults.size)
		defaults.first { it.id == "dpad" }.apply { posX = 0.123; enabled = false; scale = 2f }
		val back = EdenControlStore.decode(EdenControlStore.encode(defaults), 1920, 1080, 1080)
		val dpad = back.first { it.id == "dpad" }
		assertEquals(0.123, dpad.posX, 1e-9)
		assertFalse(dpad.enabled)
		assertEquals(2f, dpad.scale, 0f)
	}

	@Test
	fun garbageFallsBackToDefaults()
	{
		assertEquals(EdenControlDef.values().size, EdenControlStore.decode("not json", 1920, 1080, 1080).size)
	}
}

class EdenControlsTest
{
	@Test
	fun dpadDirections()
	{
		assertEquals(0, EdenDpadControl.directionMask(0f, 0f))
		assertEquals(1, EdenDpadControl.directionMask(0f, -0.9f))
		assertEquals(2 or 8, EdenDpadControl.directionMask(0.8f, 0.8f))
		assertEquals(4, EdenDpadControl.directionMask(-0.9f, 0.1f))
	}

	@Test
	fun stickQuantizeClamps()
	{
		assertEquals(Short.MAX_VALUE, quantize(1.5f))
		assertEquals((-Short.MAX_VALUE).toShort(), quantize(-2f))
		assertEquals(0.toShort(), quantize(0f))
	}

	@Test
	fun defaultPositionsAnchorToEdges()
	{
		val unit = EdenGeometry.referenceUnit(1920, 1080)
		assertEquals(1080, unit)
		assertTrue(EdenControlDef.STICK_L.defaultPosX(1920, unit) < 0.5)
		assertTrue(EdenControlDef.BUTTON_CROSS.defaultPosX(1920, unit) > 0.5)
		assertEquals(0.5, EdenControlDef.TOUCHPAD.defaultPosX(1920, unit), 1e-9)
		// a squarish screen shrinks the unit so the bottom row still fits
		assertTrue(EdenGeometry.referenceUnit(1200, 1000) < 1000)
	}

	@Test
	fun unitIsCappedToAPhonesPhysicalSize()
	{
		val density = 2.625f
		val cap = (EdenGeometry.MAX_UNIT_DP * density).toInt()
		// phone: 1080x2400 at 420dpi is 411dp on its short side, below the cap, so unchanged
		assertEquals(1080, EdenGeometry.referenceUnit(2400, 1080, cap))
		// Fold8 inner, landscape and portrait: 704dp short side is capped to 440dp
		assertEquals(cap, EdenGeometry.referenceUnit(2448, 1848, cap))
		assertEquals(cap, EdenGeometry.referenceUnit(1848, 2448, cap))
		// Fold8 cover in portrait uses its width
		assertEquals(1248, EdenGeometry.referenceUnit(1248, 1972, 1320))
	}

	@Test
	fun portraitKeepsTheFaceDiamondSquare()
	{
		// cover display, portrait: a diamond has equal horizontal and vertical spread
		val w = 1248; val h = 1972; val unit = EdenGeometry.referenceUnit(w, h)
		fun x(d: EdenControlDef) = d.defaultPosX(w, unit, true) * w
		fun y(d: EdenControlDef) = d.defaultPosY(h, unit, true) * h
		val horizontal = x(EdenControlDef.BUTTON_MOON) - x(EdenControlDef.BUTTON_BOX)
		val vertical = y(EdenControlDef.BUTTON_CROSS) - y(EdenControlDef.BUTTON_PYRAMID)
		assertEquals(horizontal, vertical, 1.0)
		// and the two tiers sit below the shoulders
		assertTrue(y(EdenControlDef.STICK_L) > y(EdenControlDef.DPAD))
		assertTrue(y(EdenControlDef.DPAD) > y(EdenControlDef.BUTTON_L1))
	}

	@Test
	fun everyControlHasAPortraitSpot()
	{
		EdenControlDef.values().forEach { assertNotNull(it.id, EdenControlDef.PORTRAIT[it]) }
	}

	@Test
	fun landscapeDefaultsOnAPhoneAreUnchanged()
	{
		// unit == height on 16:9, so edge-anchored offsets equal the old plain fractions
		val unit = EdenGeometry.referenceUnit(1920, 1080)
		assertEquals(0.78, EdenControlDef.STICK_L.defaultPosY(1080, unit), 1e-6)
		assertEquals(0.29, EdenControlDef.BUTTON_L2.defaultPosY(1080, unit), 1e-6)
	}

	@Test
	fun snapRoundsToNearestGridLine()
	{
		assertEquals(64, EdenGeometry.snapToGrid(50, 32))
		assertEquals(-32, EdenGeometry.snapToGrid(-20, 32))
	}

	@Test
	fun padStateKeepsTouchIds()
	{
		val out = EdenPadOut()
		out.touches[0].id = 5
		out.touches[0].x = 100U
		val a = out.toControllerState()
		out.touches[0].x = 101U
		val b = out.toControllerState()
		assertEquals(5.toByte(), a.touches[0].id)
		assertEquals(5.toByte(), b.touches[0].id)
		assertNotEquals(a, b)
	}
}
