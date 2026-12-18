package it.respiro.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Colori dei grafici, verificati per daltonismo e contrasto sullo sfondo scuro delle schede. */
object ChartColors {
    val you = Color.rgb(47, 161, 151)     // #2FA197 – il tuo respiro / dopo
    val guide = Color.rgb(210, 127, 53)   // #D27F35 – la guida / prima
}

class Series(
    val name: String,
    val xs: DoubleArray,
    val ys: DoubleArray,
    val color: Int,
    val dashed: Boolean = false,
    val dots: Boolean = true,
    val step: Boolean = false   // linea a gradini (per la guida, che cambia a scatti)
)

/**
 * Grafico a linee semplice: asse orizzontale (tempo), una sola scala verticale, griglia leggera,
 * nome di ogni serie scritto in fondo alla sua linea e, con due serie, una legenda in alto.
 * Toccando il grafico si leggono i valori del punto più vicino.
 */
class LineChartView(ctx: Context) : View(ctx) {
    var series: List<Series> = emptyList()
        set(v) { field = v; touchX = null; invalidate() }
    var xFormat: (Double) -> String = { fmt(it, 0) }
    var yFormat: (Double) -> String = { fmt(it, 1) }
    var tooltipX: (Double) -> String = { xFormat(it) }
    var yUnit = ""
    var heightRatio = 0.62
    /** Facoltativo: limiti fissi dell'asse verticale. */
    var yMin: Double? = null
    var yMax: Double? = null

