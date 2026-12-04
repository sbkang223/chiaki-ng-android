// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.touchcontrols.eden

import android.graphics.*
import kotlin.math.min

/**
 * Draws the pad's controls in the look of a DualSense: dark two-tone bodies with light grey glyphs.
 * Everything is rendered once into a bitmap by the controls, so opacity is only a paint alpha.
 */
object PadPainter
{
	private const val BODY_TOP = 0xFF3B3E48.toInt()
	private const val BODY_BOTTOM = 0xFF1B1C21.toInt()
	private const val BODY_TOP_PRESSED = 0xFF8A90A3.toInt()
	private const val BODY_BOTTOM_PRESSED = 0xFF565B6B.toInt()
	private const val RIM = 0xFF6A6E7C.toInt()
	private const val RIM_PRESSED = 0xFFD9DCE6.toInt()
	private const val GLYPH = 0xFFE4E6EC.toInt()
	private const val GLYPH_PRESSED = 0xFFFFFFFF.toInt()

	private fun bodyPaint(top: Float, bottom: Float, pressed: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		shader = LinearGradient(0f, top, 0f, bottom,
			if(pressed) BODY_TOP_PRESSED else BODY_TOP, if(pressed) BODY_BOTTOM_PRESSED else BODY_BOTTOM, Shader.TileMode.CLAMP)
	}

	private fun rimPaint(w: Float, pressed: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		style = Paint.Style.STROKE
		strokeWidth = max1(w * 0.025f)
		color = if(pressed) RIM_PRESSED else RIM
	}

	private fun glyphPaint(size: Float, pressed: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		style = Paint.Style.STROKE
		strokeWidth = max1(size * 0.075f)
		strokeCap = Paint.Cap.ROUND
		strokeJoin = Paint.Join.ROUND
		color = if(pressed) GLYPH_PRESSED else GLYPH
	}

	private fun textPaint(size: Float, pressed: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		textAlign = Paint.Align.CENTER
		typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
		textSize = size
		color = if(pressed) GLYPH_PRESSED else GLYPH
	}

	private fun max1(v: Float) = if(v < 1f) 1f else v

	private fun newBitmap(w: Int, h: Int) = Bitmap.createBitmap(maxOf(1, w), maxOf(1, h), Bitmap.Config.ARGB_8888)

	private fun drawLabel(c: Canvas, text: String, cx: Float, cy: Float, boxW: Float, boxH: Float, pressed: Boolean)
	{
		val p = textPaint(boxH * 0.5f, pressed)
		val width = p.measureText(text)
		if(width > boxW)
			p.textSize *= boxW / width
		c.drawText(text, cx, cy - (p.fontMetrics.ascent + p.fontMetrics.descent) / 2f, p)
	}

	/** Face buttons, PS, stick clicks, macros: a round dark button with a glyph or label. */
	fun round(size: Int, glyph: Glyph, label: String?, pressed: Boolean): Bitmap
	{
		val bmp = newBitmap(size, size)
		val c = Canvas(bmp)
		val s = size.toFloat()
		val inset = s * 0.03f
		val rect = RectF(inset, inset, s - inset, s - inset)
		c.drawOval(rect, bodyPaint(0f, s, pressed))
		c.drawOval(rect, rimPaint(s, pressed))
		val g = glyphPaint(s, pressed)
		val cx = s / 2f
		val cy = s / 2f
		val r = s * 0.2f
		when(glyph)
		{
			Glyph.CROSS -> {
				c.drawLine(cx - r, cy - r, cx + r, cy + r, g)
				c.drawLine(cx + r, cy - r, cx - r, cy + r, g)
			}
			Glyph.MOON -> c.drawCircle(cx, cy, r * 1.15f, g)
			Glyph.BOX -> c.drawRoundRect(RectF(cx - r, cy - r, cx + r, cy + r), r * 0.15f, r * 0.15f, g)
			Glyph.PYRAMID -> {
				val path = Path()
				path.moveTo(cx, cy - r * 1.15f)
				path.lineTo(cx + r * 1.1f, cy + r * 0.85f)
				path.lineTo(cx - r * 1.1f, cy + r * 0.85f)
				path.close()
				c.drawPath(path, g)
			}
			else -> if(label != null)
				drawLabel(c, label, cx, cy, s * 0.62f, s * 0.62f, pressed)
		}
		return bmp
	}

