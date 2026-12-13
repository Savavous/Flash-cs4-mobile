package com.flashmobile.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/**
 * Interface façon Flash CS4 : barre d'outils à gauche (12 outils), barre du haut (annuler, rétablir, zoom),
 * scène au centre, panneau de propriétés contextuel (à droite sur écran large, en bas sur téléphone).
 * Chaque bouton est relié à une action réelle ; la ligne de temps et les calques arrivent à l'étape suivante.
 */
class MainActivity : Activity() {

    private lateinit var drawing: DrawingView
    private lateinit var zoomText: TextView
    private lateinit var status: TextView
    private lateinit var panel: LinearLayout
    private lateinit var panelHolder: CappedScrollView
    private lateinit var body: LinearLayout
    private lateinit var center: LinearLayout
    private lateinit var strokeSwatch: SwatchView
    private lateinit var fillSwatch: SwatchView
    private lateinit var undoBtn: TextView
    private lateinit var redoBtn: TextView
    private val toolIcons = HashMap<Tool, ToolIconView>()
    private var panelVisible = true

    private val panelColor = 0xFF3C3C3C.toInt()
    private val barColor = 0xFF2B2B2B.toInt()
    private val buttonColor = 0xFF565656.toInt()
    private val accent = 0xFF2D8CFF.toInt()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        drawing = DrawingView(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(barColor)
        }