    private val d = ctx.resources.displayMetrics.density
    private val pGrid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.alpha(Palette.text, 30); strokeWidth = d }
    private val pAxisText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.muted; textSize = 11f * d; typeface = Fonts.regular
    }
    private val pLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.text; textSize = 12f * d; typeface = Fonts.medium
    }
    private val pLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val pDot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.bgTop }
    private val pBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.card }
    private val pTip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 10, 20, 34) }
    private var touchX: Float? = null

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * heightRatio).toInt())
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                touchX = e.x
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    private fun niceStep(range: Double): Double {
        val raw = range / 4
        val p = Math.pow(10.0, floor(Math.log10(raw)))
        val m = raw / p
        return p * when { m < 1.5 -> 1.0; m < 3.5 -> 2.0; m < 7.5 -> 5.0; else -> 10.0 }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        c.drawRoundRect(RectF(0f, 0f, w, h), 18f * d, 18f * d, pBg)
        val all = series.filter { it.xs.isNotEmpty() }
        if (all.isEmpty()) {
            pAxisText.textAlign = Paint.Align.CENTER
            c.drawText("Ancora nessun dato", w / 2, h / 2, pAxisText)
            pAxisText.textAlign = Paint.Align.LEFT
            return
        }
        var x0 = all.minOf { it.xs.min() }
        var x1 = all.maxOf { it.xs.max() }
        if (x1 - x0 < 1e-9) { x0 -= 1; x1 += 1 }
        var y0 = yMin ?: all.minOf { it.ys.min() }
        var y1 = yMax ?: all.maxOf { it.ys.max() }
        if (y1 - y0 < 1e-9) { y0 -= 1; y1 += 1 }
        val stepY = niceStep(y1 - y0)
        y0 = floor(y0 / stepY) * stepY
        y1 = ceil(y1 / stepY) * stepY

        val legendH = if (all.size >= 2) 22f * d else 6f * d
        val left = 34f * d
        val right = w - 74f * d   // spazio per i nomi in fondo alle linee
        val top = 10f * d + legendH
        val bottom = h - 24f * d
        fun px(x: Double) = (left + (x - x0) / (x1 - x0) * (right - left)).toFloat()
        fun py(y: Double) = (bottom - (y - y0) / (y1 - y0) * (bottom - top)).toFloat()

        // griglia orizzontale e valori sull'asse verticale
        var gy = y0
        while (gy <= y1 + 1e-9) {
            val yy = py(gy)
            c.drawLine(left, yy, right, yy, pGrid)
            c.drawText(yFormat(gy), 8f * d, yy + 4f * d, pAxisText)
            gy += stepY
        }
        if (yUnit.isNotEmpty()) c.drawText(yUnit, 8f * d, top - 4f * d, pAxisText)

        // etichette dell'asse orizzontale: inizio, metà, fine
        pAxisText.textAlign = Paint.Align.CENTER
        for (f in listOf(0.0, 0.5, 1.0)) {
            val xv = x0 + f * (x1 - x0)
            c.drawText(xFormat(xv), px(xv), h - 8f * d, pAxisText)
        }
        pAxisText.textAlign = Paint.Align.LEFT

        // legenda (solo con due o più serie)
        if (all.size >= 2) {
            var lx = left
            for (s in all) {
                pLine.color = s.color
                pLine.pathEffect = if (s.dashed) DashPathEffect(floatArrayOf(6f * d, 4f * d), 0f) else null
                c.drawLine(lx, 14f * d, lx + 18f * d, 14f * d, pLine)
                c.drawText(s.name, lx + 24f * d, 18f * d, pLabel)
                lx += 24f * d + pLabel.measureText(s.name) + 18f * d
            }
        }

        val labelYs = ArrayList<Float>()
        for (s in all) {
            pLine.color = s.color
            pLine.pathEffect = if (s.dashed) DashPathEffect(floatArrayOf(6f * d, 4f * d), 0f) else null
            val path = Path()
            for (i in s.xs.indices) {
                val xx = px(s.xs[i]); val yy = py(s.ys[i])
                if (i == 0) path.moveTo(xx, yy)
                else {
                    if (s.step) path.lineTo(xx, py(s.ys[i - 1]))
                    path.lineTo(xx, yy)
                }
            }
            if (s.xs.size > 1) c.drawPath(path, pLine)
            if (s.dots || s.xs.size == 1) {
                pDot.color = s.color
                for (i in s.xs.indices) {
                    val xx = px(s.xs[i]); val yy = py(s.ys[i])
                    c.drawCircle(xx, yy, 6f * d, pRing)
                    c.drawCircle(xx, yy, 4f * d, pDot)
                }
            }
            // nome della serie in fondo alla linea (spostato se si sovrappone a un altro)
            var ly = py(s.ys.last()) + 4f * d
            for (o in labelYs) if (abs(o - ly) < 14f * d) ly = if (ly >= o) o + 14f * d else o - 14f * d
            labelYs.add(ly)
            c.drawText(s.name, px(s.xs.last()) + 8f * d, ly, pLabel)
        }

        // tocco: linea verticale e valori del punto più vicino
        val tx = touchX ?: return
        val xv = x0 + ((tx - left) / (right - left)).coerceIn(0f, 1f) * (x1 - x0)
        val lines = ArrayList<String>()
        var snapX = xv
        for (s in all) {
            var bi = 0
            for (i in s.xs.indices) if (abs(s.xs[i] - xv) < abs(s.xs[bi] - xv)) bi = i
            if (s === all[0]) snapX = s.xs[bi]
            lines.add("${s.name}: ${yFormat(s.ys[bi])} $yUnit".trim())
        }
        val sx = px(snapX)
        c.drawLine(sx, top, sx, bottom, pGrid)
        lines.add(0, tooltipX(snapX))
        val tw = lines.maxOf { pLabel.measureText(it) } + 16f * d
        val th = lines.size * 16f * d + 8f * d
        val bx = min(max(sx - tw / 2, 4f * d), w - tw - 4f * d)
        c.drawRoundRect(RectF(bx, top, bx + tw, top + th), 8f * d, 8f * d, pTip)
        lines.forEachIndexed { i, t -> c.drawText(t, bx + 8f * d, top + 18f * d + i * 16f * d, pLabel) }
    }
}