	/** L1/R1 (and combo chips): a flat pill. */
	fun pill(w: Int, h: Int, label: String?, pressed: Boolean): Bitmap
	{
		val bmp = newBitmap(w, h)
		val c = Canvas(bmp)
		val inset = h * 0.04f
		val rect = RectF(inset, inset, w - inset, h - inset)
		val radius = rect.height() / 2f
		c.drawRoundRect(rect, radius, radius, bodyPaint(0f, h.toFloat(), pressed))
		c.drawRoundRect(rect, radius, radius, rimPaint(h.toFloat(), pressed))
		if(label != null)
			drawLabel(c, label, w / 2f, h / 2f, w * 0.7f, h * 0.5f, pressed)
		return bmp
	}

	/** L2/R2: a trigger with a large curved outer top corner. */
	fun trigger(w: Int, h: Int, left: Boolean, label: String?, pressed: Boolean): Bitmap
	{
		val bmp = newBitmap(w, h)
		val c = Canvas(bmp)
		val inset = h * 0.04f
		val rect = RectF(inset, inset, w - inset, h - inset)
		val big = rect.height() * 1.0f
		val small = rect.height() * 0.22f
		val radii = if(left)
			floatArrayOf(big, big, small, small, small, small, small, small)
		else
			floatArrayOf(small, small, big, big, small, small, small, small)
		val path = Path().apply { addRoundRect(rect, radii, Path.Direction.CW) }
		c.drawPath(path, bodyPaint(0f, h.toFloat(), pressed))
		c.drawPath(path, rimPaint(h.toFloat(), pressed))
		if(label != null)
			drawLabel(c, label, w / 2f + (if(left) w * 0.06f else -w * 0.06f), h * 0.6f, w * 0.6f, h * 0.46f, pressed)
		return bmp
	}

	/** Create / Options: a small vertical capsule with a line glyph. */
	fun capsule(w: Int, h: Int, glyph: Glyph, pressed: Boolean): Bitmap
	{
		val bmp = newBitmap(w, h)
		val c = Canvas(bmp)
		val inset = w * 0.04f
		val rect = RectF(inset, inset, w - inset, h - inset)
		val radius = rect.width() / 2f
		c.drawRoundRect(rect, radius, radius, bodyPaint(0f, h.toFloat(), pressed))
		c.drawRoundRect(rect, radius, radius, rimPaint(w.toFloat(), pressed))
		val g = glyphPaint(w.toFloat(), pressed)
		val cx = w / 2f
		val cy = h / 2f
		val half = w * 0.2f
		val gap = w * 0.17f
		if(glyph == Glyph.OPTIONS)
		{
			for(i in -1..1)
				c.drawLine(cx - half, cy + i * gap, cx + half, cy + i * gap, g)
		}
		else
		{
			// Create: three lines with offset ends, hinting at the share icon
			c.drawLine(cx - half, cy - gap, cx + half * 0.4f, cy - gap, g)
			c.drawLine(cx - half * 0.4f, cy, cx + half, cy, g)
			c.drawLine(cx - half, cy + gap, cx + half * 0.4f, cy + gap, g)
		}
		return bmp
	}

	/** The d-pad: four separate arrow keys; those in [mask] (bit 0 up, 1 down, 2 left, 3 right) are lit. */
	fun dpad(size: Int, mask: Int): Bitmap
	{
		val bmp = newBitmap(size, size)
		val c = Canvas(bmp)
		val s = size.toFloat()
		// Keys stay clear of each other: the inner end sits past half a key width plus a gap from the centre
		val key = s * 0.30f
		val gap = s * 0.05f
		val inner = key / 2f + gap
		val outer = s * 0.49f
		val cx = s / 2f
		val cy = s / 2f
		val corner = key * 0.28f
		// small centre disc, clear of the keys
		c.drawCircle(cx, cy, inner * 0.55f, bodyPaint(0f, s, false))
		fun drawKey(rect: RectF, lit: Boolean, dx: Float, dy: Float)
		{
			c.drawRoundRect(rect, corner, corner, bodyPaint(rect.top, rect.bottom, lit))
			c.drawRoundRect(rect, corner, corner, rimPaint(s * 0.5f, lit))
			val g = glyphPaint(s * 0.6f, lit)
			val kx = rect.centerX()
			val ky = rect.centerY()
			val a = key * 0.2f
			val path = Path()
			// small chevron pointing outwards
			if(dx == 0f)
			{
				path.moveTo(kx - a, ky - dy * a * 0.5f)
				path.lineTo(kx, ky + dy * a * 0.5f)
				path.lineTo(kx + a, ky - dy * a * 0.5f)
			}
			else
			{
				path.moveTo(kx - dx * a * 0.5f, ky - a)
				path.lineTo(kx + dx * a * 0.5f, ky)
				path.lineTo(kx - dx * a * 0.5f, ky + a)
			}
			c.drawPath(path, g)
		}
		drawKey(RectF(cx - key / 2f, cy - outer, cx + key / 2f, cy - inner), mask and 1 != 0, 0f, -1f)
		drawKey(RectF(cx - key / 2f, cy + inner, cx + key / 2f, cy + outer), mask and 2 != 0, 0f, 1f)
		drawKey(RectF(cx - outer, cy - key / 2f, cx - inner, cy + key / 2f), mask and 4 != 0, -1f, 0f)
		drawKey(RectF(cx + inner, cy - key / 2f, cx + outer, cy + key / 2f), mask and 8 != 0, 1f, 0f)
		return bmp
	}

