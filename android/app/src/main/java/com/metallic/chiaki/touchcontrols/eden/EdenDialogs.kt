// SPDX-FileCopyrightText: Copyright 2025 Eden Emulator Project
// SPDX-License-Identifier: GPL-3.0-or-later

package com.metallic.chiaki.touchcontrols.eden

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.metallic.chiaki.R
import com.metallic.chiaki.common.Preferences

/** The pad's menus, all built in code. */
object EdenDialogs
{
	private fun dp(context: Context, v: Int) = (v * context.resources.displayMetrics.density).toInt()

	private fun column(context: Context) = LinearLayout(context).apply {
		orientation = LinearLayout.VERTICAL
		val pad = dp(context, 20)
		setPadding(pad, dp(context, 8), pad, 0)
	}

	private fun scroll(content: View, context: Context) = ScrollView(context).apply { addView(content) }

	/** The gear's panel. */
	fun showSettings(context: Context, view: EdenOscView, macros: EdenMacroEngine, prefs: Preferences, toggleEdit: () -> Unit)
	{
		val items = arrayOf(
			context.getString(if(view.editing) R.string.eden_done else R.string.eden_edit_layout),
			context.getString(R.string.eden_buttons),
			context.getString(R.string.eden_size_opacity),
			context.getString(R.string.eden_macros),
			context.getString(R.string.eden_bindings),
			context.getString(R.string.eden_reset_layout))
		MaterialAlertDialogBuilder(context)
			.setTitle(R.string.eden_settings)
			.setItems(items) { _, which ->
				when(which)
				{
					0 -> toggleEdit()
					1 -> showToggle(context, view)
					2 -> showSizeOpacity(context, view, prefs)
					3 -> showMacroList(context, view, macros)
					4 -> showBindings(context, macros)
					5 -> MaterialAlertDialogBuilder(context)
						.setMessage(R.string.eden_reset_layout_confirm)
						.setPositiveButton(R.string.eden_reset_layout) { _, _ ->
							view.store?.resetAll()
							view.store = view.store // reloads defaults
						}
						.setNegativeButton(android.R.string.cancel, null)
						.show()
				}
			}
			.show()
	}

	/** Which controls are shown. */
	fun showToggle(context: Context, view: EdenOscView)
	{
		val defs = view.currentLayout().mapNotNull { d -> EdenControlDef.fromId(d.id)?.let { it to d } }
			.filter { it.first.kind != EdenKind.MACRO || view.macros != null }
		val names = defs.map { (def, _) -> nameOf(context, def) }.toTypedArray()
		val checked = defs.map { it.second.enabled }.toBooleanArray()
		MaterialAlertDialogBuilder(context)
			.setTitle(R.string.eden_buttons)
			.setMultiChoiceItems(names, checked) { _, which, isChecked -> checked[which] = isChecked }
			.setPositiveButton(android.R.string.ok) { _, _ ->
				defs.forEachIndexed { i, (_, data) -> data.enabled = checked[i] }
				view.saveLayout()
				view.refreshControls()
			}
			.setNegativeButton(android.R.string.cancel, null)
			.show()
	}

	private fun nameOf(context: Context, def: EdenControlDef): String = when(def)
	{
		EdenControlDef.TOUCHPAD -> context.getString(R.string.eden_touchpad)
		EdenControlDef.STICK_L -> context.getString(R.string.eden_left_stick)
		EdenControlDef.STICK_R -> context.getString(R.string.eden_right_stick)
		EdenControlDef.DPAD -> context.getString(R.string.eden_dpad)
		EdenControlDef.BUTTON_CROSS -> "✕ Cross"
		EdenControlDef.BUTTON_MOON -> "○ Circle"
		EdenControlDef.BUTTON_BOX -> "□ Square"
		EdenControlDef.BUTTON_PYRAMID -> "△ Triangle"
		EdenControlDef.BUTTON_SHARE -> "Create"
		EdenControlDef.BUTTON_OPTIONS -> "Options"
		else -> def.label ?: def.id
	}

