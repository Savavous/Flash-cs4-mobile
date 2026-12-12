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
import com.flashmobile.engine.BrushEngine
import com.flashmobile.engine.BrushParams
import com.flashmobile.engine.BrushStroke
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Scène de dessin : scène blanche (550x400, comme Flash) sur zone de travail grise.
 * - Tracés finis : vectoriels (cubiques), contour régénéré selon le zoom.
 * - Tracé en cours : aperçu incrémental dessiné dans un calque bitmap (coût constant par point).
 * - Deux doigts : zoom et déplacement. Un doigt ou un stylet : pinceau.
 */
class DrawingView(context: Context) : View(context) {

    private class Item(val stroke: BrushStroke) {
        var path: Path? = null
        var pathScale = 0f
    }

    /** Réglages du pinceau, modifiés par l'interface. */
    val params = BrushParams()
    var brushColor: Int = Color.BLACK
    var onStateChanged: (() -> Unit)? = null

    val strokeCount: Int get() = strokes.size
    val zoomPercent: Int get() = (zoom * 100).toInt()
    var lastTool: String = "-"
        private set

    private val strokes = ArrayList<Item>()
    private val redoStack = ArrayList<Item>()

    private val stageW = 550f
    private val stageH = 400f

    // Transformation : écran = scène * zoom + (tx, ty)
    private var zoom = 1.0
    private var tx = 0.0
    private var ty = 0.0
    private var fitted = false

    // Tracé en cours
    private var engine: BrushEngine? = null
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

    // Geste à deux doigts
    private var gesturing = false
    private var gCx = 0f
    private var gCy = 0f
    private var gDist = 1f

    private val workPaint = Paint().apply { color = 0xFF8C8C8C.toInt() }
    private val shadowPaint = Paint().apply { color = 0x55000000 }
    private val stagePaint = Paint().apply { color = Color.WHITE }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val liveFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val liveLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bitmapPaint = Paint()
    private val layerPaint = Paint()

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

    // ------------------------------------------------------------------ actions

    fun undo() {
        if (engine != null || strokes.isEmpty()) return
        redoStack.add(strokes.removeAt(strokes.size - 1))
        invalidate()
        onStateChanged?.invoke()
    }

    fun redo() {
        if (engine != null || redoStack.isEmpty()) return
        strokes.add(redoStack.removeAt(redoStack.size - 1))
        invalidate()
        onStateChanged?.invoke()
    }

    fun clearAll() {
        cancelStroke()
        strokes.clear()
        redoStack.clear()
        invalidate()
        onStateChanged?.invoke()
    }

    // ------------------------------------------------------------------ dessin

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), workPaint)

        canvas.save()
        canvas.translate(tx.toFloat(), ty.toFloat())
        canvas.scale(zoom.toFloat(), zoom.toFloat())
        val sh = 3f / zoom.toFloat()
        canvas.drawRect(sh, sh, stageW + sh, stageH + sh, shadowPaint)
        canvas.drawRect(0f, 0f, stageW, stageH, stagePaint)
        for (item in strokes) {
            fillPaint.color = item.stroke.color
            canvas.drawPath(pathFor(item), fillPaint)
        }
        canvas.restore()

        if (engine != null && hasCommit) {
            val translucent = liveAlpha < 255
            if (translucent) {
                layerPaint.alpha = liveAlpha
                canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), layerPaint)
            }
            liveBitmap?.let { canvas.drawBitmap(it, 0f, 0f, bitmapPaint) }
            // Queue provisoire entre le dernier point validé et la position du stylet.
            val sx = (tailX * zoom + tx).toFloat()
            val sy = (tailY * zoom + ty).toFloat()
            liveLine.strokeWidth = max((lastR + tailR) * zoom, 1.0).toFloat()
            canvas.drawLine(lastSX, lastSY, sx, sy, liveLine)
            if (translucent) canvas.restore()
        }
    }

    /** Contour vectoriel mis en cache ; régénéré quand le zoom a trop changé. */
    private fun pathFor(item: Item): Path {
        val cached = item.path
        val ratio = if (item.pathScale > 0f) zoom.toFloat() / item.pathScale else 0f
        if (cached != null && ratio in 0.8f..1.25f) return cached
        val polys = item.stroke.outline(zoom, 0.2)
        val p = Path()
        for (poly in polys) {
            val n = poly.size / 2
            if (n < 3) continue
            p.moveTo(poly[0].toFloat(), poly[1].toFloat())
            for (i in 1 until n) p.lineTo(poly[2 * i].toFloat(), poly[2 * i + 1].toFloat())
            p.close()
        }
        item.path = p
        item.pathScale = zoom.toFloat()
        return p
    }

    // ------------------------------------------------------------------ entrée

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                requestUnbufferedDispatch(e)   // pas de regroupement des événements : latence minimale
                gesturing = false
                beginStroke(e)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelStroke()
                gesturing = true
                startGesture(e)
            }
            MotionEvent.ACTION_MOVE -> {
                if (gesturing) {
                    if (e.pointerCount >= 2) updateGesture(e)
                } else if (engine != null) {
                    feed(e)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (gesturing && e.pointerCount - 1 >= 2) {
                    // Il reste deux doigts : on repart d'une base propre pour éviter un saut.
                    startGestureExcluding(e, e.actionIndex)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!gesturing && engine != null) {
                    feed(e)
                    endStroke()
                }
                gesturing = false
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelStroke()
                gesturing = false
            }
        }
        return true
    }

    private fun isStylus(e: MotionEvent): Boolean {
        val t = e.getToolType(0)
        return t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER
    }

    private fun beginStroke(e: MotionEvent) {
        stylusDown = isStylus(e)
        lastTool = when (e.getToolType(0)) {
            MotionEvent.TOOL_TYPE_STYLUS -> "stylet"
            MotionEvent.TOOL_TYPE_ERASER -> "stylet (gomme)"
            MotionEvent.TOOL_TYPE_MOUSE -> "souris"
            else -> "doigt"
        }
        params.color = brushColor
        liveAlpha = Color.alpha(brushColor)
        val opaque = brushColor or (0xFF shl 24)
        liveFill.color = opaque
        liveLine.color = opaque
        liveCanvas?.drawColor(0, PorterDuff.Mode.CLEAR)
        hasCommit = false
        lastR = 0.0
        engine = BrushEngine(params, zoom)
        feed(e)
        onStateChanged?.invoke()
    }

    /** Traite tous les points intermédiaires reçus depuis le dernier événement, puis le point courant. */
    private fun feed(e: MotionEvent) {
        val eng = engine ?: return
        val n = e.historySize
        for (i in 0 until n) {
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
        val stroke = eng.end()
        engine = null
        liveCanvas?.drawColor(0, PorterDuff.Mode.CLEAR)
        if (stroke != null) {
            strokes.add(Item(stroke))
            redoStack.clear()
        }
        invalidate()
        onStateChanged?.invoke()
    }

    private fun cancelStroke() {
        if (engine == null) return
        engine = null
        liveCanvas?.drawColor(0, PorterDuff.Mode.CLEAR)
        invalidate()
    }

    // ------------------------------------------------------------------ zoom / déplacement à deux doigts

    private fun startGesture(e: MotionEvent) = startGestureExcluding(e, -1)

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
        val newZoom = (zoom * f).coerceIn(0.05, 64.0)
        // Le point de scène sous le centre précédent doit suivre le nouveau centre.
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