        // ---- barre du haut
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        undoBtn = barButton("Annuler") { drawing.undo() }
        redoBtn = barButton("Rétablir") { drawing.redo() }
        zoomText = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(36))
        }
        top.addView(undoBtn)
        top.addView(redoBtn)
        top.addView(barButton("−") { drawing.zoomBy(0.5) })
        top.addView(zoomText)
        top.addView(barButton("+") { drawing.zoomBy(2.0) })
        top.addView(barButton("Ajuster") { drawing.resetView() })
        top.addView(barButton("Effacer") { confirmClear() })
        top.addView(barButton("Props") {
            panelVisible = !panelVisible
            placePanel()
        })
        val topScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(top)
        }
        root.addView(topScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- corps : outils | scène (+ panneau bas) | panneau droit
        body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        body.addView(buildToolbar(), LinearLayout.LayoutParams(dp(54), ViewGroup.LayoutParams.MATCH_PARENT))

        center = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(center, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        center.addView(drawing, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(8))
        }
        panelHolder = CappedScrollView(this, dp(210)).apply {
            setBackgroundColor(panelColor)
            addView(panel)
        }

        drawing.onStateChanged = { refreshState() }
        drawing.onToolChanged = { refreshTools(); buildPanel() }
        drawing.onColorsChanged = { refreshSwatches() }

        buildPanel()
        placePanel()
        refreshTools()
        refreshSwatches()
        refreshState()
        setContentView(root)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        placePanel()
    }

    private fun isWide() = resources.configuration.screenWidthDp >= 700

    /** Place le panneau à droite (écran large) ou sous la scène (téléphone). */
    private fun placePanel() {
        (panelHolder.parent as? ViewGroup)?.removeView(panelHolder)
        if (!panelVisible) return
        if (isWide()) {
            panelHolder.capPx = Int.MAX_VALUE
            body.addView(panelHolder, LinearLayout.LayoutParams(dp(250), ViewGroup.LayoutParams.MATCH_PARENT))
        } else {
            panelHolder.capPx = dp(210)
            center.addView(panelHolder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    // ------------------------------------------------------------------ barre d'outils

    private fun buildToolbar(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(barColor)
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        for (t in Tool.values()) {
            val v = ToolIconView(this, t).apply {
                layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { setMargins(0, dp(2), 0, dp(2)) }
                setOnClickListener { drawing.tool = t }
                contentDescription = t.label
            }
            toolIcons[t] = v
            list.addView(v)
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(list)
        }
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Couleurs trait / remplissage, comme en bas de la boîte à outils de Flash.
        val colors = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
        }
        strokeSwatch = SwatchView(this, true).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(30)).apply { setMargins(0, dp(2), 0, dp(2)) }
            setOnClickListener {
                pickColor("Couleur du trait", false, drawing.strokeColor) { drawing.strokeColor = it; refreshSwatches() }
            }
        }
        fillSwatch = SwatchView(this, false).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(30)).apply { setMargins(0, dp(2), 0, dp(2)) }
            setOnClickListener {
                pickColor("Couleur de remplissage", true, drawing.fillColor) { drawing.fillColor = it; refreshSwatches() }
            }
        }
        colors.addView(strokeSwatch)
        colors.addView(fillSwatch)
        col.addView(colors, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return col
    }

    private fun refreshTools() {
        for ((t, v) in toolIcons) {
            v.active = t == drawing.tool
            v.invalidate()
        }
    }

    private fun refreshSwatches() {
        strokeSwatch.color = drawing.strokeColor
        fillSwatch.color = drawing.fillColor
        strokeSwatch.invalidate()
        fillSwatch.invalidate()
    }

    private fun refreshState() {
        zoomText.text = "${drawing.zoomPercent}%"
        status.text = "${drawing.itemCount} objet(s) · entrée : ${drawing.lastInput}"
        undoBtn.alpha = if (drawing.scene.canUndo()) 1f else 0.4f
        redoBtn.alpha = if (drawing.scene.canRedo()) 1f else 0.4f
    }

    // ------------------------------------------------------------------ panneau de propriétés

    private fun buildPanel() {
        panel.removeAllViews()
        val t = drawing.tool
        panel.addView(TextView(this).apply {
            text = "Propriétés · ${t.label}"
            setTextColor(0xFFDDDDDD.toInt()); textSize = 13f
            setPadding(0, 0, 0, dp(4))
        })
        status = TextView(this).apply { setTextColor(0xFF9A9A9A.toInt()); textSize = 11f }
        panel.addView(status)

        when (t) {
            Tool.BRUSH -> {
                val p = drawing.brush
                panel.addView(sliderRow("Taille", 1, 100, p.size.toInt()) { v, l -> p.size = v.toDouble(); l.text = "$v" })
                panel.addView(sliderRow("Smoothing", 0, 100, (p.smoothing * 100).toInt()) { v, l -> p.smoothing = v / 100.0; l.text = "$v" })
                panel.addView(sliderRow("Pointes", 0, 100, (p.taper * 100).toInt()) { v, l -> p.taper = v / 100.0; l.text = "$v" })
                panel.addView(sliderRow("Coins", 0, 100, ((p.miterLimit - 1.0) / 7.0 * 100).toInt()) { v, l ->
                    p.miterLimit = 1.0 + 7.0 * v / 100.0; l.text = "$v"
                })
                panel.addView(CheckBox(this).apply {
                    text = "Pression (stylet)"
                    setTextColor(Color.WHITE); textSize = 13f
                    isChecked = p.pressure
                    setOnCheckedChangeListener { _, c -> p.pressure = c }
                })
            }
            Tool.PENCIL -> {
                val p = drawing.pencil
                panel.addView(sliderRow("Taille", 1, 50, p.size.toInt()) { v, l -> p.size = v.toDouble(); l.text = "$v" })
                val mode = when {
                    p.straighten -> 0
                    p.smoothing >= 0.5 -> 1
                    else -> 2
                }
                panel.addView(segmented(listOf("Droit", "Lisse", "Encre"), mode) { i ->
                    when (i) {
                        0 -> { p.straighten = true; p.smoothing = 0.5 }
                        1 -> { p.straighten = false; p.smoothing = 0.7 }
                        else -> { p.straighten = false; p.smoothing = 0.15 }
                    }
                })
                panel.addView(hint("Droit : redresse en segments. Lisse : courbes douces. Encre : suit le geste."))
            }
            Tool.LINE, Tool.RECT, Tool.OVAL -> {
                panel.addView(sliderRow("Taille", 1, 100, drawing.shapeSize.toInt()) { v, l -> drawing.shapeSize = v.toDouble(); l.text = "$v" })
                panel.addView(hint(if (t == Tool.LINE) "Glissez pour tracer. Couleur du trait : carré en bas de la barre d'outils."
                else "Glissez pour tracer. Trait et remplissage : carrés en bas de la barre d'outils (remplissage « aucun » possible)."))
            }
            Tool.ERASER -> {
                panel.addView(sliderRow("Taille", 1, 60, drawing.eraserSize.toInt()) { v, l -> drawing.eraserSize = v.toDouble(); l.text = "$v" })
                panel.addView(segmented(listOf("Coupe le trait", "Objet entier"), if (drawing.eraserObjectMode) 1 else 0) { i ->
                    drawing.eraserObjectMode = i == 1
                })
                panel.addView(hint("Le trait est coupé exactement au bord de la gomme, il reste un vecteur éditable."))
            }
            Tool.SELECTION -> {
                panel.addView(buttonRow(
                    "Supprimer" to { drawing.deleteSelected() },
                    "Dupliquer" to { drawing.duplicateSelected() }))
                panel.addView(buttonRow(
                    "Appliquer trait" to { drawing.applyStrokeColorToSelected() },
                    "Appliquer remplissage" to { drawing.applyFillToSelected() }))
                panel.addView(buttonRow(
                    "Lisser" to { drawing.smoothSelected() },
                    "Redresser" to { drawing.straightenSelected() }))
                panel.addView(hint("Touchez un objet pour le sélectionner, glissez pour le déplacer. Lisser / Redresser : plus d'appuis, effet plus fort."))
            }
            Tool.SUBSELECTION -> {
                panel.addView(hint("Touchez un objet : ses points d'ancrage apparaissent. Touchez une ancre pour voir ses poignées, glissez l'ancre ou une poignée pour modifier la courbe."))
            }
            Tool.BUCKET -> panel.addView(hint("Touchez une forme fermée pour la remplir avec la couleur de remplissage, ou un trait pour le recolorier."))
            Tool.EYEDROPPER -> panel.addView(hint("Touchez un trait ou un remplissage pour prélever sa couleur."))
            Tool.HAND -> panel.addView(hint("Glissez pour déplacer la scène (à deux doigts, c'est possible avec tous les outils)."))
            Tool.ZOOM -> {
                panel.addView(segmented(listOf("Agrandir", "Réduire"), if (drawing.zoomOutMode) 1 else 0) { i -> drawing.zoomOutMode = i == 1 })
                panel.addView(buttonRow("Ajuster à la fenêtre" to { drawing.resetView() }, "100%" to { drawing.zoomBy(1.0 / (drawing.zoomPercent / 100.0)) }))
            }
        }
        refreshState()
    }

    private fun hint(s: String) = TextView(this).apply {
        text = s; setTextColor(0xFFB0B0B0.toInt()); textSize = 12f
        setPadding(0, dp(6), 0, 0)
    }

    private fun buttonRow(vararg items: Pair<String, () -> Unit>): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((label, act) in items) {
            row.addView(TextView(this).apply {
                text = label; setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER
                background = GradientDrawable().apply { setColor(buttonColor); cornerRadius = dp(4).toFloat() }
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), dp(4), dp(2), dp(2)) }
                setOnClickListener { act() }
            })
        }
        return row
    }

    private fun segmented(labels: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val views = ArrayList<TextView>()
        fun paint(sel: Int) {
            for ((i, v) in views.withIndex()) {
                (v.background as GradientDrawable).setColor(if (i == sel) accent else buttonColor)
            }
        }
        for ((i, l) in labels.withIndex()) {
            val v = TextView(this).apply {
                text = l; setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER
                background = GradientDrawable().apply { cornerRadius = dp(4).toFloat() }
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(2), dp(4), dp(2), dp(2)) }
                setOnClickListener { paint(i); onSelect(i) }
            }
            views.add(v)
            row.addView(v)
        }
        paint(selected)
        return row
    }

    private fun barButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(buttonColor); cornerRadius = dp(4).toFloat() }
        setPadding(dp(10), 0, dp(10), 0)
        minimumWidth = dp(36)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
        setOnClickListener { onClick() }
    }

    private fun sliderRow(name: String, min: Int, max: Int, initial: Int, onChange: (Int, TextView) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val label = TextView(this).apply {
            text = name; setTextColor(Color.WHITE); textSize = 13f
            layoutParams = LinearLayout.LayoutParams(dp(74), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val value = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = initial.coerceIn(min, max) - min
            layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { onChange(p + min, value) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        onChange(initial.coerceIn(min, max), value)
        row.addView(label); row.addView(bar); row.addView(value)
        return row
    }

    // ------------------------------------------------------------------ couleurs

    /** 216 couleurs « web » + niveaux de gris, transparence réglable, et « Aucune » pour le remplissage. */
    private fun pickColor(title: String, allowNone: Boolean, current: Int, onPick: (Int) -> Unit) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        var alpha = if (current == 0) 255 else Color.alpha(current)
        val alphaLabel = TextView(this).apply { setTextColor(Color.BLACK); textSize = 13f }
        val alphaBar = SeekBar(this).apply {
            max = 100
            progress = alpha * 100 / 255
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    alpha = p * 255 / 100
                    alphaLabel.text = "Opacité : $p%"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        alphaLabel.text = "Opacité : ${alphaBar.progress}%"
        content.addView(alphaLabel)
        content.addView(alphaBar)

        var dialog: AlertDialog? = null
        val cell = minOf(dp(22), (resources.displayMetrics.widthPixels - dp(70)) / 18)
        fun swatch(c: Int): View = View(this).apply {
            setBackgroundColor(c)
            layoutParams = LinearLayout.LayoutParams(cell, cell).apply { setMargins(1, 1, 1, 1) }
            setOnClickListener {
                onPick((alpha shl 24) or (c and 0xFFFFFF))
                dialog?.dismiss()
            }
        }
        val gray = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(6)) }
        for (i in 0 until 18) {
            val g = i * 255 / 17
            gray.addView(swatch(Color.rgb(g, g, g)))
        }
        content.addView(gray)
        val levels = intArrayOf(0, 51, 102, 153, 204, 255)
        // 216 couleurs : 12 lignes de 18 (blocs de 6x6x6 réarrangés comme dans Flash)
        for (row in 0 until 12) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (colIdx in 0 until 18) {
                val block = (row / 6) * 3 + colIdx / 6
                val r = levels[block]
                val g = levels[row % 6]
                val b = levels[colIdx % 6]
                line.addView(swatch(Color.rgb(r, g, b)))
            }
            content.addView(line)
        }
        val sv = ScrollView(this).apply { addView(content) }
        val b = AlertDialog.Builder(this).setTitle(title).setView(sv).setNegativeButton("Fermer", null)
        if (allowNone) b.setNeutralButton("Aucune") { _, _ -> onPick(0) }
        val created = b.create()
        dialog = created
        created.show()
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("Effacer toute la scène ?")
            .setMessage("Vous pourrez annuler avec Annuler.")
            .setPositiveButton("Effacer") { _, _ -> drawing.clearAll() }
            .setNegativeButton("Non", null)
            .show()
    }

    // ------------------------------------------------------------------ clavier (raccourcis Flash)

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.isCtrlPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_Z -> { if (event.isShiftPressed) drawing.redo() else drawing.undo(); return true }
                KeyEvent.KEYCODE_Y -> { drawing.redo(); return true }
            }
        } else if (!event.isAltPressed && !event.isMetaPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> { drawing.deleteSelected(); return true }
            }
            val u = event.unicodeChar
            if (u > 0 && drawing.handleKey(u.toChar())) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    // ------------------------------------------------------------------ vues utilitaires

    /** ScrollView dont la hauteur est plafonnée (panneau du bas sur téléphone). */
    private class CappedScrollView(ctx: Context, var capPx: Int) : ScrollView(ctx) {
        override fun onMeasure(w: Int, h: Int) {
            if (capPx == Int.MAX_VALUE) {
                super.onMeasure(w, h)
            } else {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(capPx, MeasureSpec.AT_MOST))
            }
        }
    }

    private class SwatchView(ctx: Context, val isStroke: Boolean) : View(ctx) {
        var color = 0
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val d = resources.displayMetrics.density
            p.style = Paint.Style.FILL
            p.color = Color.WHITE; c.drawRect(0f, 0f, w, h, p)
            // damier discret sous les couleurs translucides
            p.color = 0xFFCCCCCC.toInt()
            val s = 5 * d
            var yy = 0f; var row = 0
            while (yy < h) { var xx = if (row % 2 == 0) 0f else s; while (xx < w) { c.drawRect(xx, yy, xx + s, yy + s, p); xx += 2 * s }; yy += s; row++ }
            if (color != 0) { p.color = color; c.drawRect(0f, 0f, w, h, p) }
            else { p.color = Color.RED; p.strokeWidth = 2 * d; c.drawLine(0f, h, w, 0f, p) }
            p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = 0xFF111111.toInt()
            c.drawRect(1f, 1f, w - 1, h - 1, p)
            val lbl = if (isStroke) "T" else "R"
            p.style = Paint.Style.FILL; p.textSize = 10 * d; p.color = 0xFF000000.toInt()
            c.drawText(lbl, 3 * d, h - 3 * d, p)
        }
    }

    /** Icône dessinée au Canvas (aucune image externe), surlignée quand l'outil est actif. */
    private class ToolIconView(ctx: Context, val tool: Tool) : View(ctx) {
        var active = false
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val d = resources.displayMetrics.density
            p.style = Paint.Style.FILL
            p.color = if (active) 0xFF2D8CFF.toInt() else 0xFF565656.toInt()
            c.drawRoundRect(RectF(0f, 0f, w, h), 5 * d, 5 * d, p)
            val u = w / 10f
            c.save(); c.translate(0f, 0f)
            p.color = Color.WHITE; p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * d
            p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
            val path = Path()
            when (tool) {
                Tool.SELECTION -> { // flèche pleine
                    p.style = Paint.Style.FILL
                    path.moveTo(3 * u, 2 * u); path.lineTo(3 * u, 8 * u); path.lineTo(4.8f * u, 6.4f * u)
                    path.lineTo(6.2f * u, 9 * u); path.lineTo(7.2f * u, 8.5f * u); path.lineTo(5.8f * u, 6 * u)
                    path.lineTo(8 * u, 6 * u); path.close(); c.drawPath(path, p)
                }
                Tool.SUBSELECTION -> { // flèche creuse
                    path.moveTo(3 * u, 2 * u); path.lineTo(3 * u, 8 * u); path.lineTo(4.8f * u, 6.4f * u)
                    path.lineTo(6.2f * u, 9 * u); path.lineTo(7.2f * u, 8.5f * u); path.lineTo(5.8f * u, 6 * u)
                    path.lineTo(8 * u, 6 * u); path.close(); c.drawPath(path, p)
                }
                Tool.LINE -> c.drawLine(2.5f * u, 7.5f * u, 7.5f * u, 2.5f * u, p)
                Tool.PENCIL -> {
                    path.moveTo(2.5f * u, 7.5f * u); path.lineTo(2 * u, 8.2f * u); path.lineTo(3 * u, 7.7f * u)
                    path.lineTo(7.8f * u, 2.9f * u); path.lineTo(7.1f * u, 2.2f * u); path.close(); c.drawPath(path, p)
                    c.drawLine(2 * u, 8.4f * u, 8 * u, 8.4f * u, p)
                }
                Tool.BRUSH -> {
                    path.moveTo(7.8f * u, 2.2f * u); path.lineTo(4.6f * u, 5.6f * u); c.drawPath(path, p)
                    p.style = Paint.Style.FILL
                    val b = Path(); b.moveTo(3.2f * u, 5.8f * u); b.cubicTo(4.5f * u, 5.2f * u, 5.6f * u, 6.3f * u, 5.1f * u, 7.4f * u)
                    b.cubicTo(4.5f * u, 8.6f * u, 2.8f * u, 8.4f * u, 2.2f * u, 8.4f * u); b.cubicTo(3f * u, 8f * u, 2.6f * u, 6.6f * u, 3.2f * u, 5.8f * u)
                    c.drawPath(b, p)
                }
                Tool.RECT -> c.drawRect(2.3f * u, 3f * u, 7.7f * u, 7f * u, p)
                Tool.OVAL -> c.drawOval(RectF(2.2f * u, 2.8f * u, 7.8f * u, 7.2f * u), p)
                Tool.BUCKET -> {
                    path.moveTo(2.5f * u, 5.5f * u); path.lineTo(5f * u, 3f * u); path.lineTo(7.2f * u, 5.2f * u)
                    path.lineTo(4.7f * u, 7.7f * u); path.close(); c.drawPath(path, p)
                    p.style = Paint.Style.FILL; c.drawCircle(8f * u, 7.6f * u, 0.9f * u, p)
                }
                Tool.EYEDROPPER -> {
                    c.drawLine(2.6f * u, 7.4f * u, 6f * u, 4f * u, p)
                    c.drawLine(5.2f * u, 3.2f * u, 6.8f * u, 4.8f * u, p)
                    c.drawLine(6.2f * u, 2.2f * u, 7.8f * u, 3.8f * u, p)
                }
                Tool.ERASER -> {
                    path.moveTo(2.4f * u, 6.4f * u); path.lineTo(5.4f * u, 3.2f * u); path.lineTo(7.8f * u, 5.4f * u)
                    path.lineTo(5.6f * u, 7.7f * u); path.lineTo(3.6f * u, 7.7f * u); path.close(); c.drawPath(path, p)
                    c.drawLine(4f * u, 4.8f * u, 6.4f * u, 7f * u, p)
                }
                Tool.HAND -> {
                    path.moveTo(3.2f * u, 5f * u); path.lineTo(3.2f * u, 3.4f * u); path.moveTo(4.6f * u, 4.6f * u); path.lineTo(4.6f * u, 2.6f * u)
                    path.moveTo(6f * u, 4.6f * u); path.lineTo(6f * u, 2.8f * u); path.moveTo(7.4f * u, 5f * u); path.lineTo(7.4f * u, 3.6f * u)
                    path.moveTo(3.2f * u, 5f * u); path.lineTo(3.4f * u, 7f * u); path.lineTo(5.2f * u, 8.4f * u)
                    path.lineTo(7f * u, 8f * u); path.lineTo(7.4f * u, 5f * u); c.drawPath(path, p)
                }
                Tool.ZOOM -> {
                    c.drawCircle(4.4f * u, 4.4f * u, 2.2f * u, p)
                    c.drawLine(6.1f * u, 6.1f * u, 8.3f * u, 8.3f * u, p)
                    c.drawLine(3.4f * u, 4.4f * u, 5.4f * u, 4.4f * u, p)
                    c.drawLine(4.4f * u, 3.4f * u, 4.4f * u, 5.4f * u, p)
                }
            }
            c.restore()
        }
    }
}