	/** Global size and opacity, previewed live. */
	fun showSizeOpacity(context: Context, view: EdenOscView, prefs: Preferences)
	{
		val col = column(context)
		fun slider(title: Int, from: Float, to: Float, value: Float, onChange: (Int) -> Unit)
		{
			col.addView(TextView(context).apply { setText(title) })
			col.addView(Slider(context).apply {
				valueFrom = from
				valueTo = to
				stepSize = 1f
				this.value = value.coerceIn(from, to)
				addOnChangeListener { _, v, fromUser -> if(fromUser) onChange(v.toInt()) }
			})
		}
		slider(R.string.preferences_eden_scale_title, 50f, 200f, prefs.edenScale.toFloat()) {
			prefs.edenScale = it
			view.updateConfig(EdenOverlayConfig.from(prefs))
		}
		slider(R.string.preferences_eden_opacity_title, 10f, 100f, prefs.edenOpacity.toFloat()) {
			prefs.edenOpacity = it
			view.updateConfig(EdenOverlayConfig.from(prefs))
		}
		col.addView(SwitchCompat(context).apply {
			setText(R.string.preferences_eden_snap_to_grid_title)
			isChecked = prefs.edenSnapToGrid
			setOnCheckedChangeListener { _, checked ->
				prefs.edenSnapToGrid = checked
				view.updateConfig(EdenOverlayConfig.from(prefs))
			}
		})
		MaterialAlertDialogBuilder(context)
			.setTitle(R.string.eden_size_opacity)
			.setView(col)
			.setPositiveButton(android.R.string.ok, null)
			.show()
	}

	/** Size of one control, from a tap in edit mode. */
	fun showScale(context: Context, view: EdenOscView, data: EdenControlData)
	{
		val col = column(context)
		val label = TextView(context)
		fun update(scale: Float) { label.text = context.getString(R.string.eden_scale_format, (scale * 100).toInt()) }
		update(data.scale)
		col.addView(label)
		var current = data.scale
		col.addView(Slider(context).apply {
			valueFrom = EdenControlData.MIN_SCALE * 100
			valueTo = EdenControlData.MAX_SCALE * 100
			stepSize = 5f
			value = (data.scale * 100).coerceIn(valueFrom, valueTo)
			addOnChangeListener { _, v, fromUser ->
				if(fromUser)
				{
					current = v / 100f
					update(current)
				}
			}
		})
		MaterialAlertDialogBuilder(context)
			.setTitle(R.string.eden_size)
			.setView(col)
			.setPositiveButton(android.R.string.ok) { _, _ -> view.setControlScale(data, current) }
			.setNegativeButton(android.R.string.cancel, null)
			.show()
	}

	// ---- macros ----

	fun showMacroList(context: Context, view: EdenOscView, engine: EdenMacroEngine)
	{
		val defs = EdenControlDef.macroDefs()
		val items = defs.map { def ->
			val macro = engine.store.get(def.id)
			val summary = if(macro == null || macro.isEmpty) context.getString(R.string.eden_macro_empty)
				else context.getString(R.string.eden_macro_summary, macro.steps.size, macro.totalDurationMs())
			"${def.label}  ${macro?.name ?: ""}  —  $summary"
		}.toTypedArray()
		MaterialAlertDialogBuilder(context)
			.setTitle(R.string.eden_macros)
			.setItems(items) { _, which -> showMacroEdit(context, view, engine, defs[which], null) }
			.setNegativeButton(android.R.string.cancel, null)
			.show()
	}

	private fun showMacroEdit(context: Context, view: EdenOscView, engine: EdenMacroEngine, def: EdenControlDef, working: Macro?)
	{
		val macro = working ?: engine.store.getOrCreate(def).copy()
		val col = column(context)
		val nameField = EditText(context).apply {
			setText(macro.name)
			hint = def.label
			filters = arrayOf(InputFilter.LengthFilter(Macro.MAX_NAME_LENGTH))
			inputType = InputType.TYPE_CLASS_TEXT
		}
		col.addView(nameField)
		val repeat = SwitchCompat(context).apply {
			setText(R.string.eden_macro_repeat)
			isChecked = macro.repeatWhileHeld
		}
		col.addView(repeat)
		val stepsBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
		col.addView(stepsBox)

		lateinit var dialog: AlertDialog
		fun capture() {
			macro.name = Macro.sanitizeName(nameField.text.toString(), def.label ?: "M")
			macro.repeatWhileHeld = repeat.isChecked
		}
		fun reopen() { dialog.dismiss(); showMacroEdit(context, view, engine, def, macro) }
		fun fillSteps()
		{
			stepsBox.removeAllViews()
			if(macro.steps.isEmpty())
				stepsBox.addView(TextView(context).apply { setText(R.string.eden_macro_empty); setPadding(0, dp(context, 12), 0, dp(context, 12)) })
			macro.steps.forEachIndexed { i, step ->
				stepsBox.addView(TextView(context).apply {
					text = context.getString(R.string.eden_macro_step_format, i + 1, MacroButtons.describe(step.buttons), step.delayMs, step.holdMs)
					setPadding(0, dp(context, 10), 0, dp(context, 10))
					setOnClickListener { capture(); showStepEdit(context, macro, i) { reopen() } }
				})
			}
		}
		fillSteps()

		fun actionRow(vararg actions: Pair<Int, () -> Unit>) = LinearLayout(context).apply {
			orientation = LinearLayout.HORIZONTAL
			actions.forEach { (title, action) ->
				addView(com.google.android.material.button.MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
					setText(title)
					setOnClickListener { action() }
				}, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
			}
		}
		fun record(append: Boolean)
		{
			capture()
			dialog.dismiss()
			view.releaseAllInput()
			engine.startRecording { recorded ->
				if(!append)
					macro.steps.clear()
				macro.steps.addAll(recorded)
				showMacroEdit(context, view, engine, def, macro)
			}
			view.invalidate()
		}
		col.addView(actionRow(
			R.string.eden_macro_record to { record(false) },
			R.string.eden_macro_append to { record(true) },
			R.string.eden_macro_add_step to {
				capture()
				macro.steps.add(MacroStep(0, MacroStep.DEFAULT_DELAY_MS, MacroStep.DEFAULT_HOLD_MS))
				showStepEdit(context, macro, macro.steps.size - 1) { reopen() }
			}))
		col.addView(actionRow(
			R.string.eden_macro_test to { capture(); engine.play(macro.copy().also { it.repeatWhileHeld = false }) },
			R.string.eden_macro_clear to { capture(); macro.steps.clear(); fillSteps() }))

		dialog = MaterialAlertDialogBuilder(context)
			.setTitle(context.getString(R.string.eden_macro_title, def.label))
			.setView(scroll(col, context))
			.setPositiveButton(R.string.eden_save) { _, _ ->
				capture()
				engine.store.put(macro)
				view.refreshControls()
			}
			.setNegativeButton(android.R.string.cancel, null)
			.show()
	}

