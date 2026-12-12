package com.flashmobile.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/**
 * Banc d'essai du pinceau : interface sombre façon Flash CS4, uniquement des commandes réellement
 * branchées (taille, lissage, pression, couleur, annuler/rétablir, effacer, vue).
 */
class MainActivity : Activity() {

    private lateinit var drawing: DrawingView
    private lateinit var info: TextView
    private lateinit var panel: LinearLayout

    private val panelColor = 0xFF3C3C3C.toInt()
    private val barColor = 0xFF2B2B2B.toInt()
    private val buttonColor = 0xFF565656.toInt()

    private val swatches = intArrayOf(
        0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFE53935.toInt(), 0xFFFB8C00.toInt(),
        0xFFFDD835.toInt(), 0xFF43A047.toInt(), 0xFF1E88E5.toInt(), 0xFF8E24AA.toInt()
    )

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        drawing = DrawingView(this)
        // Valeurs par défaut du style Flash : voir BrushParams (Smoothing 41, coins vifs, pointes, pression).

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.addView(drawing, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Barre d'outils gauche
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(barColor)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        toolbar.addView(toolButton("Undo") { drawing.undo() })
        toolbar.addView(toolButton("Redo") { drawing.redo() })
        toolbar.addView(toolButton("Vue") { drawing.resetView() })
        toolbar.addView(toolButton("Effacer") { confirmClear() })
        toolbar.addView(toolButton("Props") {
            panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        })
        root.addView(toolbar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.START or Gravity.CENTER_VERTICAL))

        // Panneau de propriétés (bas)
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(panelColor)
            setPadding(dp(64), dp(6), dp(10), dp(6))
        }
        panel.addView(sliderRow("Taille", 1, 100, drawing.params.size.toInt()) { v, label ->
            drawing.params.size = v.toDouble(); label.text = "$v"
        })
        panel.addView(sliderRow("Smoothing", 0, 100, (drawing.params.smoothing * 100).toInt()) { v, label ->
            drawing.params.smoothing = v / 100.0; label.text = "$v"
        })
        panel.addView(sliderRow("Pointes", 0, 100, (drawing.params.taper * 100).toInt()) { v, label ->
            drawing.params.taper = v / 100.0; label.text = "$v"
        })
        panel.addView(colorAndPressureRow())
        root.addView(panel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        // Informations
        info = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            setBackgroundColor(0x99000000.toInt())
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        root.addView(info, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END))

        drawing.onStateChanged = { refreshInfo() }
        refreshInfo()
        setContentView(root)
    }

    private fun refreshInfo() {
        info.text = "Pinceau · zoom ${drawing.zoomPercent}% · ${drawing.strokeCount} tracé(s) · entrée : ${drawing.lastTool}"
    }

    private fun toolButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 11f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(buttonColor)
                cornerRadius = dp(4).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(44)).apply { setMargins(0, dp(3), 0, dp(3)) }
            setOnClickListener { onClick() }
        }
    }

    private fun sliderRow(
        name: String, min: Int, max: Int, initial: Int,
        onChange: (Int, TextView) -> Unit
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val label = TextView(this).apply {
            text = name
            setTextColor(Color.WHITE)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val value = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = initial - min
            layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    onChange(p + min, value)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        onChange(initial, value)
        row.addView(label)
        row.addView(bar)
        row.addView(value)
        return row
    }

    private fun colorAndPressureRow(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val dots = ArrayList<View>()
        fun refreshDots() {
            for ((i, d) in dots.withIndex()) {
                (d.background as GradientDrawable).setStroke(
                    dp(3), if (swatches[i] == drawing.brushColor) 0xFF4FC3F7.toInt() else 0xFF222222.toInt())
            }
        }
        for (c in swatches) {
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                }
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
                setOnClickListener { drawing.brushColor = c; refreshDots() }
            }
            dots.add(dot)
            strip.addView(dot)
        }
        refreshDots()
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val pressure = CheckBox(this).apply {
            text = "Pression"
            setTextColor(Color.WHITE)
            textSize = 13f
            isChecked = drawing.params.pressure
            setOnCheckedChangeListener { _, checked -> drawing.params.pressure = checked }
        }
        val corners = CheckBox(this).apply {
            text = "Coins vifs"
            setTextColor(Color.WHITE)
            textSize = 13f
            isChecked = drawing.params.miterLimit > 1.0
            setOnCheckedChangeListener { _, checked -> drawing.params.miterLimit = if (checked) 6.0 else 1.0 }
        }
        row.addView(scroll)
        row.addView(corners)
        row.addView(pressure)
        return row
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("Effacer toute la scène ?")
            .setMessage("Cette action n'est pas annulable.")
            .setPositiveButton("Effacer") { _, _ -> drawing.clearAll() }
            .setNegativeButton("Annuler", null)
            .show()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.isCtrlPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_Z -> {
                    if (event.isShiftPressed) drawing.redo() else drawing.undo()
                    return true
                }
                KeyEvent.KEYCODE_Y -> {
                    drawing.redo()
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}
