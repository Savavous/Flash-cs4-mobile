package com.flashmobile.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.view.MotionEvent
import android.view.View
import com.flashmobile.engine.Anchors
import com.flashmobile.engine.BrushEngine
import com.flashmobile.engine.BrushParams
import com.flashmobile.engine.BrushStroke
import com.flashmobile.engine.Eraser
import com.flashmobile.engine.Item
import com.flashmobile.engine.Scene
import com.flashmobile.engine.Shapes
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class Tool(val label: String, val key: Char) {
    SELECTION("Sélection (V)", 'V'),
    SUBSELECTION("Sous-sélection (A)", 'A'),
    LINE("Ligne (N)", 'N'),
    OVAL("Ovale (O)", 'O'),
    RECT("Rectangle (R)", 'R'),
    PENCIL("Crayon (Y)", 'Y'),
    BRUSH("Pinceau (B)", 'B'),
    BUCKET("Pot de peinture (K)", 'K'),
    EYEDROPPER("Pipette (I)", 'I'),
    ERASER("Gomme (E)", 'E'),
    HAND("Main (H)", 'H'),
    ZOOM("Zoom (Z)", 'Z')
}

/**
 * Scène de dessin : scène blanche (550x400, comme Flash) sur zone de travail grise.
 * Les objets sont des tracés vectoriels (cubiques) avec remplissage optionnel (classe Item du moteur).
 * Tracé du pinceau en cours : aperçu incrémental dans un calque bitmap, remplacé à la fin par le vecteur final.
 * Deux doigts : zoom et déplacement, quel que soit l'outil.
 */
class DrawingView(context: Context) : View(context) {

    private class ViewCache(var path: Path?, var scale: Float, var fillPath: Path?)

    val scene = Scene(550.0, 400.0)
    val brush = BrushParams()
    val pencil = BrushParams().apply {
        size = 2.0; pressure = false; velocityWidth = false; taper = 0.0; miterLimit = 3.0; smoothing = 0.5; straighten = true
    }
    var strokeColor: Int = Color.BLACK
    var fillColor: Int = 0                       // 0 = aucun
    var shapeSize = 3.0
    var eraserSize = 12.0
    var eraserObjectMode = false                 // false : coupe le trait ; true : supprime l'objet touché
    var zoomOutMode = false

    var tool: Tool = Tool.BRUSH
        set(v) {
            if (field == v) return
            cancelOperation()
            field = v
            if (v != Tool.SELECTION && v != Tool.SUBSELECTION) selected = null
            selectedAnchor = -1
            invalidate()
            onToolChanged?.invoke()
        }

    var onStateChanged: (() -> Unit)? = null
    var onToolChanged: (() -> Unit)? = null
    /** Appelé quand une pipette ou une sélection change les couleurs courantes. */
    var onColorsChanged: (() -> Unit)? = null

    val zoomPercent: Int get() = (zoom * 100).toInt()
    var lastInput: String = "-"
        private set
    val hasSelection: Boolean get() = selected != null

    private var selected: Item? = null
    private var selectedAnchor = -1

    private val stageW = scene.width.toFloat()
    private val stageH = scene.height.toFloat()
    private val dens = resources.displayMetrics.density
    private fun dp(v: Float) = v * dens

    // Transformation : écran = scène * zoom + (tx, ty)
    private var zoom = 1.0
    private var tx = 0.0
    private var ty = 0.0
    private var fitted = false

    // Pinceau / crayon en cours
    private var engine: BrushEngine? = null
    private var activeParams: BrushParams? = null
    private var liveBitmap: Bitmap? = null
    private var liveCanvas: Canvas? = null
    private var hasCommit = false
    private var lastSX = 0f
    private var lastSY = 0f
    private var lastR = 0.0
    private var tailX = 0.0
    private var tailY = 0.0
    private var tailR = 0.0
    private var liveAlpha = 255
    private var stylusDown = false