	private fun showStepEdit(context: Context, macro: Macro, index: Int, done: () -> Unit)
	{
		val step = macro.steps[index]
		val col = column(context)
		val boxes = MacroButtons.ENTRIES.map { entry ->
			CheckBox(context).apply {
				text = entry.name
				isChecked = step.buttons and entry.mask != 0
				col.addView(this)
			}
		}
		fun number(title: Int, value: Int): EditText
		{
			col.addView(TextView(context).apply { setText(title) })
			return EditText(context).apply {
				inputType = InputType.TYPE_CLASS_NUMBER
				setText(value.toString())
				col.addView(this)
			}
		}
		val delay = number(R.string.eden_macro_delay, step.delayMs)
		val hold = number(R.string.eden_macro_hold, step.holdMs)
		MaterialAlertDialogBuilder(context)
			.setTitle(context.getString(R.string.eden_macro_step_title, index + 1))
			.setView(scroll(col, context))
			.setPositiveButton(android.R.string.ok) { _, _ ->
				step.buttons = MacroButtons.ENTRIES.filterIndexed { i, _ -> boxes[i].isChecked }.fold(0) { acc, e -> acc or e.mask }
				step.delayMs = MacroStep.clampDelay(delay.text.toString().toIntOrNull() ?: step.delayMs)
				step.holdMs = MacroStep.clampHold(hold.text.toString().toIntOrNull() ?: step.holdMs)
				done()
			}
			.setNeutralButton(R.string.eden_macro_delete_step) { _, _ -> macro.steps.removeAt(index); done() }
			.setNegativeButton(android.R.string.cancel) { _, _ -> done() }
			.setOnCancelListener { done() }
			.show()
	}

	/** Which macro a physical pad button runs. */
	fun showBindings(context: Context, engine: EdenMacroEngine)
	{
		fun macroLabel(id: String?) = EdenControlDef.fromId(id ?: "")?.label ?: context.getString(R.string.eden_binding_none)
		val items = EdenMacroEngine.BINDABLE_KEYS.map { (code, name) -> "$name  →  ${macroLabel(engine.store.bindingFor(code))}" }.toTypedArray()
		MaterialAlertDialogBuilder(context)
			.setTitle(R.string.eden_bindings)
			.setItems(items) { _, which ->
				val (code, name) = EdenMacroEngine.BINDABLE_KEYS[which]
				val defs = EdenControlDef.macroDefs()
				val options = (listOf(context.getString(R.string.eden_binding_none)) + defs.map { it.label ?: it.id }).toTypedArray()
				val current = defs.indexOfFirst { it.id == engine.store.bindingFor(code) } + 1
				MaterialAlertDialogBuilder(context)
					.setTitle(name)
					.setSingleChoiceItems(options, current) { d, choice ->
						engine.store.setBinding(code, if(choice == 0) null else defs[choice - 1].id)
						d.dismiss()
						showBindings(context, engine)
					}
					.setNegativeButton(android.R.string.cancel, null)
					.show()
			}
			.setNegativeButton(android.R.string.cancel, null)
			.show()
	}
}