	/** Stick well: a ring with a recessed centre. */
	fun stickRing(size: Int): Bitmap
	{
		val bmp = newBitmap(size, size)
		val c = Canvas(bmp)
		val s = size.toFloat()
		val inset = s * 0.03f
		val rect = RectF(inset, inset, s - inset, s - inset)
		c.drawOval(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
			shader = RadialGradient(s / 2f, s / 2f, s / 2f, intArrayOf(0xFF0E0F12.toInt(), 0xFF1B1C21.toInt(), 0xFF3A3D47.toInt()),
				floatArrayOf(0.0f, 0.78f, 1f), Shader.TileMode.CLAMP)
		})
		c.drawOval(rect, rimPaint(s, false))
		return bmp
	}

	/** Stick cap: a dark dome with a concentric grip ring, lighter when held. */
	fun stickKnob(size: Int, pressed: Boolean): Bitmap
	{
		val bmp = newBitmap(size, size)
		val c = Canvas(bmp)
		val s = size.toFloat()
		val inset = s * 0.03f
		val rect = RectF(inset, inset, s - inset, s - inset)
		c.drawOval(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
			shader = RadialGradient(s * 0.42f, s * 0.38f, s * 0.62f,
				if(pressed) intArrayOf(0xFFB9BECE.toInt(), 0xFF6D7385.toInt()) else intArrayOf(0xFF4A4D58.toInt(), 0xFF1D1E23.toInt()),
				null, Shader.TileMode.CLAMP)
		})
		c.drawOval(rect, rimPaint(s, pressed))
		val grip = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			style = Paint.Style.STROKE
			strokeWidth = max1(s * 0.025f)
			color = if(pressed) 0x66FFFFFF else 0x44FFFFFF
		}
		c.drawCircle(s / 2f, s / 2f, s * 0.30f, grip)
		c.drawCircle(s / 2f, s / 2f, s * 0.18f, grip)
		return bmp
	}

	/** The touchpad: a wide rounded panel that is a little narrower along the bottom, like a DualSense. */
	fun touchpad(w: Int, h: Int, pressed: Boolean): Bitmap
	{
		val bmp = newBitmap(w, h)
		val c = Canvas(bmp)
		val wf = w.toFloat()
		val hf = h.toFloat()
		val inset = min(wf, hf) * 0.02f
		val path = Path()
		val top = inset
		val bottom = hf - inset
		val taper = wf * 0.04f
		val r = hf * 0.14f
		path.moveTo(inset + r, top)
		path.lineTo(wf - inset - r, top)
		path.quadTo(wf - inset, top, wf - inset, top + r)
		path.lineTo(wf - inset - taper, bottom - r)
		path.quadTo(wf - inset - taper, bottom, wf - inset - taper - r, bottom)
		path.lineTo(inset + taper + r, bottom)
		path.quadTo(inset + taper, bottom, inset + taper, bottom - r)
		path.lineTo(inset, top + r)
		path.quadTo(inset, top, inset + r, top)
		path.close()
		val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			shader = LinearGradient(0f, 0f, 0f, hf,
				if(pressed) 0xFF7A8094.toInt() else 0xFF2E3039.toInt(),
				if(pressed) 0xFF565B6B.toInt() else 0xFF1A1B20.toInt(), Shader.TileMode.CLAMP)
		}
		c.drawPath(path, fill)
		c.drawPath(path, rimPaint(hf * 1.5f, pressed))
		return bmp
	}
}