    // Opération en cours des autres outils
    private var opActive = false
    private var dragX0 = 0.0
    private var dragY0 = 0.0
    private var dragX1 = 0.0
    private var dragY1 = 0.0
    private var eraseWork: MutableList<Item>? = null
    private var eraseChanged = false
    private var eraseLastX = 0.0
    private var eraseLastY = 0.0
    private var movingItem: Item? = null
    private var movedItem: Item? = null          // version déplacée / modifiée pendant le geste
    private var dragKind = 0                     // 0 rien, 1 déplacer objet, 2 ancre, 3 poignée sortante, 4 poignée entrante
    private var downSX = 0f
    private var downSY = 0f
    private var panLastX = 0f
    private var panLastY = 0f

    // Geste à deux doigts
    private var gesturing = false
    private var gCx = 0f
    private var gCy = 0f
    private var gDist = 1f

    private val workPaint = Paint().apply { color = 0xFF8C8C8C.toInt() }
    private val shadowPaint = Paint().apply { color = 0x55000000 }
    private val stagePaint = Paint()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val liveFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val liveLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bitmapPaint = Paint()
    private val layerPaint = Paint()
    private val uiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF2D8CFF.toInt()
        strokeWidth = 1.5f * dens
    }
    private val uiFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.WHITE }

    // ------------------------------------------------------------------ vue

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        liveBitmap?.recycle()
        liveBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        liveCanvas = Canvas(liveBitmap!!)
        if (!fitted) {
            resetView()
            fitted = true
        }
    }

    fun resetView() {
        if (width <= 0 || height <= 0) return
        zoom = min(width / stageW, height / stageH) * 0.88
        tx = (width - stageW * zoom) / 2.0
        ty = (height - stageH * zoom) / 2.0
        invalidate()
        onStateChanged?.invoke()
    }

    /** Zoom autour du point d'écran (cx, cy). */
    fun zoomBy(factor: Double, cx: Float = width / 2f, cy: Float = height / 2f) {
        val nz = (zoom * factor).coerceIn(0.1, 32.0)
        val sx = (cx - tx) / zoom
        val sy = (cy - ty) / zoom
        zoom = nz
        tx = cx - sx * zoom
        ty = cy - sy * zoom
        invalidate()
        onStateChanged?.invoke()
    }

    // ------------------------------------------------------------------ actions

    val itemCount: Int get() = scene.items().size

    fun undo() {
        if (isBusy()) return
        if (scene.undo()) afterSceneChange()
    }

    fun redo() {
        if (isBusy()) return
        if (scene.redo()) afterSceneChange()
    }

    fun clearAll() {
        cancelOperation()
        scene.clear()
        afterSceneChange()
    }

    private fun isBusy() = engine != null || opActive

    private fun afterSceneChange() {
        if (selected != null && !scene.items().contains(selected!!)) {
            selected = null
            selectedAnchor = -1
        }
        invalidate()
        onStateChanged?.invoke()
    }

    private fun commitList(l: List<Item>) {
        scene.commit(l)
        afterSceneChange()
    }

    fun deleteSelected() {
        val s = selected ?: return
        commitList(scene.items().filter { it !== s })
        selected = null
        selectedAnchor = -1
        invalidate()
    }

    fun duplicateSelected() {
        val s = selected ?: return
        val copy = s.translated(10.0, 10.0)
        commitList(scene.items() + copy)
        selected = copy
        selectedAnchor = -1
        invalidate()
    }

    /** Applique les couleurs courantes à l'objet sélectionné. */
    fun applyStrokeColorToSelected() = replaceSelected { it.withStroke(it.stroke.withColor(strokeColor)) }

    /** « Lisser » de Flash : chaque appui adoucit davantage les portions entre coins. */
    fun smoothSelected() = replaceSelected { it.withStroke(com.flashmobile.engine.Reshape.smooth(it.stroke)) }

    /** « Redresser » de Flash : remplace les courbes par des segments droits. */
    fun straightenSelected() = replaceSelected { it.withStroke(com.flashmobile.engine.Reshape.straighten(it.stroke, 2.5)) }

    fun applyFillToSelected() = replaceSelected { if (it.closed) it.withFill(fillColor) else it }

    private fun replaceSelected(f: (Item) -> Item) {
        val s = selected ?: return
        val n = f(s)
        if (n === s) return
        commitList(scene.items().map { if (it === s) n else it })
        selected = n
        invalidate()
    }

    fun handleKey(c: Char): Boolean {
        val t = Tool.values().firstOrNull { it.key == c.uppercaseChar() } ?: return false
        tool = t
        return true
    }

    // ------------------------------------------------------------------ dessin

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), workPaint)

        canvas.save()
        canvas.translate(tx.toFloat(), ty.toFloat())
        canvas.scale(zoom.toFloat(), zoom.toFloat())
        val sh = 3f / zoom.toFloat()
        canvas.drawRect(sh, sh, stageW + sh, stageH + sh, shadowPaint)
        stagePaint.color = scene.background
        canvas.drawRect(0f, 0f, stageW, stageH, stagePaint)
        canvas.clipRect(0f, 0f, stageW, stageH)

        val list: List<Item> = eraseWork ?: scene.items()
        for (item in list) {
            if (item === movingItem && movedItem != null) continue
            drawItem(canvas, item)
        }
        movedItem?.let { drawItem(canvas, it) }
        if (opActive && (tool == Tool.LINE || tool == Tool.RECT || tool == Tool.OVAL)) {
            makeShape(dragX0, dragY0, dragX1, dragY1)?.let { drawItem(canvas, it) }
        }
        canvas.restore()

        drawSelectionOverlay(canvas)

        if (engine != null && hasCommit) {
            val translucent = liveAlpha < 255
            if (translucent) {
                layerPaint.alpha = liveAlpha
                canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), layerPaint)
            }
            liveBitmap?.let { canvas.drawBitmap(it, 0f, 0f, bitmapPaint) }
            val sx = (tailX * zoom + tx).toFloat()
            val sy = (tailY * zoom + ty).toFloat()
            liveLine.strokeWidth = max((lastR + tailR) * zoom, 1.0).toFloat()
            canvas.drawLine(lastSX, lastSY, sx, sy, liveLine)
            if (translucent) canvas.restore()
        }

        if (tool == Tool.ERASER && opActive) {
            val sx = (eraseLastX * zoom + tx).toFloat()
            val sy = (eraseLastY * zoom + ty).toFloat()
            canvas.drawCircle(sx, sy, (eraserSize * zoom).toFloat(), uiPaint)
        }
    }

    private fun drawItem(canvas: Canvas, item: Item) {
        val c = cacheFor(item)
        if (item.fill != 0 && c.fillPath != null) {
            fillPaint.color = item.fill
            canvas.drawPath(c.fillPath!!, fillPaint)
        }
        fillPaint.color = item.stroke.color
        canvas.drawPath(c.path!!, fillPaint)
    }

    /** Contour vectoriel mis en cache ; régénéré quand le zoom a trop changé. */
    private fun cacheFor(item: Item): ViewCache {
        var c = item.viewCache as? ViewCache
        if (c == null) {
            c = ViewCache(null, 0f, null)
            item.viewCache = c
        }
        val ratio = if (c.scale > 0f) zoom.toFloat() / c.scale else 0f
        if (c.path != null && ratio in 0.8f..1.25f) return c
        val polys = item.stroke.outline(zoom, 0.2)
        val p = Path()
        for (poly in polys) {
            val n = poly.size / 2
            if (n < 3) continue
            p.moveTo(poly[0].toFloat(), poly[1].toFloat())
            for (i in 1 until n) p.lineTo(poly[2 * i].toFloat(), poly[2 * i + 1].toFloat())
            p.close()
        }
        c.path = p
        c.scale = zoom.toFloat()
        if (item.closed && c.fillPath == null) {
            val poly = item.fillPolygon()
            val fp = Path()
            if (poly.size >= 6) {
                fp.moveTo(poly[0].toFloat(), poly[1].toFloat())
                for (i in 1 until poly.size / 2) fp.lineTo(poly[2 * i].toFloat(), poly[2 * i + 1].toFloat())
                fp.close()
            }
            c.fillPath = fp
        }
        return c
    }

    private fun drawSelectionOverlay(canvas: Canvas) {
        val s = movedItem ?: selected ?: return
        if (tool != Tool.SELECTION && tool != Tool.SUBSELECTION) return
        val b = s.stroke.bounds()
        val x0 = (b[0] * zoom + tx).toFloat()
        val y0 = (b[1] * zoom + ty).toFloat()
        val x1 = (b[2] * zoom + tx).toFloat()
        val y1 = (b[3] * zoom + ty).toFloat()
        if (tool == Tool.SELECTION) {
            canvas.drawRect(x0, y0, x1, y1, uiPaint)
            return
        }
        // Sous-sélection : ancres (carrés) et poignées de l'ancre choisie.
        val half = dp(4f)
        val n = Anchors.count(s.stroke)
        for (k in 0 until n) {
            val a = Anchors.anchor(s.stroke, k)
            val sx = (a[0] * zoom + tx).toFloat()
            val sy = (a[1] * zoom + ty).toFloat()
            uiFill.color = if (k == selectedAnchor) 0xFF2D8CFF.toInt() else Color.WHITE
            canvas.drawRect(sx - half, sy - half, sx + half, sy + half, uiFill)
            canvas.drawRect(sx - half, sy - half, sx + half, sy + half, uiPaint)
            if (k == selectedAnchor) {
                for (hnd in handlesOf(s.stroke, k)) {
                    val hx = (hnd[0] * zoom + tx).toFloat()
                    val hy = (hnd[1] * zoom + ty).toFloat()
                    canvas.drawLine(sx, sy, hx, hy, uiPaint)
                    uiFill.color = Color.WHITE
                    canvas.drawCircle(hx, hy, half, uiFill)
                    canvas.drawCircle(hx, hy, half, uiPaint)
                }
            }
        }
    }

    /** Poignées de l'ancre k : [x, y, type] avec type 3 = sortante, 4 = entrante. */
    private fun handlesOf(s: BrushStroke, k: Int): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        if (k < s.segs.size) out.add(doubleArrayOf(s.segs[k].x1, s.segs[k].y1, 3.0))
        if (k > 0) out.add(doubleArrayOf(s.segs[k - 1].x2, s.segs[k - 1].y2, 4.0))
        return out
    }

    // ------------------------------------------------------------------ entrée

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                requestUnbufferedDispatch(e)   // pas de regroupement des événements : latence minimale
                gesturing = false
                toolDown(e)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelOperation()
                gesturing = true
                startGestureExcluding(e, -1)
            }
            MotionEvent.ACTION_MOVE -> {
                if (gesturing) {
                    if (e.pointerCount >= 2) updateGesture(e)
                } else {
                    toolMove(e)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (gesturing && e.pointerCount - 1 >= 2) startGestureExcluding(e, e.actionIndex)
            }
            MotionEvent.ACTION_UP -> {
                if (!gesturing) toolUp(e)
                gesturing = false
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelOperation()
                gesturing = false
            }
        }
        return true
    }

    private fun isStylus(e: MotionEvent): Boolean {
        val t = e.getToolType(0)
        return t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER
    }

    private fun sceneX(sx: Float) = (sx - tx) / zoom
    private fun sceneY(sy: Float) = (sy - ty) / zoom

    private fun toolDown(e: MotionEvent) {
        lastInput = when (e.getToolType(0)) {
            MotionEvent.TOOL_TYPE_STYLUS -> "stylet"
            MotionEvent.TOOL_TYPE_ERASER -> "stylet (gomme)"
            MotionEvent.TOOL_TYPE_MOUSE -> "souris"
            else -> "doigt"
        }
        downSX = e.x
        downSY = e.y
        val x = sceneX(e.x)
        val y = sceneY(e.y)
        when (tool) {
            Tool.BRUSH -> beginStroke(e, brush)
            Tool.PENCIL -> beginStroke(e, pencil)
            Tool.LINE, Tool.RECT, Tool.OVAL -> {
                opActive = true
                dragX0 = x; dragY0 = y; dragX1 = x; dragY1 = y
            }
            Tool.ERASER -> {
                opActive = true
                eraseWork = ArrayList(scene.items())
                eraseChanged = false
                eraseLastX = x; eraseLastY = y
                eraseSegment(x, y, x, y)
            }
            Tool.SELECTION -> {
                val hit = pick(x, y)
                selected = hit
                opActive = hit != null
                movingItem = hit
                movedItem = null
                dragKind = if (hit != null) 1 else 0
            }
            Tool.SUBSELECTION -> subselectionDown(e, x, y)
            Tool.BUCKET -> { opActive = true }
            Tool.EYEDROPPER -> { opActive = true }
            Tool.HAND -> { opActive = true; panLastX = e.x; panLastY = e.y }
            Tool.ZOOM -> { opActive = true }
        }
        invalidate()
        onStateChanged?.invoke()
    }

    private fun toolMove(e: MotionEvent) {
        if (engine != null) { feed(e); return }
        if (!opActive) return
        val x = sceneX(e.x)
        val y = sceneY(e.y)
        when (tool) {
            Tool.LINE, Tool.RECT, Tool.OVAL -> { dragX1 = x; dragY1 = y; invalidate() }
            Tool.ERASER -> {
                for (i in 0 until e.historySize) {
                    val hx = sceneX(e.getHistoricalX(i)); val hy = sceneY(e.getHistoricalY(i))
                    eraseSegment(eraseLastX, eraseLastY, hx, hy)
                }
                eraseSegment(eraseLastX, eraseLastY, x, y)
                invalidate()
            }
            Tool.SELECTION -> {
                val it = movingItem ?: return
                if (hypot(e.x - downSX, e.y - downSY) > dp(4f) || movedItem != null) {
                    movedItem = it.translated(x - sceneX(downSX), y - sceneY(downSY))
                    invalidate()
                }
            }
            Tool.SUBSELECTION -> subselectionMove(x, y)
            Tool.HAND -> {
                tx += e.x - panLastX; ty += e.y - panLastY
                panLastX = e.x; panLastY = e.y
                invalidate()
            }
            else -> {}
        }
    }

    private fun toolUp(e: MotionEvent) {
        if (engine != null) {
            feed(e)
            endStroke()
            return
        }
        if (!opActive) return
        val x = sceneX(e.x)
        val y = sceneY(e.y)
        when (tool) {
            Tool.LINE, Tool.RECT, Tool.OVAL -> {
                dragX1 = x; dragY1 = y
                makeShape(dragX0, dragY0, dragX1, dragY1)?.let { commitList(scene.items() + it) }
            }
            Tool.ERASER -> {
                val w = eraseWork
                eraseWork = null
                if (eraseChanged && w != null) commitList(w)
                if (selected != null && !scene.items().contains(selected!!)) selected = null
            }
            Tool.SELECTION, Tool.SUBSELECTION -> {
                val old = movingItem
                val moved = movedItem
                if (old != null && moved != null) {
                    commitList(scene.items().map { if (it === old) moved else it })
                    selected = moved
                }
                movingItem = null; movedItem = null; dragKind = 0
            }
            Tool.BUCKET -> if (hypot(e.x - downSX, e.y - downSY) < dp(12f)) bucketAt(x, y)
            Tool.EYEDROPPER -> if (hypot(e.x - downSX, e.y - downSY) < dp(12f)) pipetteAt(x, y)
            Tool.ZOOM -> if (hypot(e.x - downSX, e.y - downSY) < dp(12f)) {
                zoomBy(if (zoomOutMode) 0.5 else 2.0, e.x, e.y)
            }
            else -> {}
        }
        opActive = false
        invalidate()
        onStateChanged?.invoke()
    }

    private fun cancelOperation() {
        if (engine != null) {
            engine = null
            liveCanvas?.drawColor(0, PorterDuff.Mode.CLEAR)
        }
        opActive = false
        eraseWork = null
        movingItem = null
        movedItem = null
        dragKind = 0
        invalidate()
    }

    // ------------------------------------------------------------------ sélection d'objets

    private fun pickTol() = max(dp(10f) / zoom, 1.0)

    /** Objet le plus haut sous le point (trait ou remplissage). */
    private fun pick(x: Double, y: Double): Item? {
        val tol = pickTol()
        val l = scene.items()
        for (i in l.indices.reversed()) {
            if (l[i].hit(x, y, tol) != Item.HIT_NONE) return l[i]
        }
        return null
    }

    private fun subselectionDown(e: MotionEvent, x: Double, y: Double) {
        val s = selected
        dragKind = 0
        if (s != null) {
            val hitR = dp(16f).toDouble()
            // Poignées de l'ancre active d'abord
            if (selectedAnchor >= 0) {
                for (h in handlesOf(s.stroke, selectedAnchor)) {
                    if (hypot((h[0] - x) * zoom, (h[1] - y) * zoom) <= hitR) {
                        dragKind = h[2].toInt()
                        break
                    }
                }
            }
            if (dragKind == 0) {
                for (k in 0 until Anchors.count(s.stroke)) {
                    val a = Anchors.anchor(s.stroke, k)
                    if (hypot((a[0] - x) * zoom, (a[1] - y) * zoom) <= hitR) {
                        selectedAnchor = k
                        dragKind = 2
                        break
                    }
                }
            }
            if (dragKind != 0) {
                opActive = true
                movingItem = s
                movedItem = null
                return
            }
        }
        val hit = pick(x, y)
        selected = hit
        selectedAnchor = -1
        opActive = false
    }

    private fun subselectionMove(x: Double, y: Double) {
        val base = movingItem ?: return
        val k = selectedAnchor
        if (k < 0) return
        val st = base.stroke
        val ns = when (dragKind) {
            2 -> Anchors.moveAnchor(st, k, x - sceneX(downSX), y - sceneY(downSY))
            3 -> Anchors.moveHandle(st, k, 1, x, y, true)
            4 -> Anchors.moveHandle(st, k - 1, 2, x, y, true)
            else -> return
        }
        movedItem = Item(ns, base.fill, base.closed)
        invalidate()
    }

    // ------------------------------------------------------------------ formes, gomme, pot, pipette

    private fun makeShape(x0: Double, y0: Double, x1: Double, y1: Double): Item? {
        val minPx = 3.0 / zoom
        return when (tool) {
            Tool.LINE -> if (hypot(x1 - x0, y1 - y0) < minPx) null
            else Item(Shapes.line(x0, y0, x1, y1, shapeSize, strokeColor, 4.0), 0, false)
            Tool.RECT -> if (abs(x1 - x0) < minPx || abs(y1 - y0) < minPx) null
            else Item(Shapes.rect(x0, y0, x1, y1, shapeSize, strokeColor, 4.0), fillColor, true)
            Tool.OVAL -> if (abs(x1 - x0) < minPx || abs(y1 - y0) < minPx) null
            else Item(Shapes.oval(x0, y0, x1, y1, shapeSize, strokeColor, 4.0), fillColor, true)
            else -> null
        }
    }

    private fun eraseSegment(ax: Double, ay: Double, bx: Double, by: Double) {
        val work = eraseWork ?: return
        val r = eraserSize
        val out = ArrayList<Item>(work.size)
        var changed = false
        for (item in work) {
            if (eraserObjectMode) {
                if (item.touches(ax, ay, bx, by, r)) { changed = true; continue }
                out.add(item)
            } else {
                val pieces = Eraser.cut(item.stroke, ax, ay, bx, by, r)
                if (pieces == null) {
                    // Un remplissage seul (sans trait touché) reste intact en mode trait.
                    out.add(item)
                } else {
                    changed = true
                    for (p in pieces) out.add(Item.of(p, -1.0))
                }
            }
        }
        if (changed) { eraseWork = out; eraseChanged = true }
        eraseLastX = bx
        eraseLastY = by
    }

    private fun bucketAt(x: Double, y: Double) {
        val tol = pickTol()
        val l = scene.items()
        for (i in l.indices.reversed()) {
            val it = l[i]
            val n: Item? = when {
                it.strokeDistance(x, y) <= tol -> it.withStroke(it.stroke.withColor(fillColor.takeIf { c -> c != 0 } ?: strokeColor))
                it.closed && it.insideFill(x, y) -> it.withFill(fillColor)
                else -> null
            }
            if (n != null) {
                commitList(l.map { o -> if (o === it) n else o })
                if (selected === it) selected = n
                return
            }
        }
    }

    private fun pipetteAt(x: Double, y: Double) {
        val tol = pickTol()
        val l = scene.items()
        for (i in l.indices.reversed()) {
            val it = l[i]
            if (it.strokeDistance(x, y) <= tol) {
                strokeColor = it.stroke.color
                onColorsChanged?.invoke()
                return
            }
            if (it.fill != 0 && it.insideFill(x, y)) {
                fillColor = it.fill
                onColorsChanged?.invoke()
                return
            }
        }
    }

    // ------------------------------------------------------------------ pinceau et crayon

    private fun beginStroke(e: MotionEvent, p: BrushParams) {
        stylusDown = isStylus(e)
        p.color = strokeColor
        activeParams = p
        liveAlpha = Color.alpha(strokeColor)
        val opaque = strokeColor or (0xFF shl 24)
        liveFill.color = opaque
        liveLine.color = opaque
        liveCanvas?.drawColor(0, PorterDuff.Mode.CLEAR)
        hasCommit = false
        lastR = 0.0
        engine = BrushEngine(p, zoom).also { it.realPressure = stylusDown }
        feed(e)
    }

    private fun feed(e: MotionEvent) {
        val eng = engine ?: return
        for (i in 0 until e.historySize) {
            addPoint(eng, e.getHistoricalX(i), e.getHistoricalY(i),
                e.getHistoricalPressure(i), e.getHistoricalEventTime(i))
        }
        addPoint(eng, e.x, e.y, e.pressure, e.eventTime)
        invalidate()
    }

    private fun addPoint(eng: BrushEngine, sx: Float, sy: Float, pr: Float, timeMs: Long) {
        val x = (sx - tx) / zoom
        val y = (sy - ty) / zoom
        // La pression d'un doigt n'a pas de sens : on ne l'utilise qu'avec un stylet.
        val p = if (stylusDown) pr.coerceIn(0f, 1f).toDouble() else 1.0
        drawLive(eng.add(x, y, p, timeMs / 1000.0))
    }

    private fun drawLive(live: BrushEngine.Live) {
        val lc = liveCanvas ?: return
        val c = live.committed
        var k = 0
        while (k + 2 < c.size) {
            val sx = (c[k] * zoom + tx).toFloat()
            val sy = (c[k + 1] * zoom + ty).toFloat()
            val r = c[k + 2]
            if (!hasCommit) {
                lc.drawCircle(sx, sy, max(r * zoom, 0.5).toFloat(), liveFill)
            } else {
                liveLine.strokeWidth = max((lastR + r) * zoom, 1.0).toFloat()
                lc.drawLine(lastSX, lastSY, sx, sy, liveLine)
            }
            hasCommit = true
            lastSX = sx
            lastSY = sy
            lastR = r
            k += 3
        }
        tailX = live.tailX
        tailY = live.tailY
        tailR = live.tailR
    }

    private fun endStroke() {
        val eng = engine ?: return
        val p = activeParams
        val stroke = eng.end()
        engine = null
        liveCanvas?.drawColor(0, PorterDuff.Mode.CLEAR)
        if (stroke != null && p != null) {
            // Contour quasi fermé : objet fermé, donc remplissable avec le pot de peinture.
            val tol = max(1.5 * p.size, dp(10f) / zoom)
            commitList(scene.items() + Item.of(stroke, tol))
        } else {
            invalidate()
            onStateChanged?.invoke()
        }
    }

    // ------------------------------------------------------------------ zoom / déplacement à deux doigts

    private fun startGestureExcluding(e: MotionEvent, skip: Int) {
        val idx = (0 until e.pointerCount).filter { it != skip }
        if (idx.size < 2) return
        val a = idx[0]
        val b = idx[1]
        gCx = (e.getX(a) + e.getX(b)) / 2f
        gCy = (e.getY(a) + e.getY(b)) / 2f
        gDist = max(hypot(e.getX(a) - e.getX(b), e.getY(a) - e.getY(b)), 1f)
    }

    private fun updateGesture(e: MotionEvent) {
        val cx = (e.getX(0) + e.getX(1)) / 2f
        val cy = (e.getY(0) + e.getY(1)) / 2f
        val dist = max(hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)), 1f)
        val f = (dist / gDist).toDouble()
        val newZoom = (zoom * f).coerceIn(0.1, 32.0)
        val sx = (gCx - tx) / zoom
        val sy = (gCy - ty) / zoom
        zoom = newZoom
        tx = cx - sx * zoom
        ty = cy - sy * zoom
        gCx = cx
        gCy = cy
        gDist = dist
        invalidate()
        onStateChanged?.invoke()
    }
}
